using System.Buffers.Binary;
using HabitRaid.Api.Modules.Agent.Application;
using HabitRaid.Api.Modules.Agent.Infrastructure;
using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.CheckIns.Domain;
using HabitRaid.Api.Modules.Habits.Application;
using HabitRaid.Api.Modules.Habits.Domain;
using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Modules.Notifications.Infrastructure;
using HabitRaid.Api.Modules.Raids.Application;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Modules.Rewards.Application;
using HabitRaid.Api.Modules.Rewards.Infrastructure;
using HabitRaid.Api.Modules.Squads.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.DataProtection;
using Microsoft.Extensions.Configuration;
using Microsoft.EntityFrameworkCore;
using Microsoft.EntityFrameworkCore.Infrastructure;
using Microsoft.EntityFrameworkCore.Migrations;
using Npgsql;
using SkiaSharp;

internal static class ReadyIssuePostgresTests
{
    private static readonly DateOnly Monday = new(2026, 12, 14);
    private static readonly DateTimeOffset NextWeek = new(2026, 12, 20, 16, 0, 0, TimeSpan.Zero);

    internal static async Task RunAsync(DbContextOptions<HabitRaidDbContext> options, bool upgrade)
    {
        CheckAuxiliaryCredit();
        await using var db = new HabitRaidDbContext(options);
        var account = NewAccount("ready-owner");
        var peer = NewAccount("ready-peer");
        var third = NewAccount("ready-peer-two");
        var noHabits = NewAccount("ready-no-habits");
        var squad = new Squad { Id = Guid.NewGuid(), Name = "Ready fixture", Description = "", MemberLimit = 5 };
        var members = new[] { account, peer, third }.Select((a, index) => new SquadMembership
        {
            Id = Guid.NewGuid(), AccountId = a.Id, SquadId = squad.Id,
            Role = index == 0 ? "Leader" : "Member", JoinedAtUtc = NextWeek.AddDays(-12).UtcDateTime
        }).ToArray();
        if (upgrade)
            await db.GetService<IMigrator>().MigrateAsync("20261220144545_RetireSharingSettings");
        else
            await db.Database.MigrateAsync();

        var started = NextWeek.AddDays(-2);
        var habit = Guid.NewGuid();
        var zero = Guid.NewGuid();
        var unlogged = Guid.NewGuid();
        var draft = Guid.NewGuid();
        db.AddRange(account, peer, third, noHabits, squad);
        db.AddRange(members);
        db.AddRange(
            new Habit { Id = habit, AccountId = account.Id, Name = "Timer", CreatedAtUtc = started.UtcDateTime },
            new Habit { Id = zero, AccountId = account.Id, Name = "Count", CreatedAtUtc = started.UtcDateTime },
            new Habit { Id = unlogged, AccountId = account.Id, Name = "Deleted after week", CreatedAtUtc = started.UtcDateTime });
        db.AgentDrafts.Add(new()
        {
            Id = draft, AccountId = account.Id, HabitId = habit, RequestId = Guid.NewGuid(),
            HabitVersion = 1, RecommendationJson = "{}", CreatedAtUtc = started.UtcDateTime
        });
        await db.SaveChangesAsync();

        // Seed the original column set so this fixture works before and after the migration.
        foreach (var item in new[] { (habit, "Timer", 3), (zero, "Count", 4), (unlogged, "Count", 2) })
        {
            await db.Database.ExecuteSqlInterpolatedAsync($"""
                INSERT INTO "CheckInPlans"
                ("Id", "HabitId", "Version", "Method", "TargetDurationSeconds", "TargetCount", "TargetUnit",
                 "WeeklyTargetDays", "CreatedAtUtc")
                VALUES ({Guid.NewGuid()}, {item.Item1}, 1, {item.Item2},
                    {(item.Item2 == "Timer" ? 60 : (int?)null)}, {(item.Item2 == "Count" ? 5 : (int?)null)},
                    {(item.Item2 == "Count" ? "页" : null)}, {item.Item3}, {started})
                """);
        }

        var sunday = Monday.AddDays(6);
        var saturday = sunday.AddDays(-1);
        foreach (var (day, valid) in new[] { (sunday, true), (sunday, false), (saturday, false), (sunday.AddDays(1), true) })
        {
            var submitted = CheckInCalendar.StartUtc(day).AddHours(8);
            var timer = new CheckInTimer { Id = Guid.NewGuid(), AccountId = account.Id, HabitId = habit,
                PlanVersion = 1, StartRequestId = Guid.NewGuid(), StartedAtUtc = submitted.AddMinutes(-1),
                AccumulatedTicks = TimeSpan.TicksPerMinute, Status = TimerStatus.Completed };
            db.CheckInTimers.Add(timer);
            db.DailyCheckIns.Add(new DailyCheckIn
            {
                Id = Guid.NewGuid(), AccountId = account.Id, HabitId = habit, PlanVersion = 1,
                RequestId = Guid.NewGuid(), CheckInDate = day, SubmittedAtUtc = submitted, TimerId = timer.Id,
                Method = "Timer", Status = valid ? "Valid" : "Withdrawn", ActualValue = 60, TargetValue = 60,
                WeeklyTargetDays = 3, AchievedDaysAfterSubmit = 1, PointsAwarded = 1, RuleVersion = 1
            });
        }
        db.DailyCheckIns.Add(new DailyCheckIn
        {
            Id = Guid.NewGuid(), AccountId = account.Id, HabitId = zero, PlanVersion = 1,
            RequestId = Guid.NewGuid(), CheckInDate = saturday, SubmittedAtUtc = CheckInCalendar.StartUtc(saturday),
            Method = "Count", Unit = "页", Status = "Withdrawn", ActualValue = 5, TargetValue = 5,
            WeeklyTargetDays = 4, AchievedDaysAfterSubmit = 1, PointsAwarded = 1, RuleVersion = 1
        });
        await db.SaveChangesAsync();

        var legacy = await StartAsync(db, squad, members, "defeat-boss", "hard", started);
        var before = (legacy.BossHp, legacy.Rules.BossMaxHp, legacy.Rules.VictoryExperience);
        if (upgrade)
        {
            await db.Database.ExecuteSqlInterpolatedAsync($"""
                UPDATE "RaidRuns" SET "Rules" = "Rules" -
                    ARRAY['ChallengeVersion','NightDamage','ExperiencePercent','InspirationPercent','MaxStacks']
                WHERE "Id" = {legacy.Id}
                """);
            // Rows written before the contribution migration have neither stacks nor a settlement multiplier.
            await db.Database.ExecuteSqlInterpolatedAsync($"""
                UPDATE "RaidRuns" SET "Status" = 'Ended' WHERE "Id" = {legacy.Id};
                INSERT INTO "RaidSettlements" ("RaidRunId", "Reason", "EndedAtUtc", "FinalBossHp", "Phase", "CompletedAtUtc")
                VALUES ({legacy.Id}, 'Timeout', {legacy.EndsAt}, {legacy.BossHp}, 'Completed', {legacy.EndsAt});
                INSERT INTO "RaidSettlementContributions" ("RaidRunId", "AccountId", "Contribution", "FinalHp")
                VALUES ({legacy.Id}, {account.Id}, 7, 9)
                """);
            await db.Database.MigrateAsync();
            var prior = await new RaidSettlementStore(db).FindAsync(legacy.Id, default);
            Check(prior is { Reason: RaidEndReason.Timeout, ExperiencePercent: null, Phase: SettlementPhase.Completed } &&
                prior.Contributions.Single() is { Contribution: 7, FinalHp: 9 } &&
                !await db.RaidNightShieldCredits.AnyAsync(c => c.RaidRunId == legacy.Id),
                "upgrade preserves the historic snapshot without fabricating missing contribution details");
            Check(!await ProcessSettlementAsync(options, legacy.Id, new Clock(legacy.EndsAt)) &&
                !await db.ExperienceEntries.AnyAsync(e => e.SourceId == legacy.Id) &&
                !await db.SettlementRewards.AnyAsync(r => r.RaidRunId == legacy.Id),
                "upgraded completed history cannot issue new grants");
        }
        await db.Database.MigrateAsync();
        db.ChangeTracker.Clear();
        await CheckConcurrentSettingsAsync(options, account.Id);
        var restored = await db.RaidRuns.AsNoTracking().SingleAsync(r => r.Id == legacy.Id);
        Check(restored.Rules.ChallengeVersion == null &&
            (restored.BossHp, restored.Rules.BossMaxHp, restored.Rules.VictoryExperience) == before && before == (36, 36, 20),
            "legacy raid health and rewards must survive migration");
        Check(await db.AgentDrafts.AnyAsync(d => d.Id == draft && d.Status == "PendingConfirmation") &&
            await db.DailyCheckIns.CountAsync(c => c.HabitId == habit && c.Method == "Timer") == 4 &&
            await db.DailyCheckIns.AnyAsync(c => c.HabitId == zero && c.Method == "Count" && c.Unit == "页") &&
            await db.CheckInPlans.AnyAsync(p => p.HabitId == zero && p.TargetUnit == "页" && p.WeeklyTargetCount == null),
            "legacy drafts, timer records and count units must survive migration");

        db.CheckInPlans.Add(new CheckInPlan { Id = Guid.NewGuid(), HabitId = habit, Version = 2, Method = "Timer",
            TargetDurationSeconds = 60, WeeklyTargetDays = 6, CreatedAtUtc = NextWeek.UtcDateTime });
        await db.SaveChangesAsync();
        var clock = new Clock(NextWeek.AddHours(9));
        var management = new HabitManagementService(db, clock);
        Check((await management.DeleteAsync(account.Id, unlogged, true, default)).Status == 204 &&
            await db.Habits.AnyAsync(h => h.Id == unlogged && h.Status == "Deleted"), "completed zero-progress week is retained");
        var service = new CheckInService(db, clock);
        var stats = await service.WeekStatisticsAsync(account.Id, null, default);
        Check(stats.Start == Monday && stats.EndExclusive == Monday.AddDays(7) &&
            stats.Habits.Single(s => s.HabitId == habit) is { Target: 3, Unit: "天", Completed: 1 } &&
            stats.Habits.Single(s => s.HabitId == zero) is { Target: 4, Unit: "天", Completed: 0 } &&
            stats.Habits.Single(s => s.HabitId == unlogged) is { Target: 2, Unit: "天", Completed: 0 },
            "completed week uses historical goals, distinct valid days and retains zero progress");
        Check((await service.WeekStatisticsAsync(noHabits.Id, null, default)).Habits.Length == 0, "empty account");

        var startRace = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        var connectionsReady = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        const int contenderCount = 4;
        var opened = 0;
        async Task<bool> EnqueueAsync()
        {
            await using var contender = new HabitRaidDbContext(options);
            await contender.Database.OpenConnectionAsync();
            if (Interlocked.Increment(ref opened) == contenderCount) connectionsReady.SetResult();
            await startRace.Task.WaitAsync(TimeSpan.FromSeconds(15));
            return await new WeeklyReportStore(contender, clock).EnqueueAsync(account.Id, stats, null, default);
        }
        var attempts = Enumerable.Range(0, contenderCount).Select(_ => EnqueueAsync()).ToArray();
        await connectionsReady.Task.WaitAsync(TimeSpan.FromSeconds(15));
        startRace.SetResult();
        Check((await Task.WhenAll(attempts)).Count(attempt => attempt) == 1, "only one concurrent request creates the report");
        var store = new WeeklyReportStore(db, clock);
        Check(await store.ReadAsync(peer.Id, Monday, default) == null, "reports are owned by the requesting account");
        async Task<HabitRaid.Api.Modules.Agent.Domain.WeeklyReport?> TakeAsync()
        {
            await using var workerDb = new HabitRaidDbContext(options);
            return await new WeeklyReportStore(workerDb, clock).TakeNextAsync(default);
        }
        var first = (await Task.WhenAll(Enumerable.Range(0, contenderCount).Select(_ => TakeAsync())))
            .Single(report => report != null)!;
        Check(await store.TakeNextAsync(default) == null, "a live lease cannot be acquired again");
        await using var restartedDb = new HabitRaidDbContext(options);
        var restarted = new WeeklyReportStore(restartedDb, new Clock(clock.Now.AddMinutes(2)));
        var recovered = await restarted.TakeNextAsync(default);
        Check(recovered != null && recovered.AttemptId != first.AttemptId &&
            !await store.FinishAsync(first, [new(habit, "Stale advice")], default) &&
            await restarted.FinishAsync(recovered, null, default), "restart replaces expired lease and rejects old results");
        Check(await restarted.TakeNextAsync(default) == null &&
            await restarted.EnqueueAsync(account.Id, stats, recovered!.AttemptId, default) &&
            !await restarted.EnqueueAsync(account.Id, stats, recovered.AttemptId, default),
            "model failure requires an explicit retry and deduplicates that retry");
        var retry = await restarted.TakeNextAsync(default);
        Check(retry != null && await restarted.FinishAsync(retry, [new(habit, "Keep going.")], default) &&
            !await restarted.EnqueueAsync(account.Id, stats, null, default) &&
            (await restarted.ReadAsync(account.Id, Monday, default))?.Status == "Completed",
            "completed report is reused");

        var mondayCheckIn = await db.DailyCheckIns.AsNoTracking().SingleAsync(c =>
            c.AccountId == account.Id && c.CheckInDate == Monday.AddDays(7));
        db.ActionPointAccounts.Add(new ActionPointAccount { AccountId = account.Id, Balance = 1 });
        db.ActionPointLedgerEntries.Add(new ActionPointLedgerEntry
        {
            Id = Guid.NewGuid(), AccountId = account.Id, CheckInId = mondayCheckIn.Id,
            Direction = "Credit", Amount = 1, RuleVersion = 1, Reason = "CheckInCompleted",
            PostedAtUtc = mondayCheckIn.SubmittedAtUtc
        });
        await db.SaveChangesAsync();
        var normal = await StartAsync(db, squad, members, RaidChallenge.Objective, "normal", clock.Now);
        var hard = await StartAsync(db, squad, members, RaidChallenge.Objective, "hard", clock.Now);
        Check(normal.Rules is { ChallengeVersion: 2, NightDamage: 3, ExperiencePercent: 100, InspirationPercent: 10, MaxStacks: 5 } &&
            hard.Rules is { ChallengeVersion: 2, NightDamage: 8, ExperiencePercent: 200 } &&
            normal.EndsAt == clock.Now.AddDays(2) && hard.EndsAt == normal.EndsAt &&
            normal.BossHp == 0 && !normal.BossDefeated && !hard.BossDefeated, "challenge start snapshots");
        await db.RaidChallenges.Where(c => c.Difficulty == "normal")
            .ExecuteUpdateAsync(set => set.SetProperty(c => c.NightDamage, 5).SetProperty(c => c.ExperiencePercent, 120));
        var nextNormal = await StartAsync(db, squad, members, RaidChallenge.Objective, "normal", clock.Now);
        await using var reopened = new HabitRaidDbContext(options);
        var frozen = await reopened.RaidRuns.AsNoTracking().SingleAsync(r => r.Id == normal.Id);
        var frozenHard = await reopened.RaidRuns.AsNoTracking().SingleAsync(r => r.Id == hard.Id);
        Check(frozen.Rules == normal.Rules && frozen.EndsAt == normal.EndsAt &&
            frozenHard.Rules == hard.Rules && frozenHard.EndsAt == hard.EndsAt &&
            frozen.Rules.DamageAtMidnight(10, 2).ExpectedDamage == 1 &&
            nextNormal.Rules is { NightDamage: 5, ExperiencePercent: 120 },
            "only future runs use updated configuration");

        var actionService = new RaidActionService(reopened, clock, new CheckInService(reopened, clock));
        var battle = new RaidPreparationService(reopened, new RaidCatalog(reopened), clock);
        var preview = (await battle.BattleAsync(squad.Id, account.Id, frozen.Id, default)).Value!;
        Check(preview.Challenge is { RemainingSeconds: 172800, InspirationStacks: 1, BonusPercent: 10,
                ExpectedAttack: 6, MyContribution: 0 } && preview.MyRisk?.ExpectedDamage == 3 &&
            preview.MyRiskSummary == null, "challenge attack preview and independent fixed risk");
        var attack = new SubmitRaidAction(Guid.NewGuid(), "attack", frozen.StateVersion);
        var action = await actionService.SubmitAsync(squad.Id, frozen.Id, account.Id, attack, default);
        Check(action.Value is { Damage: 6, BossHp: 0, Contribution: 6, Charged: 1, Balance: 0 } &&
            !await reopened.RaidSettlements.AnyAsync(s => s.RaidRunId == frozen.Id),
            "challenge writes real attack and debit at zero boss HP without ending the run");
        Check((await actionService.SubmitAsync(squad.Id, frozen.Id, account.Id, attack, default)).Value == action.Value &&
            await reopened.RaidActions.CountAsync(a => a.RaidRunId == frozen.Id && a.InspirationStacks == 1) == 1,
            "attack replay reuses the original event and inspiration stacks");

        var unpaid = attack with { RequestId = Guid.NewGuid(), ExpectedVersion = action.Value!.Version };
        Check((await actionService.SubmitAsync(squad.Id, frozen.Id, account.Id, unpaid, default)).Error ==
            "insufficient_action_points" &&
            await reopened.RaidActions.CountAsync(a => a.RaidRunId == frozen.Id) == 1 &&
            await reopened.ActionPointLedgerEntries.CountAsync(e => e.AccountId == account.Id && e.RaidActionId != null) == 1,
            "empty balance leaves action history and debit count unchanged");
        await AwardActionPointsAsync(reopened, clock, account.Id);
        await reopened.RaidCharacters.Where(c => c.RaidRunId == frozen.Id && c.AccountId == peer.Id)
            .ExecuteUpdateAsync(set => set.SetProperty(c => c.CurrentHp, c => c.MaxHp - 2));
        var support = await actionService.SubmitAsync(squad.Id, frozen.Id, account.Id,
            new(Guid.NewGuid(), "support", action.Value!.Version, members[1].Id), default);
        Check(support.Value is { Healed: 2, Contribution: 8 }, "support credits only effective healing");
        var defense = new SubmitRaidAction(Guid.NewGuid(), "defense", support.Value!.Version, members[1].Id);
        var shield = await actionService.SubmitAsync(squad.Id, frozen.Id, account.Id, defense, default);
        Check(shield.Value is { Shield: 4, Contribution: 8 } &&
            (await actionService.SubmitAsync(squad.Id, frozen.Id, account.Id, defense, default)).Value == shield.Value,
            "a replayed defense buys one shield and credits nothing until used");

        var protectedPeer = (await battle.BattleAsync(squad.Id, peer.Id, frozen.Id, default)).Value!;
        var updated = (await battle.BattleAsync(squad.Id, account.Id, frozen.Id, default)).Value!;
        Check(protectedPeer.MyRisk is { Shield: 4, ExpectedDamage: 0 } &&
            updated.MyRisk == preview.MyRisk && updated.Challenge!.BonusPercent > preview.Challenge!.BonusPercent &&
            updated.Challenge.ExpectedAttack > preview.Challenge.ExpectedAttack,
            "only defense changes risk while check-ins improve attacks");
        var afterMidnight = new Clock(clock.Now.AddDays(1));
        var night = new RaidNightService(reopened, afterMidnight);
        await reopened.Database.ExecuteSqlRawAsync("""
            ALTER TABLE "RaidNightShieldCredits" ADD CONSTRAINT "TestRejectCredit" CHECK (false) NOT VALID
            """);
        try
        {
            await night.ResolveThroughAsync(frozen.Id, DateOnly.MaxValue, default);
            throw new InvalidOperationException("Forced credit write failure did not abort the night.");
        }
        catch (DbUpdateException ex) when (ex.InnerException is PostgresException { ConstraintName: "TestRejectCredit" }) { }
        Check(!await reopened.RaidNights.AnyAsync(n => n.RaidRunId == frozen.Id) &&
            !await reopened.RaidNightShieldCredits.AnyAsync(c => c.RaidRunId == frozen.Id) &&
            await reopened.RaidRuns.Where(r => r.Id == frozen.Id).Select(r => r.StateVersion).SingleAsync() == shield.Value!.Version,
            "failed shield credit rolled back the night, combat changes and version");
        await reopened.Database.ExecuteSqlRawAsync("""
            ALTER TABLE "RaidNightShieldCredits" DROP CONSTRAINT "TestRejectCredit"
            """);
        Check(await night.ResolveThroughAsync(frozen.Id, DateOnly.MaxValue, default) == 1 &&
            await night.ResolveThroughAsync(frozen.Id, DateOnly.MaxValue, default) == 0 &&
            await reopened.RaidNightResults.CountAsync(r => r.RaidRunId == frozen.Id && r.RawDamage == 3 && r.Missed == 0) == 3,
            "challenge night uses frozen damage and can only be applied once");
        Check(await reopened.RaidNightResults.AnyAsync(x => x.RaidRunId == frozen.Id && x.AccountId == peer.Id &&
            x.HpAfter == x.HpBefore && x.Mitigated == 3), "ordinary shield preview matches actual HP");
        var credit = await reopened.RaidNightShieldCredits.SingleAsync(c => c.RaidRunId == frozen.Id);
        Check(credit.ActionId == shield.Value!.ActionId && credit.TargetAccountId == peer.Id && credit.Amount == 3 &&
            credit.BusinessDate == CheckInCalendar.DateAt(clock.Now.UtcDateTime),
            "the exact defense action receives the effective night mitigation");
        await RejectDuplicateAsync(options, new RaidNightShieldCredit
        {
            ActionId = credit.ActionId, RaidRunId = credit.RaidRunId, BusinessDate = credit.BusinessDate,
            TargetAccountId = credit.TargetAccountId, Amount = credit.Amount
        });
        await new RaidNightService(reopened, new Clock(frozen.EndsAt))
            .ResolveThroughAsync(frozen.Id, DateOnly.MaxValue, default);
        var settlement = await new RaidSettlementStore(reopened).FindAsync(frozen.Id, default);
        Check(settlement is { Reason: RaidEndReason.Timeout, ExperiencePercent: 100 } &&
            settlement.Contributions.Single(c => c.AccountId == account.Id).Contribution ==
                action.Value.Damage + support.Value.Healed + credit.Amount,
            "settlement freezes reason, original multiplier and all three contribution types");
        await CheckChallengeGrantsAsync(options, frozen, account.Id, settlement!.Contributions
            .Single(c => c.AccountId == account.Id).Contribution);

        await CheckReviewsAndImagesAsync(db, options, clock, account.Id, squad, members);
        await CheckContinuousCombatAsync(reopened, clock, frozenHard, legacy.Rules.BossMaxHp, members);
        await CheckHardWipeAsync(options, frozenHard, account.Id, peer.Id, squad.Id, members[1].Id);
        Console.WriteLine($"Ready issues PostgreSQL tests passed ({(upgrade ? "legacy upgrade" : "empty database")}).");
    }

