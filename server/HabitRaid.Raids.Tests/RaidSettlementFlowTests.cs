using System.Diagnostics;
using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.Identity.Application;
using HabitRaid.Api.Modules.Notifications.Infrastructure;
using HabitRaid.Api.Modules.Raids.Application;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Modules.Rewards.Application;
using HabitRaid.Api.Modules.Rewards.Domain;
using HabitRaid.Api.Modules.Rewards.Infrastructure;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;
using Npgsql;

internal static class RaidSettlementFlowTests
{
    internal static RaidSettlementService Service(HabitRaidDbContext db, TimeProvider clock) =>
        new(db, clock, new(db, clock), new(db, clock), new(db), new(db));

    internal static void Rules()
    {
        var rules = new RaidRunRules(Guid.NewGuid(), "Squad", Guid.NewGuid(), "guardian", "Guardian", Guid.NewGuid(), 2,
            "defeat-boss", "normal", 1440, 2, 1, 24, 2, 2, 20, 1, 1, 1, 1, 15, "leaf");
        var run = Guid.NewGuid();
        var active = Guid.NewGuid();
        var idle = Guid.NewGuid();
        List<RaidSettlementContribution> contributions =
        [
            new() { RaidRunId = run, AccountId = idle, Contribution = 0, FinalHp = 16 },
            new() { RaidRunId = run, AccountId = active, Contribution = 1, FinalHp = 0 }
        ];
        var victory = new RaidSettlement { RaidRunId = run, Reason = RaidEndReason.Victory, Contributions = contributions };
        var grants = RaidRewardRules.Calculate(victory, rules);
        Require(grants.Single(g => g.AccountId == active) is { Experience: 15, ItemId: "leaf", NoRewardReason: null } &&
            grants.Single(g => g.AccountId == idle) is { Experience: 0, ItemId: null, NoRewardReason: "no_contribution" } &&
            grants.SequenceEqual(RaidRewardRules.Calculate(victory, rules)),
            "The frozen version and positive contribution must determine rewards even after a knockout");
        foreach (var reason in new[] { RaidEndReason.Wipe, RaidEndReason.Timeout })
        {
            var failure = new RaidSettlement { RaidRunId = run, Reason = reason, Contributions = contributions };
            Require(RaidRewardRules.Calculate(failure, rules).All(g => g.Experience == 0 && g.ItemId == null &&
                g.NoRewardReason == (reason == RaidEndReason.Wipe ? "raid_wipe" : "raid_timeout")),
                "A loss awarded the victory prize");
        }
        Require(RaidHistoryCursor.Parse("bad") is null, "Invalid cursor was accepted");
    }

