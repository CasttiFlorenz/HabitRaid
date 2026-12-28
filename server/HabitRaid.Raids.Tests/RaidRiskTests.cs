using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.Habits.Domain;
using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Modules.Raids.Application;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Modules.Squads.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

internal static class RaidRiskTests
{
    private sealed class Clock(DateTimeOffset now) : TimeProvider
    {
        internal DateTimeOffset Now { get; set; } = now;
        public override DateTimeOffset GetUtcNow() => Now;
    }

    internal static void Rules()
    {
        var cutoff = new DateTimeOffset(2026, 12, 14, 16, 0, 0, TimeSpan.Zero);
        var start = cutoff.AddHours(-12);
        Require(!RaidNightService.DueDates(start, cutoff, cutoff, DateOnly.MaxValue).Any() &&
            !RaidNightService.DueDates(start, cutoff.AddDays(1), cutoff.AddTicks(-1), DateOnly.MaxValue).Any() &&
            RaidNightService.DueDates(start, cutoff.AddDays(1), cutoff, DateOnly.MaxValue)
                .SequenceEqual([new DateOnly(2026, 12, 14)]), "Deadline and Beijing day boundary");
        foreach (var count in new[] { 3, 5, 7 })
        {
            var risk = RaidBalance.CalculateNightDamage(count, 2, 20, 3);
            Require(risk.MissedHabits == count && risk.BaseDamage == count * 2 && risk.Shield == 3 &&
                risk.ExpectedDamage == count * 2 - 3, "Independent capped-linear night damage");
        }
        Require(RaidBalance.CalculateNightDamage(15, 2, 20, 4).ExpectedDamage == 16, "Cap before shield");
        Require(RaidBalance.CalculateNightDamage(3, 2, 20, 9).ExpectedDamage == 0, "Shield cannot heal");
        Require(RaidBalance.CalculateNightDamage(0, 2, 20, 9).ExpectedDamage == 0, "No misses, no damage");
        Require(RaidBalance.CalculateNightDamage(int.MaxValue, 2, 20).ExpectedDamage == 20, "Overflow-safe cap");
    }