    private static async Task<bool> ProcessSettlementAsync(DbContextOptions<HabitRaidDbContext> options,
        Guid runId, Clock clock)
    {
        await using var db = new HabitRaidDbContext(options);
        var grants = new RaidSettlementGrants(db, new ExperienceService(db, clock), new SettlementRewardStore(db));
        return await new RaidSettlementService(db, clock, new CheckInService(db, clock), grants,
            new SettlementNotificationStore(db)).ProcessAsync(runId, default);
    }

    private static async Task CheckChallengeGrantsAsync(DbContextOptions<HabitRaidDbContext> options, RaidRun run,
        Guid account, int amount)
    {
        var clock = new Clock(run.EndsAt);
        var results = await Task.WhenAll(Enumerable.Range(0, 3).Select(_ => ProcessSettlementAsync(options, run.Id, clock)));
        Check(results.Count(settled => settled) == 1, "concurrent challenge settlement awards exactly once");
        await using var read = new HabitRaidDbContext(options);
        var entry = await read.ExperienceEntries.AsNoTracking().SingleAsync(e => e.SourceId == run.Id);
        var progress = await read.UserProgresses.AsNoTracking().SingleAsync(p => p.AccountId == account);
        var items = await read.UserItems.CountAsync(i => i.AccountId == account);
        Check(entry.AccountId == account && entry.Amount == amount && progress.Experience == amount &&
            await read.SettlementRewards.CountAsync(r => r.RaidRunId == run.Id && r.AccountId == account) == 2 &&
            await read.UserItems.AnyAsync(i => i.AccountId == account && i.ItemId == run.Rules.VictoryItemId) &&
            !await ProcessSettlementAsync(options, run.Id, clock), "timeout granted personal XP and the eligible item once");
        var after = await read.UserProgresses.AsNoTracking().SingleAsync(p => p.AccountId == account);
        Check(after.Experience == progress.Experience && after.Level == progress.Level &&
            await read.UserItems.CountAsync(i => i.AccountId == account) == items, "replay leaves XP, level and inventory unchanged");
    }