    internal static async Task RunAsync(DbContextOptions<HabitRaidDbContext> options, int port, Guid databaseId)
    {
        await using var db = new HabitRaidDbContext(options);
        var (runId, first, second) = await RaidActionPostgresTests.SeedAsync(db, "settlement-flow");
        await RaidActionPostgresTests.FundAsync(options, first);
        await RaidActionPostgresTests.FundAsync(options, second);
        var store = new RaidSettlementStore(db);
        var run = (await new RaidActionStore(db, TimeProvider.System).FindLatestAsync(runId, default))!;
        var actionClock = new Clock(run.StartedAt.AddMinutes(1));
        SeedCharacters(run);
        db.Add(new UserItem { AccountId = first, ItemId = "tide" });
        db.Add(new UserProgress { AccountId = first, EquippedFrameId = "tide" });
        await db.SaveChangesAsync();
        db.ChangeTracker.Clear();

        var actions = new RaidActionStore(db, actionClock);
        var write = new RaidActionWrite(runId, first, Guid.NewGuid(), 0, "Attack", 0, 24, 1, EffectAmount: 24);
        var posting = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        var release = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        var winningAction = actions.AppendAsync(write, async (ctx, id, input, ct) =>
        {
            posting.SetResult();
            await release.Task.WaitAsync(TimeSpan.FromSeconds(10), ct);
            return await PostAsync(ctx, id, input, ct);
        }, default);
        await posting.Task.WaitAsync(TimeSpan.FromSeconds(10));
        await using (var timeoutContext = new HabitRaidDbContext(options))
        {
            var competingTimeout = new RaidSettlementStore(timeoutContext).CloseExpiredAsync(runId, run.EndsAt, default);
            release.SetResult();
            Require(await winningAction is not null && !await competingTimeout,
                "Timeout competing for a run lock overwrote the winning action");
        }
        Require(await actions.AppendAsync(write with { RequestId = Guid.NewGuid(), ExpectedVersion = 1 },
            (_, _, _, _) => throw new Exception("An ended run attempted another debit"), default) is null,
            "Ended raid accepted a new action");
        Require(await store.FindAsync(runId, default) is { Phase: SettlementPhase.Pending, FinalBossHp: 0 },
            "Winning action did not stage a settlement");
        Require(!await store.CloseExpiredAsync(runId, run.EndsAt, default), "Expiry overwrote the victory result");

        var queries = new RaidSettlementQueries(db);
        Require(await queries.ReportAsync(runId, first, default) is { MyRewards: null } &&
            await queries.ReportAsync(runId, Guid.NewGuid(), default) is null, "Pending or foreign report leaked data");
        var checkIns = new CheckInService(db, actionClock);
        var used = (await checkIns.UsedCheckInIdsAsync(runId, default)).Single();
        var spare = await db.DailyCheckIns.Where(c => c.AccountId == first && c.Id != used).Select(c => c.Id).SingleAsync();
        Require((await checkIns.WithdrawAsync(first, used, default)).Error?.ErrorCode == "check_in_already_spent",
            "Spent check-in was withdrawable before settlement");
        await using (var transaction = await db.Database.BeginTransactionAsync())
        {
            await checkIns.LockForSettlementAsync(runId, run.EndsAt, default);
            await using var withdrawContext = new HabitRaidDbContext(options);
            var withdrawal = new CheckInService(withdrawContext, actionClock).WithdrawAsync(first, used, default);
            await transaction.CommitAsync();
            Require((await withdrawal).Error?.ErrorCode == "check_in_already_settled",
                "A competing withdrawal ignored the settlement row lock");
        }
        // Reset the commit-time fixture to exercise the worker's own rollback path below.
        await db.DailyCheckIns.Where(c => c.Id == used)
            .ExecuteUpdateAsync(set => set.SetProperty(c => c.SettledAtUtc, (DateTime?)null));

        await db.Database.ExecuteSqlRawAsync("""
            ALTER TABLE "SettlementNotifications" ADD CONSTRAINT "TestSettlementFailure" CHECK (false) NOT VALID
            """);
        try
        {
            await Service(db, actionClock).ProcessAsync(runId, default);
            throw new Exception("Injected settlement failure did not fire");
        }
        catch (PostgresException error) when (error.ConstraintName == "TestSettlementFailure")
        {
            Require(await store.FindAsync(runId, default) is { Phase: SettlementPhase.Failed, CompletedAtUtc: null } &&
                !await db.ExperienceEntries.AnyAsync(e => e.SourceId == runId) &&
                !await db.SettlementRewards.AnyAsync(r => r.RaidRunId == runId) &&
                !await db.SettlementNotifications.AnyAsync(n => n.RaidRunId == runId) &&
                !await db.UserItems.AnyAsync(i => i.AccountId == first && i.ItemId == "leaf") &&
                await SettledAt() is null, "Failed settlement left part of the result committed");
        }
        finally
        {
            await db.Database.ExecuteSqlRawAsync("""
                ALTER TABLE "SettlementNotifications" DROP CONSTRAINT "TestSettlementFailure"
                """);
        }

        using var firstWorker = Recover();
        using var secondWorker = Recover();
        await Task.WhenAll(firstWorker.WaitForExitAsync(), secondWorker.WaitForExitAsync());
        Require(firstWorker.ExitCode == 0 && secondWorker.ExitCode == 0, "Settlement did not recover after restart");
        var completed = await store.FindAsync(runId, default);
        Require(completed is { Phase: SettlementPhase.Completed, CompletedAtUtc: not null } &&
            !await Service(db, actionClock).ProcessAsync(runId, default), "Completion replay was not idempotent");
        Require(await SettledAt() == completed!.EndedAtUtc.UtcDateTime &&
            (await checkIns.WithdrawAsync(first, used, default)).Error?.ErrorCode == "check_in_already_settled" &&
            (await checkIns.WithdrawAsync(first, spare, default)).Status == 200, "Wrong check-in was locked");
        Require(await db.SettlementRewards.CountAsync(r => r.RaidRunId == runId) == 2 &&
            await db.SettlementNotifications.CountAsync(n => n.RaidRunId == runId) == 2 &&
            await db.ExperienceEntries.CountAsync(e => e.SourceId == runId) == 1, "Reward or notice was duplicated");

        var profiles = new ProfileService(db);
        Require(await profiles.ReadAsync(first, default) is { Experience: 10, Level: 2, AvatarFrame.Id: "tide" } &&
            (await profiles.ReadItemsAsync(first, default)) is
                [{ Id: "leaf", Equipped: false, SourceRaidRunIds.Length: 1 }, { Id: "tide", Equipped: true }] &&
            (await profiles.ReadItemsAsync(second, default)).Length == 0, "Inventory or profile changed incorrectly");

        await using (var transaction = await db.Database.BeginTransactionAsync())
        {
            await new ExperienceService(db, actionClock).PostAsync(first, Guid.NewGuid(), 120, 1, default);
            await transaction.CommitAsync();
        }
        var report = await queries.ReportAsync(runId, first, default);
        Require(report?.MyRewards is { Experience: { Amount: 10, ExperienceBefore: 0, ExperienceAfter: 10,
            LevelBefore: 1, LevelAfter: 2 }, Items: [{ Id: "leaf" }], NoRewardReason: null } &&
            (await queries.ReportAsync(runId, second, default))?.MyRewards is
                { Experience: null, Items.Length: 0, NoRewardReason: "no_contribution" },
            "Report did not retain original progression or exposed another player's reward");

        var (expiredRun, _, _) = await RaidActionPostgresTests.SeedAsync(db, "settlement-timeout");
        await using (var otherContext = new HabitRaidDbContext(options))
        {
            var timeout = new RaidSettlementStore(otherContext);
            Require(await timeout.CloseExpiredAsync(expiredRun, run.EndsAt, default) &&
                await timeout.FindAsync(expiredRun, default) is { Reason: RaidEndReason.Timeout },
                "Timeout without an online player was not persisted");
            Require(await new RaidActionStore(otherContext, new Clock(run.EndsAt)).AppendAsync(
                write with { RaidRunId = expiredRun, RequestId = Guid.NewGuid() },
                (_, _, _, _) => throw new Exception("Expired action reached debit"), default) is null,
                "An action on the deadline was accepted");
        }

        var (wipeRun, _, _) = await RaidActionPostgresTests.SeedAsync(db, "settlement-wipe");
        var night = CheckInCalendar.DateAt(run.StartedAt.UtcDateTime);
        var midnight = CheckInCalendar.StartUtc(night.AddDays(1));
        await using (var transaction = await db.Database.BeginTransactionAsync())
        {
            var atNight = (await store.LockRunAsync(wipeRun, default))!;
            atNight.Participants.AddRange(await db.Set<RaidRunParticipant>().AsNoTracking()
                .Where(p => p.RaidRunId == wipeRun).ToListAsync());
            db.RaidRuns.Attach(atNight);
            SeedCharacters(atNight);
            await db.SaveChangesAsync();
            await db.RaidCharacters.Where(c => c.RaidRunId == wipeRun).ExecuteUpdateAsync(set => set
                .SetProperty(c => c.CurrentHp, 0).SetProperty(c => c.Alive, false));
            new RaidNightStore(db).Stage(atNight, night, midnight, atNight.Participants.Select(p => new RaidNightResult
            {
                RaidRunId = wipeRun, AccountId = p.AccountId, BusinessDate = night, RuleVersion = atNight.Rules.RuleVersion,
                Missed = 8, RawDamage = 16, HpBefore = 16, HpAfter = 0
            }).ToArray());
            await db.SaveChangesAsync();
            await transaction.CommitAsync();
        }
        Require(await store.FindAsync(wipeRun, default) is
            { Reason: RaidEndReason.Wipe, FinalBossHp: 24, Contributions: [{ FinalHp: 0 }, { FinalHp: 0 }] },
            "Night wipe did not freeze the final player HP");
        Console.WriteLine("Settlement flow: rollback, recovery, original advancement, inventory, concurrent withdrawal and all three endings verified");

        void SeedCharacters(RaidRun target)
        {
            foreach (var player in target.Participants)
                db.RaidCharacters.Add(new RaidCharacter
                {
                    RaidRunId = target.Id, AccountId = player.AccountId, DisplayName = "Test player",
                    GrowthVersion = 1, Level = 1, MaxHp = 16, CurrentHp = 16, Attack = 6, Defense = 4,
                    Alive = true, RescueLimit = 1
                });
        }
        Task<DateTime?> SettledAt() => db.DailyCheckIns.Where(c => c.Id == used).Select(c => c.SettledAtUtc).SingleAsync();
        async Task<Guid?> PostAsync(HabitRaidDbContext ctx, Guid id, RaidActionWrite input, CancellationToken ct) =>
            (await new CheckInService(ctx, actionClock).DebitRaidAsync(input.AccountId, runId, id, input.PointCost, ct)).LedgerEntryId;
        Process Recover() => Process.Start(new ProcessStartInfo("dotnet")
        {
            UseShellExecute = false,
            ArgumentList = { typeof(RaidSettlementFlowTests).Assembly.Location, "--recover-settlement",
                port.ToString(), databaseId.ToString(), runId.ToString() }
        }) ?? throw new Exception("Could not start a new settlement worker");
    }

    private static void Require(bool condition, string error)
    {
        if (!condition) throw new InvalidOperationException(error);
    }

    private sealed class Clock(DateTimeOffset instant) : TimeProvider
    {
        public override DateTimeOffset GetUtcNow() => instant;
    }
}