    internal static async Task RunAsync(DbContextOptions<HabitRaidDbContext> options, bool raceDeadline = false)
    {
        await using var db = new HabitRaidDbContext(options);
        await db.Database.MigrateAsync();
        var date = new DateOnly(2026, 12, 13);
        var midnight = new DateTimeOffset(CheckInCalendar.StartUtc(date.AddDays(1)));
        var launch = midnight.AddHours(-12);
        var clock = new Clock(launch.AddDays(-2));
        var counts = new[] { 3, 5, 7 };
        var accounts = Enumerable.Range(0, 4).Select(i => new Account
        {
            Id = Guid.NewGuid(), Email = $"risk-{i}@example.test", PasswordHash = "fixture"
        }).ToArray();
        db.AddRange(accounts);
        var squad = new Squad
        {
            Id = Guid.NewGuid(), Name = "Night risk", Description = "",
            MemberLimit = 5, CreatedAtUtc = clock.Now.UtcDateTime
        };
        db.Add(squad);
        var roster = accounts.Take(3).Select((a, i) => new SquadMembership
        {
            Id = Guid.NewGuid(), SquadId = squad.Id, AccountId = a.Id, Role = i == 0 ? "Leader" : "Member",
            JoinedAtUtc = clock.Now.UtcDateTime
        }).ToArray();
        db.AddRange(roster);
        var definition = (await new RaidCatalog(db).ListAvailableAsync(default)).Single();
        var preparation = new RaidPreparation { Id = Guid.NewGuid(), SquadId = squad.Id, CurrentVersion = 1 };
        db.Add(preparation);
        db.Add(new RaidPreparationVersion
        {
            RaidPreparationId = preparation.Id, Version = 1, RaidRuleVersionId = definition.Rules.Id,
            CreatedAt = clock.Now, Objective = "defeat-boss", Difficulty = "hard", DurationMinutes = 2880
        });
        db.AddRange(roster.Select(m => new RaidPreparationMember
        {
            RaidPreparationId = preparation.Id, Version = 1, AccountId = m.AccountId!.Value,
            MembershipId = m.Id, Participating = true, ConfirmedAt = clock.Now
        }));
        var habits = counts.Select(count => Enumerable.Range(0, count + 2).Select(_ => Guid.NewGuid()).ToArray()).ToArray();
        for (var player = 0; player < counts.Length; player++)
        for (var i = 0; i < habits[player].Length; i++)
        {
            db.Add(new Habit
            {
                Id = habits[player][i], AccountId = accounts[player].Id, Name = $"Private {player}-{i}",
                CreatedAtUtc = clock.Now.UtcDateTime
            });
            db.Add(new CheckInPlan
            {
                Id = Guid.NewGuid(), HabitId = habits[player][i], Version = 1, CreatedAtUtc = clock.Now.UtcDateTime,
                Method = "Count", WeeklyTargetDays = i == 0 ? 1 : 3, TargetCount = 1, TargetUnit = "page"
            });
        }
        await db.SaveChangesAsync();
        db.ChangeTracker.Clear();
        var checkIns = new CheckInService(db, clock);
        async Task<Guid> Submit(int player, int habit)
        {
            var result = await checkIns.SubmitAsync(accounts[player].Id, habits[player][habit],
                new(Guid.NewGuid(), 1, 1, "page", null), default);
            Require(result.Status == 201 && result.Value != null, "Fixture check-in failed");
            return result.Value!.Id;
        }
        clock.Now = launch.AddDays(-1);
        for (var i = 0; i < counts.Length; i++) await Submit(i, 0);
        clock.Now = launch;
        Require((await checkIns.AchievedHabitIdsAsync(accounts[0].Id, launch, default)).Length == 0,
            "Yesterday's check-in leaked into today");
        var preview = await new RaidSnapshotStore(db, clock, new(true)).PreviewAsync(squad.Id, preparation.Id, 1, accounts[0].Id, default);
        Require(preview != null && preview.EndsAt == launch.AddMinutes(2880) && preview.NextMidnight == midnight,
            "Opening preview must expose the server-calculated deadline and its Beijing midnight");
        var run = await new RaidSnapshotStore(db, clock, new(true)).StartAsync(squad.Id, preparation.Id, 1, default)
            ?? throw new Exception("Risk fixture did not start");
        var pending = await new RaidRiskService(db, clock).MineAsync(run.Id, accounts[0].Id, 3, default);
        Require(pending?.Damage is { MissedHabits: 0, BaseDamage: 8, ExpectedDamage: 5 }, "Risk before today's check-in");
        var checkedToday = new Guid[counts.Length];
        for (var i = 0; i < counts.Length; i++) checkedToday[i] = await Submit(i, 1);
        db.ChangeTracker.Clear();
        if (raceDeadline)
        {
            var deadline = launch.AddMinutes(5);
            await db.RaidRuns.ExecuteUpdateAsync(r => r.SetProperty(x => x.BossHp, 1)
                .SetProperty(x => x.EndsAt, deadline));
            await using var attacker = new HabitRaidDbContext(options);
            await using var timer = new HabitRaidDbContext(options);
            var attackClock = new Clock(deadline.AddSeconds(-1));
            var actions = new RaidActionService(attacker, attackClock, new CheckInService(attacker, attackClock));
            var hit = actions.SubmitAsync(squad.Id, run.Id, accounts[0].Id, new(Guid.NewGuid(), "attack", 0), default);
            var expiry = new RaidNightService(timer, new Clock(deadline))
                .ResolveThroughAsync(run.Id, DateOnly.MaxValue, default);
            await Task.WhenAll(hit, expiry);
            var end = await new RaidSettlementStore(db).FindAsync(run.Id, default);
            var won = hit.Result.Value != null;
            Require(end != null && end.Contributions.Count == 3 && end.Contributions.All(c => c.FinalHp > 0) &&
                (won ? end.Reason == RaidEndReason.Victory && end.FinalBossHp == 0 :
                    hit.Result.Error == "raid_ended" && end.Reason == RaidEndReason.Timeout && end.FinalBossHp == 1) &&
                await db.RaidActions.CountAsync() == (won ? 1 : 0) &&
                await db.ActionPointLedgerEntries.CountAsync(e => e.RaidRunId == run.Id) == (won ? 1 : 0) &&
                await db.RaidSettlements.CountAsync() == 1, "Deadline race lost atomicity");
            Console.WriteLine($"Deadline race: one {end!.Reason}, matching debit and three frozen HP values");
            return;
        }
        var service = new RaidRiskService(db, clock);
        async Task<int[]> Observe()
        {
            return [await db.RaidDayTargets.CountAsync(), await db.RaidNightResults.CountAsync(),
                await db.RaidNights.CountAsync(), await db.RaidActions.CountAsync(),
                await db.ActionPointLedgerEntries.CountAsync(), await db.RaidCharacters.SumAsync(c => c.CurrentHp),
                await db.RaidRuns.SumAsync(r => r.StateVersion)];
        }
        Require(await service.EvaluateDateAsync(run.Id, accounts[0].Id, date, 0, default) is null,
            "Unfinished night cannot be finalized");
        var before = await Observe();
        for (var i = 0; i < counts.Length; i++)
        {
            var risk = await service.MineAsync(run.Id, accounts[i].Id, 3, default);
            Require(risk != null && risk.BusinessDate == date && risk.NextMidnight == midnight &&
                risk.Damage is { MissedHabits: 0, BaseDamage: 8, ExpectedDamage: 5 } &&
                risk.Habits.Length == 0, "Hard night must be fixed and expose no habits");
        }
        Require(await service.MineAsync(run.Id, accounts[3].Id, 0, default) == null, "Outsider received risk");
        Require(Enumerable.SequenceEqual(before, await Observe()), "Personal risk preview wrote to persistent raid data");
        var ids = await checkIns.AchievedHabitIdsAsync(accounts[0].Id, midnight.AddTicks(-1), default);
        var priorAttack = RaidBalance.Inspiration(6, 1, ids);
        Require(ids.SequenceEqual([habits[0][1]]) && priorAttack.Stacks == 1 &&
            (await checkIns.AchievedHabitIdsAsync(accounts[0].Id, midnight, default)).Length == 0,
            "Account isolation or Shanghai midnight reset failed");
        clock.Now = midnight.AddTicks(-1);
        Require((await service.MineAsync(run.Id, accounts[0].Id, 0, default))?.BusinessDate == date, "Wrong day before midnight");
        clock.Now = midnight;
        Require((await checkIns.WithdrawAsync(accounts[0].Id, checkedToday[0], default)).Status == 200, "Midnight withdrawal failed");
        Require((await checkIns.AchievedHabitIdsAsync(accounts[0].Id, launch, default)).Length == 0 &&
            priorAttack.ExpectedDamage == 6, "Withdrawal changed prior damage or retained inspiration");
        var historical = await service.EvaluateDateAsync(run.Id, accounts[0].Id, date, 0, default);
        Require(historical?.Damage.ExpectedDamage == 8, "Cutoff allowed a later withdrawal into previous night");
        var mondayBefore = await Observe();
        var monday = await service.MineAsync(run.Id, accounts[0].Id, 0, default);
        Require(monday?.BusinessDate == date.AddDays(1) && monday.NextMidnight == midnight.AddDays(1) &&
            monday.Damage is { MissedHabits: 0, ExpectedDamage: 8 }, "Monday changed fixed night damage");
        Require(Enumerable.SequenceEqual(mondayBefore, await Observe()), "New day preview materialized raid data");
        clock.Now = run.EndsAt.AddTicks(-1);
        Require(await service.MineAsync(run.Id, accounts[0].Id, 0, default) == null,
            "Preview included a night after raid deadline");
        clock.Now = run.EndsAt;
        Require(await service.MineAsync(run.Id, accounts[0].Id, 0, default) == null, "Risk survived deadline");
        // With 12 HP and 4 shield, the third player falls on the same night as the other two.
        await db.RaidCharacters.Where(c => c.RaidRunId == run.Id && c.AccountId == accounts[2].Id)
            .ExecuteUpdateAsync(u => u.SetProperty(c => c.CurrentHp, 12));
        // Extend only this fixture so there are two more due midnights after the expected wipe.
        await db.RaidRuns.Where(r => r.Id == run.Id).ExecuteUpdateAsync(u => u.SetProperty(r => r.EndsAt, launch.AddDays(4)));
        clock.Now = midnight.AddMinutes(-1);
        await using (var defenseDb = new HabitRaidDbContext(options))
        {
            var actions = new RaidActionService(defenseDb, clock, new CheckInService(defenseDb, clock));
            var defense = await actions.SubmitAsync(squad.Id, run.Id, accounts[1].Id,
                new(Guid.NewGuid(), "defense", 0, roster[2].Id), default);
            Require(defense.Value?.Shield == 4, "Defense fixture failed");
        }
        clock.Now = launch.AddDays(5);
        async Task<int> CatchUp(DateOnly through)
        {
            await using var context = new HabitRaidDbContext(options);
            return await new RaidNightService(context, clock).ResolveThroughAsync(run.Id, through, default);
        }
        var initial = await Observe();
        await db.Database.ExecuteSqlRawAsync("""
            ALTER TABLE "RaidNights" ADD CONSTRAINT "CK_FailSecondNight" CHECK ("StateVersion" <> 3)
            """);
        try
        {
            await CatchUp(date.AddDays(4));
            throw new Exception("Expected the second night to fail");
        }
        catch (DbUpdateException error) when (error.InnerException is Npgsql.PostgresException
            { ConstraintName: "CK_FailSecondNight" }) { }
        finally
        {
            await db.Database.ExecuteSqlRawAsync("""ALTER TABLE "RaidNights" DROP CONSTRAINT "CK_FailSecondNight" """);
        }
        Require(Enumerable.SequenceEqual(initial, await Observe()) && !await db.RaidSettlements.AnyAsync() &&
            !await db.Set<RaidRunParticipant>().AnyAsync(p => p.Contribution != 0), "Partial recovery after rollback");
        var attempts = await Task.WhenAll(CatchUp(date.AddDays(4)), CatchUp(date.AddDays(4)));
        Require(attempts.Order().SequenceEqual([0, 2]) && await CatchUp(date) == 0, "Duplicate or skipped nights");
        var reports = await db.RaidNights.AsNoTracking().Include(n => n.Results).OrderBy(n => n.BusinessDate).ToArrayAsync();
        Require(reports.Length == 2 && reports[0].BusinessDate == date && reports[0].StateVersion == 2 &&
            reports[1].BusinessDate == date.AddDays(1) && reports[1].StateVersion == 3 &&
            reports.All(n => n.Results.All(x => x.WeeklyExempt == 0 && x.Missed == 0 && x.RawDamage == 8)) &&
            reports[0].Results.Single(x => x.AccountId == accounts[0].Id).HpAfter == 8 &&
            reports[0].Results.Single(x => x.AccountId == accounts[2].Id) is { Mitigated: 4, HpAfter: 8 } &&
            reports[1].Results.All(x => x.HpAfter == 0 && x.Mitigated == 0 && x.WeeklyExempt == 0),
            "Wrong weekly cutoff, shield expiry or damage");
        var wipe = await new RaidSettlementStore(db).FindAsync(run.Id, default);
        Require(wipe?.Reason == RaidEndReason.Wipe && wipe.EndedAtUtc == midnight.AddDays(1) &&
            wipe.Contributions.All(c => c.FinalHp == 0) &&
            wipe.Contributions.Single(c => c.AccountId == accounts[1].Id).Contribution == 4 &&
            !await db.RaidCharacters.AnyAsync(c => c.Alive) && await db.ActionPointLedgerEntries.CountAsync() == initial[4],
            "Wrong wipe, contribution or point balance");
        Console.WriteLine("Night recovery: two concurrent jobs applied 2/0, rollback, shield, Sunday cutoff and wipe verified");
        Console.WriteLine("Risk: fixed damage across 3/5/7 misses, shield, daily inspiration, midnight cutoff, privacy and read-only preview passed");
    }

    private static void Require(bool condition, string message)
    {
        if (!condition) throw new InvalidOperationException(message);
    }
}