    private static async Task CheckHardWipeAsync(DbContextOptions<HabitRaidDbContext> options, RaidRun run,
        Guid first, Guid second, Guid squad, Guid target)
    {
        await using var db = new HabitRaidDbContext(options);
        var clock = new Clock(run.StartedAt.AddHours(1));
        var snapshot = await db.RaidRuns.Include(r => r.Participants).SingleAsync(r => r.Id == run.Id);
        var players = await db.RaidCharacters.Where(c => c.RaidRunId == run.Id).ToArrayAsync();
        foreach (var participant in snapshot.Participants)
            participant.Contribution = participant.AccountId == first ? 36 : participant.AccountId == second ? 15 : 0;
        foreach (var player in players)
        {
            player.CurrentHp = player.AccountId == first || player.AccountId == second ? 12 : 1;
            player.Alive = true;
        }
        await db.SaveChangesAsync();
        db.ChangeTracker.Clear();
        await AwardActionPointsAsync(db, clock, first);
        var actions = new RaidActionService(db, clock, new CheckInService(db, clock));
        var shield = await actions.SubmitAsync(squad, run.Id, first,
            new(Guid.NewGuid(), "defense", snapshot.StateVersion, target), default);
        Check(shield.Value?.Shield == 4, "hard shield purchased");
        var before = new RaidPreparationService(db, new RaidCatalog(db), clock);
        Check((await before.BattleAsync(squad, second, run.Id, default)).Value?.MyRisk?.ExpectedDamage == 4 &&
            (await before.BattleAsync(squad, first, run.Id, default)).Value?.MyRisk?.ExpectedDamage == 8,
            "hard shield and bare previews");
        var next = new Clock(run.StartedAt.AddDays(1));
        var reconnect = new RaidPreparationService(db, new RaidCatalog(db), next);
        var state = (await reconnect.BattleAsync(squad, first, run.Id, default)).Value!;
        Check(state.Phase == "active" && state.Members.Count(m => m.Down) == 1 &&
            state.Members.Single(m => m.IsMe).CurrentHp == 4 &&
            state.Members.Single(m => m.MembershipId == target).CurrentHp == 8 &&
            state.Challenge!.MyContribution == 40 &&
            await new RaidNightService(db, next).ResolveThroughAsync(run.Id, DateOnly.MaxValue, default) == 0,
            "one knockout keeps challenge active and replay grants no extra shield credit");
        clock = new Clock(run.EndsAt.AddDays(2));
        var history = new RaidPreparationService(db, new RaidCatalog(db), clock);
        var ended = (await history.BattleAsync(squad, first, run.Id, default)).Value!;
        Check(ended.EndReason == "Wipe" && ended.NextMidnight == null &&
            ended.Challenge?.RemainingSeconds == 0 && await db.RaidNights.CountAsync(n => n.RaidRunId == run.Id) == 2 &&
            (await new RaidActionService(db, clock, new CheckInService(db, clock)).SubmitAsync(squad, run.Id,
                first, new(Guid.NewGuid(), "attack", ended.Version), default)).Error == "raid_ended",
            "offline wipe precedes timeout and blocks new actions");
        Check(!RaidNightService.DueDates(run.StartedAt, RaidOpening.NextMidnight(run.StartedAt),
            clock.Now, DateOnly.MaxValue).Any(), "deadline at midnight has no extra night");

        Check(await ProcessSettlementAsync(options, run.Id, clock) && !await ProcessSettlementAsync(options, run.Id, clock),
            "a challenge wipe settles only once");
        var report = (await new RaidReportService(db, new RaidSettlementStore(db)).ReadAsync(run.Id, first, default)).Value!;
        Check(report is { ExperiencePercent: 200, MyContribution: 40, Reason: "Wipe" } &&
            report.Reward!.Experience.Amount == 80 && report.Reward.Items.Length == 0 &&
            report.Ranking![0].IsMe && report.Ranking.Length == 3, "historical report matches grants");
        var postings = await db.ExperienceEntries.AsNoTracking().Where(e => e.SourceId == run.Id)
            .ToDictionaryAsync(e => e.AccountId, e => e.Amount);
        var settlement = await new RaidSettlementStore(db).FindAsync(run.Id, default);
        Check(settlement is { Reason: RaidEndReason.Wipe, ExperiencePercent: 200 } &&
            settlement.Contributions.All(c => c.FinalHp == 0) &&
            postings.Count == 2 && postings[first] == 80 && postings[second] == 30 &&
            !await db.SettlementRewards.AnyAsync(r => r.RaidRunId == run.Id && r.ItemId != null),
            "hard wipe grants full individual XP to fallen members without timeout items");
    }

