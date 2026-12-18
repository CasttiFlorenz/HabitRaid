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

    internal static async Task RunAsync(DbContextOptions<HabitRaidDbContext> options)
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
            Id = Guid.NewGuid(), Name = "Night risk", Description = "", Visibility = "private",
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
        var run = await new RaidSnapshotStore(db, clock).StartAsync(squad.Id, preparation.Id, 1, default)
            ?? throw new Exception("Risk fixture did not start");
        var pending = await new RaidRiskService(db, clock).MineAsync(run.Id, accounts[0].Id, 3, default);
        Require(pending?.Damage is { MissedHabits: 4, ExpectedDamage: 5 }, "Risk before today's check-in");
        var checkedToday = new Guid[counts.Length];
        for (var i = 0; i < counts.Length; i++) checkedToday[i] = await Submit(i, 1);
        db.ChangeTracker.Clear();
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
                risk.Damage.MissedHabits == counts[i] && risk.Damage.BaseDamage == counts[i] * 2 &&
                risk.Damage.ExpectedDamage == counts[i] * 2 - 3, "Wrong individual risk");
            Require(risk!.Habits.Select(h => h.Target.HabitId).ToHashSet().SetEquals(habits[i]) &&
                risk.Habits.Single(h => h.Target.HabitId == habits[i][0]).Exempt &&
                risk.Habits.Single(h => h.Target.HabitId == habits[i][1]).CheckedToday, "Privacy, weekly goal or daily check-in exclusion failed");
        }
        Require(await service.MineAsync(run.Id, accounts[3].Id, 0, default) == null, "Outsider received risk");
        Require(Enumerable.SequenceEqual(before, await Observe()), "Personal risk preview wrote to persistent raid data");
        clock.Now = midnight.AddTicks(-1);
        Require((await service.MineAsync(run.Id, accounts[0].Id, 0, default))?.BusinessDate == date, "Wrong day before midnight");
        clock.Now = midnight;
        Require((await checkIns.WithdrawAsync(accounts[0].Id, checkedToday[0], default)).Status == 200, "Midnight withdrawal failed");
        var historical = await service.EvaluateDateAsync(run.Id, accounts[0].Id, date, 0, default);
        Require(historical?.Damage.ExpectedDamage == 6, "Cutoff allowed a later withdrawal into previous night");
        var mondayBefore = await Observe();
        var monday = await service.MineAsync(run.Id, accounts[0].Id, 0, default);
        Require(monday?.BusinessDate == date.AddDays(1) && monday.NextMidnight == midnight.AddDays(1) &&
            monday.Damage.MissedHabits == counts[0] + 2, "Midnight did not reset weekly targets");
        Require(Enumerable.SequenceEqual(mondayBefore, await Observe()), "New day preview materialized raid data");
        clock.Now = run.EndsAt.AddTicks(-1);
        Require(await service.MineAsync(run.Id, accounts[0].Id, 0, default) == null,
            "Preview included a night after raid deadline");
        clock.Now = run.EndsAt;
        Require(await service.MineAsync(run.Id, accounts[0].Id, 0, default) == null, "Risk survived deadline");
        Console.WriteLine("Risk: independent 3/5/7 misses, shield, weekly and daily exclusions, midnight cutoff, privacy and read-only preview passed");
    }

    private static void Require(bool condition, string message)
    {
        if (!condition) throw new InvalidOperationException(message);
    }
}