    private static void CheckAuxiliaryCredit()
    {
        Check(RaidAction.ImmediateCredit("support", RaidBalance.Healing(5, 8, 10), 2) == 2 &&
            RaidAction.ImmediateCredit("defense", 4, 2) == 0 &&
            RaidAction.ImmediateCredit("rescue", 5, 2) == 0 &&
            RaidAction.ImmediateCredit("rescue", 5, null) == 5, "effective support and legacy rescue");
        var target = Guid.NewGuid();
        RaidAction Shield(int version) => new()
        {
            AccountId = Guid.NewGuid(), TargetAccountId = target, Kind = "defense",
            VersionAfter = version, EffectAmount = 4
        };
        var first = Shield(1);
        var second = Shield(2);
        (RaidAction, int)[] Allocate(int absorbed) => RaidShields.Credits([second, first],
            [new RaidNightResult { AccountId = target, Mitigated = absorbed }])
            .Select(c => (c.Action, c.Amount)).ToArray();
        Check(Allocate(0).Length == 0 && Allocate(3).SequenceEqual([(first, 3)]) &&
            Allocate(6).SequenceEqual([(first, 4), (second, 2)]), "shield owners share only consumed damage in purchase order");
    }

    private static async Task CheckContinuousCombatAsync(HabitRaidDbContext db, Clock clock, RaidRun run,
        int legacyLimit, SquadMembership[] members)
    {
        var actor = members[0];
        var actorId = actor.AccountId!.Value;
        var helperId = members[1].AccountId!.Value;
        var service = new RaidActionService(db, clock, new CheckInService(db, clock));
        await AwardActionPointsAsync(db, clock, actorId);
        await AwardActionPointsAsync(db, clock, helperId);
        var character = db.RaidCharacters.Where(c => c.RaidRunId == run.Id && c.AccountId == actorId);
        await character.ExecuteUpdateAsync(s => s.SetProperty(c => c.Attack, legacyLimit + 10));
        var first = await service.SubmitAsync(actor.SquadId, run.Id, actorId,
            new(Guid.NewGuid(), "attack", run.StateVersion), default);
        Check(first.Value is { BossHp: 0 } hit && hit.Damage > legacyLimit && hit.Contribution == hit.Damage,
            "challenge damage exceeds the entire legacy HP pool");
        await character.ExecuteUpdateAsync(s => s.SetProperty(c => c.CurrentHp, 0).SetProperty(c => c.Alive, false));
        var attempt = new SubmitRaidAction(Guid.NewGuid(), "attack", first.Value!.Version);
        Check((await service.SubmitAsync(actor.SquadId, run.Id, actorId, attempt, default)).Error ==
            "raid_character_down", "downed attacker cannot act");
        var rescue = new SubmitRaidAction(Guid.NewGuid(), "rescue", first.Value.Version, actor.Id);
        var saved = await service.SubmitAsync(actor.SquadId, run.Id, helperId, rescue, default);
        Check(saved.Value is { Contribution: 0, Healed: > 0 } &&
            (await service.SubmitAsync(actor.SquadId, run.Id, helperId, rescue, default)).Value == saved.Value,
            "rescue grants no healing credit and replays once");
        var next = attempt with { ExpectedVersion = saved.Value!.Version, RequestId = Guid.NewGuid() };
        var second = await service.SubmitAsync(actor.SquadId, run.Id, actorId, next, default);
        Check(second.Value is { Damage: > 0 } again && again.Contribution == first.Value.Damage + again.Damage &&
            (await service.SubmitAsync(actor.SquadId, run.Id, actorId, next, default)).Value == again &&
            await db.RaidActions.CountAsync(a => a.RaidRunId == run.Id) == 3,
            "rescue preserves contribution and the next attack is posted exactly once");
    }

    private static async Task AwardActionPointsAsync(HabitRaidDbContext db, Clock clock, Guid account)
    {
        for (var i = 0; i < 2; i++)
        {
            var habit = Guid.NewGuid();
            db.Habits.Add(new Habit { Id = habit, AccountId = account, Name = $"Funding {habit.ToString("N")[..8]}",
                CreatedAtUtc = clock.Now.UtcDateTime });
            db.CheckInPlans.Add(new CheckInPlan { Id = Guid.NewGuid(), HabitId = habit, Version = 1, Method = "Count",
                TargetCount = 1, TargetUnit = "次", WeeklyTargetDays = 1, CreatedAtUtc = clock.Now.UtcDateTime });
            await db.SaveChangesAsync();
            var award = await new CheckInService(db, clock).SubmitAsync(account, habit,
                new(Guid.NewGuid(), 1, 1, null, null), default);
            Check(award.Value?.PointsAwarded == 1, "test action must be funded by a valid check-in credit");
        }
    }

    private static async Task CheckReviewsAndImagesAsync(HabitRaidDbContext db,
        DbContextOptions<HabitRaidDbContext> options, Clock clock, Guid author, Squad squad, SquadMembership[] members)
    {
        var habit = Guid.NewGuid();
        db.Habits.Add(new Habit { Id = habit, AccountId = author, Name = "Review", CreatedAtUtc = clock.Now.UtcDateTime });
        db.CheckInPlans.Add(new CheckInPlan { Id = Guid.NewGuid(), HabitId = habit, Version = 1,
            Method = CheckInPlan.ReviewMethod, TargetUnit = CheckInPlan.CountUnit, WeeklyTargetCount = 10,
            CreatedAtUtc = clock.Now.UtcDateTime });
        var request = Guid.NewGuid();
        ReviewSubmission Build(Guid requestId) => new()
        {
            Id = Guid.NewGuid(), AccountId = author, HabitId = habit, PlanVersion = 1, RequestId = requestId,
            SquadId = squad.Id, MembershipId = members[0].Id, SubmittedAt = clock.Now,
            WeekStart = Monday.AddDays(7), EndExclusive = Monday.AddDays(14)
        };
        var first = Build(request);
        var second = Build(Guid.NewGuid());
        second.Reviewers.AddRange(members.Skip(1).Select((m, index) => new ReviewInvitation
        {
            ReviewerId = m.AccountId!.Value, MembershipId = m.Id, Vote = index == 0 ? ReviewVote.Reject : null,
            DecidedAt = index == 0 ? clock.Now : null
        }));
        first.Status = ReviewStatus.Approved;
        first.ApprovedAt = clock.Now;
        first.Reviewers.AddRange(members.Skip(1).Select((m, index) => new ReviewInvitation
        {
            ReviewerId = m.AccountId!.Value, MembershipId = m.Id,
            Vote = index == 0 ? ReviewVote.Reject : ReviewVote.Approve, DecidedAt = clock.Now
        }));
        db.ReviewSubmissions.AddRange(first, second);
        await db.SaveChangesAsync();
        Check(await db.CheckInPlans.Where(p => p.HabitId == habit).Select(p => p.WeeklyTargetCount).SingleAsync() == 10 &&
            await db.ReviewSubmissions.CountAsync(s => s.HabitId == habit) == 2 &&
            await db.ReviewInvitations.Where(i => i.SubmissionId == first.Id).Select(i => i.Vote).Distinct().CountAsync() == 2,
            "weekly targets >7, same-day submissions, independently persisted votes");
        var another = Build(Guid.NewGuid());
        another.Status = ReviewStatus.Approved;
        another.ApprovedAt = clock.Now;
        var rejected = Build(Guid.NewGuid());
        rejected.Status = ReviewStatus.Rejected;
        var expired = Build(Guid.NewGuid());
        expired.Status = ReviewStatus.Expired;
        db.AddRange(another, rejected, expired);
        await db.SaveChangesAsync();
        var reader = new CheckInService(db, new Clock(clock.Now.AddDays(7)));
        var stats = await reader.WeekStatisticsAsync(author, null, default);
        var ids = await reader.AchievedHabitIdsAsync(author, clock.Now, default);
        Check(stats.Habits.Single(s => s.HabitId == habit) is { Target: 10, Completed: 2, Unit: "次" } &&
            RaidBalance.Inspiration(6, 1, ids.Where(x => x == habit)).BonusPercent == 10 &&
            !(await reader.AchievedHabitIdsAsync(author, clock.Now.AddDays(1), default)).Contains(habit),
            "approved records counted twice in report but once for daily inspiration");
        await RejectDuplicateAsync(options, Build(request));
        await RejectDuplicateAsync(options, new ReviewInvitation
            { SubmissionId = first.Id, ReviewerId = members[1].AccountId!.Value, MembershipId = members[1].Id });
        await db.SquadMemberships.Where(m => m.Id == members[1].Id).ExecuteUpdateAsync(set => set
            .SetProperty(m => m.EndedAtUtc, clock.Now.UtcDateTime).SetProperty(m => m.EndReason, "Left"));
        var historical = await db.ReviewSubmissions.AsNoTracking().Include(s => s.Reviewers)
            .SingleAsync(s => s.Id == first.Id);
        Check(historical.SquadId == squad.Id && historical.ApprovedAt == clock.Now &&
            historical.WeekStart == Monday.AddDays(7) && historical.EndExclusive == Monday.AddDays(14) &&
            historical.Reviewers.Any(i => i.MembershipId == members[1].Id && i.Vote == ReviewVote.Reject) &&
            historical.Reviewers.Any(i => i.MembershipId == members[2].Id && i.Vote == ReviewVote.Approve),
            "frozen week, approval, and each reviewer's decision survive leaving the squad");

        using var bitmap = new SKBitmap(4, 2);
        bitmap.Erase(SKColors.Green);
        using var png = bitmap.Encode(SKEncodedImageFormat.Png, 100);
        var original = png.ToArray();
        var images = new EvidenceImageStore(db, clock);
        Check(await UploadAsync(images, author, "image/jpeg", original) == null &&
            await UploadAsync(images, author, "image/png", new byte[EvidenceImageStore.MaxBytes + 1]) == null &&
            await UploadAsync(images, author, "image/png", original[..24]) == null,
            "format mismatch, oversized input, and incomplete image must be rejected");
        using var jpeg = bitmap.Encode(SKEncodedImageFormat.Jpeg, 90);
        var withExif = AddLocationExif(jpeg.ToArray());
        var keep = await UploadAsync(images, author, "image/jpeg", withExif) ?? throw new Exception("Upload failed");
        var expire = await UploadAsync(images, author, "image/png", original) ?? throw new Exception("Upload failed");
        var other = await UploadAsync(images, members[1].AccountId!.Value, "image/png", original)
            ?? throw new Exception("Upload failed");
        Check(!await images.BindAsync(author, second.Id, [keep.ImageId, other.ImageId], default) &&
            !await images.BindAsync(members[1].AccountId!.Value, second.Id, [keep.ImageId], default) &&
            await images.BindAsync(author, second.Id, [keep.ImageId], default) &&
            await images.BindAsync(author, second.Id, [keep.ImageId], default), "binding is atomic, owner-only and idempotent");
        var b = members[1].AccountId!.Value;
        var c = members[2].AccountId!.Value;
        var boundary = new DateTimeOffset(CheckInCalendar.StartUtc(second.EndExclusive));
        var beforeBoundary = new CheckInService(db, new Clock(boundary.AddSeconds(-1)));
        Check((await beforeBoundary.ReviewInboxAsync(b, default)).Length == 0 &&
            (await beforeBoundary.ReviewInboxAsync(c, default)).Single() is { CanDecide: true } inbox &&
            inbox.Id == second.Id && inbox.ImageIds.SequenceEqual([keep.ImageId]) &&
            (await beforeBoundary.ReviewDetailsAsync(c, first.Id, default)).Value is
                { CanDecide: false, Status: ReviewStatus.Approved } &&
            (await beforeBoundary.ReviewDetailsAsync(b, first.Id, default)).Status == 404 &&
            (await beforeBoundary.ReviewDetailsAsync(b, second.Id, default)).Status == 404 &&
            (await beforeBoundary.ReviewDetailsAsync(Guid.NewGuid(), second.Id, default)).Status == 404,
            "inbox contains pending work only and approvers retain read-only access until Monday");
        var atBoundary = new CheckInService(db, new Clock(boundary));
        var beforeImage = new EvidenceImageStore(db, new Clock(boundary.AddTicks(-1)));
        var atImage = new EvidenceImageStore(db, new Clock(boundary));
        var shared = await beforeImage.ReadAsync(c, keep.ImageId, default);
        var archived = await atImage.ReadAsync(author, keep.ImageId, default);
        Check(shared != null && archived != null && shared.Bytes.SequenceEqual(archived.Bytes) &&
            await beforeImage.ReadAsync(b, keep.ImageId, default) == null &&
            await atImage.ReadAsync(c, keep.ImageId, default) == null,
            "Shanghai Monday revokes the same image link precisely and preserves the author's image");
        var archive = (await atBoundary.ReviewArchiveAsync(author, second.WeekStart, default)).Value!;
        Check((await atBoundary.ReviewInboxAsync(c, default)).Length == 0 &&
            (await atBoundary.ReviewDetailsAsync(c, first.Id, default)).Status == 404 &&
            (await atBoundary.ReviewDetailsAsync(c, second.Id, default)).Status == 404 &&
            (await atBoundary.ReviewDetailsAsync(author, second.Id, default)).Value is
                { CanDecide: false, Status: ReviewStatus.Expired } &&
            archive.Single(r => r.Id == first.Id).Status == ReviewStatus.Approved &&
            archive.Single(r => r.Id == rejected.Id).Status == ReviewStatus.Rejected &&
            archive.Single(r => r.Id == second.Id).Status == ReviewStatus.Expired &&
            (await atBoundary.ReviewArchiveAsync(c, second.WeekStart, default)).Value!.Length == 0 &&
            (await atBoundary.ReviewArchiveAsync(author, second.WeekStart.AddDays(1), default)).Status == 400,
            "Shanghai Monday closes pending reviews immediately, and only the author sees historical results");
        await db.SquadMemberships.Where(m => m.Id == members[2].Id).ExecuteUpdateAsync(set => set
            .SetProperty(m => m.EndedAtUtc, clock.Now.UtcDateTime).SetProperty(m => m.EndReason, "Left"));
        Check((await beforeBoundary.ReviewDetailsAsync(c, second.Id, default)).Status == 404,
            "leaving the original membership immediately revokes full detail access");
        await using var newProcessContext = new HabitRaidDbContext(options);
        var cleaner = new EvidenceImageStore(newProcessContext, new Clock(clock.Now.AddDays(2)));
        Check(await cleaner.ReadAsync(author, expire.ImageId, default) == null,
            "an expired draft is unreadable even before the cleanup worker runs");
        var pending = Build(Guid.NewGuid());
        newProcessContext.ReviewSubmissions.Add(pending);
        await newProcessContext.SaveChangesAsync();
        Check(!await cleaner.BindAsync(author, pending.Id, [expire.ImageId], default), "expired drafts cannot bind");
        var fresh = await UploadAsync(cleaner, author, "image/png", original) ?? throw new Exception("Upload failed");
        Check(await cleaner.CleanExpiredAsync(default) == 2 &&
            !await newProcessContext.EvidenceImages.AnyAsync(i => i.Id == expire.ImageId || i.Id == other.ImageId) &&
            await newProcessContext.EvidenceImages.AnyAsync(i => i.Id == fresh.ImageId && i.SubmissionId == null),
            "cleanup removes expired drafts while keeping an unexpired draft");
        var retained = await newProcessContext.EvidenceImages.SingleAsync(i => i.Id == keep.ImageId);
        using var decoded = SKBitmap.Decode(retained.Content);
        Check(decoded is { Width: 2, Height: 4 } && retained.SubmissionId == second.Id
            && retained.Content.AsSpan().IndexOf("Exif\0\0"u8) < 0,
            "bound image survives cleanup with correct orientation and no GPS EXIF");
    }

    private static byte[] AddLocationExif(byte[] jpeg)
    {
        // Little-endian EXIF: rotate 90° clockwise and include a GPS IFD with a synthetic latitude.
        var exif = Convert.FromHexString(
            "45786966000049492A0008000000020012010300010000000600000025880400010000002600000000000000" +
            "020001000200020000004E000000020005000300000044000000000000001E0000000100000000000000010000000000000001000000");
        using var buffer = new MemoryStream();
        buffer.Write(jpeg.AsSpan(0, 2));
        buffer.Write([0xff, 0xe1]);
        Span<byte> length = stackalloc byte[2];
        BinaryPrimitives.WriteUInt16BigEndian(length, checked((ushort)(exif.Length + 2)));
        buffer.Write(length);
        buffer.Write(exif);
        buffer.Write(jpeg.AsSpan(2));
        return buffer.ToArray();
    }

    private static async Task<UploadedEvidence?> UploadAsync(EvidenceImageStore store, Guid author, string type, byte[] bytes)
    {
        using var data = new MemoryStream(bytes);
        return await store.UploadAsync(author, new FormFile(data, 0, bytes.Length, "file", "test")
            { Headers = new HeaderDictionary(), ContentType = type }, default);
    }

    private static async Task RejectDuplicateAsync(DbContextOptions<HabitRaidDbContext> options, object value)
    {
        await using var db = new HabitRaidDbContext(options);
        db.Add(value);
        try { await db.SaveChangesAsync(); }
        catch (DbUpdateException error) when (error.InnerException is PostgresException { SqlState: "23505" }) { return; }
        throw new InvalidOperationException("Expected unique constraint violation");
    }

    private static async Task<RaidRun> StartAsync(HabitRaidDbContext db, Squad squad, SquadMembership[] members,
        string objective, string difficulty, DateTimeOffset now)
    {
        var rule = (await new RaidCatalog(db).ListAvailableAsync(default)).Single().Rules;
        var id = Guid.NewGuid();
        db.Add(new RaidPreparation { Id = id, SquadId = squad.Id, CurrentVersion = 1 });
        db.Add(new RaidPreparationVersion { RaidPreparationId = id, Version = 1, CreatedAt = now,
            RaidRuleVersionId = rule.Id, Objective = objective, Difficulty = difficulty, DurationMinutes = 2880 });
        db.AddRange(members.Select(m => new RaidPreparationMember { RaidPreparationId = id, Version = 1,
            MembershipId = m.Id, AccountId = m.AccountId!.Value, Participating = true, ConfirmedAt = now }));
        await db.SaveChangesAsync();
        return await new RaidSnapshotStore(db, new Clock(now), new(true)).StartAsync(squad.Id, id, 1, default)
            ?? throw new InvalidOperationException("Expected an opening run");
    }

    private static async Task CheckConcurrentSettingsAsync(DbContextOptions<HabitRaidDbContext> options, Guid account)
    {
        var protection = new EphemeralDataProtectionProvider();
        var config = new ConfigurationBuilder().Build();
        var start = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        var writes = Enumerable.Range(0, 8).Select(async n =>
        {
            await using var db = new HabitRaidDbContext(options);
            var settings = new AgentSettingsService(db, protection, config);
            await start.Task;
            var error = await settings.SaveAsync(account, new()
            {
                Model = $"model-{n}", BaseUrl = $"https://gateway-{n}.example/v1", ApiKey = $"test-only-{n}"
            }, default);
            Check(error == null, "Concurrent settings save failed");
        }).ToArray();
        start.SetResult();
        await Task.WhenAll(writes);
        await using var verify = new HabitRaidDbContext(options);
        var saved = new AgentSettingsService(verify, protection, config);
        var endpoint = await saved.ResolveAsync(account, default);
        Check(Enumerable.Range(0, 8).Any(n => endpoint.Model == $"model-{n}" &&
            endpoint.BaseUrl == $"https://gateway-{n}.example/v1" && endpoint.Key == $"test-only-{n}"),
            "Concurrent writes must keep the model, gateway and credential together");
        await saved.SaveAsync(account, null, default);
    }

    private static Account NewAccount(string name) =>
        new() { Id = Guid.NewGuid(), Email = $"{name}@example.test", PasswordHash = "fixture" };

    private static void Check(bool value, string message)
    {
        if (!value) throw new InvalidOperationException(message);
    }

    private sealed class Clock(DateTimeOffset now) : TimeProvider
    {
        public DateTimeOffset Now => now;
        public override DateTimeOffset GetUtcNow() => now;
    }
}
