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

internal static partial class RaidActionPostgresTests
{
    internal static RaidSettlementService NewSettlementService(HabitRaidDbContext db, TimeProvider clock) =>
        new(db, clock, new(db, clock), new(db, new ExperienceService(db, clock), new SettlementRewardStore(db)),
            new SettlementNotificationStore(db));

    private static async Task CheckSettlementRecoveryAsync(DbContextOptions<HabitRaidDbContext> options,
        HabitRaidDbContext db, int port, Guid databaseId)
    {
        var (runId, first, second) = await SeedAsync(db, "settlement-recovery");
        await FundAsync(options, first);
        await FundAsync(options, second);
        var clock = new Clock(Start.AddMinutes(1));
        var actions = new RaidActionStore(db, clock);
        var run = (await actions.FindLatestAsync(runId, default))!;
        var players = run.Participants.Select(p => new RaidCharacter
        {
            RaidRunId = runId, AccountId = p.AccountId, DisplayName = "Adventurer", GrowthVersion = 1,
            Level = 1, MaxHp = 16, CurrentHp = 16, Attack = 6, Defense = 4, Alive = true, RescueLimit = 1
        }).ToArray();
        db.RaidCharacters.AddRange(players);
        db.Add(new UserItem { AccountId = first, ItemId = "tide" });
        db.Add(new UserProgress { AccountId = first, EquippedFrameId = "tide" });
        await db.SaveChangesAsync();
        db.ChangeTracker.Clear();

        Require(await actions.AppendAsync(
            new(runId, first, Guid.NewGuid(), 0, "attack", 4, 20, 1, EffectAmount: 20), PostAsync, default) is not null,
            "First contributor could not act");
        Require(await actions.AppendAsync(
            new(runId, second, Guid.NewGuid(), 1, "attack", 0, 4, 1, EffectAmount: 4), PostAsync, default,
            updated => RaidEnd.Finish(db, updated, clock.GetUtcNow(), players)) is not null,
            "Second contributor could not end the raid");
        var store = new RaidSettlementStore(db);
        Require(await store.FindAsync(runId, default) is { Reason: RaidEndReason.Victory, Phase: SettlementPhase.Pending },
            "Combat did not create pending settlement");
        var checkIns = new CheckInService(db, clock);
        var used = await checkIns.UsedCheckInIdsAsync(runId, default);
        Require(used.Length == 2, "Expected one real check-in credit per contributor");

        await db.Database.ExecuteSqlRawAsync("""
            ALTER TABLE "SettlementNotifications" ADD CONSTRAINT "TestSettlementRecoveryFailure" CHECK (false) NOT VALID
            """);
        try
        {
            await NewSettlementService(db, clock).ProcessAsync(runId, default);
            throw new Exception("Injected settlement failure did not fire");
        }
        catch (PostgresException error) when (error.ConstraintName == "TestSettlementRecoveryFailure")
        {
            Require(await store.FindAsync(runId, default) is { Phase: SettlementPhase.Failed, CompletedAtUtc: null } &&
                !await db.ExperienceEntries.AnyAsync(e => e.SourceId == runId) &&
                !await db.SettlementRewards.AnyAsync(r => r.RaidRunId == runId) &&
                !await db.SettlementNotifications.AnyAsync(n => n.RaidRunId == runId) &&
                !await db.DailyCheckIns.AnyAsync(c => used.Contains(c.Id) && c.SettledAtUtc != null) &&
                !await db.UserItems.AnyAsync(i => (i.AccountId == first || i.AccountId == second) && i.ItemId == "leaf"),
                "Failed settlement left partially committed grants, notices or check-in markers");
        }
        finally
        {
            await db.Database.ExecuteSqlRawAsync("""
                ALTER TABLE "SettlementNotifications" DROP CONSTRAINT "TestSettlementRecoveryFailure"
                """);
        }

        using var workerOne = Recover();
        using var workerTwo = Recover();
        await Task.WhenAll(workerOne.WaitForExitAsync(), workerTwo.WaitForExitAsync());
        Require(workerOne.ExitCode == 0 && workerTwo.ExitCode == 0, "Restart recovery failed");
        var completed = await store.FindAsync(runId, default);
        Require(completed is { Phase: SettlementPhase.Completed, CompletedAtUtc: not null } &&
            !await NewSettlementService(db, clock).ProcessAsync(runId, default), "Completed raid was claimed twice");
        Require(await db.ExperienceEntries.CountAsync(e => e.SourceId == runId && e.Amount == (e.AccountId == first ? 8 : 1)) == 2 &&
            await db.SettlementRewards.CountAsync(r => r.RaidRunId == runId) == 4 &&
            await db.SettlementNotifications.CountAsync(n => n.RaidRunId == runId) == 2 &&
            await db.DailyCheckIns.CountAsync(c => used.Contains(c.Id) && c.SettledAtUtc != null) == 2 &&
            await db.DailyCheckIns.CountAsync(c => (c.AccountId == first || c.AccountId == second) && c.SettledAtUtc == null) == 2 &&
            await db.UserProgresses.CountAsync(p => (p.AccountId == first || p.AccountId == second) &&
                p.Experience == (p.AccountId == first ? 8 : 1) && p.Level == 1) == 2, "Retry duplicated or omitted settlement outputs");
        var profile = new ProfileService(db);
        Require((await profile.ReadItemsAsync(first, default)) is
            [{ Id: "leaf", Equipped: false, SourceRaidRunIds.Length: 1 }, { Id: "tide", Equipped: true }] &&
            (await profile.ReadItemsAsync(second, default)) is
            [{ Id: "leaf", Equipped: false, SourceRaidRunIds.Length: 1 }], "Inventory changed incorrectly");
        Console.WriteLine("Settlement recovery: Failed to Completed in a fresh process, exactly 2 XP, 4 rewards, 2 notices and 2 locked credits");

        Process Recover() => Process.Start(new ProcessStartInfo("dotnet")
        {
            UseShellExecute = false,
            ArgumentList = { typeof(RaidActionPostgresTests).Assembly.Location, "--recover-settlement",
                port.ToString(), databaseId.ToString(), runId.ToString() }
        }) ?? throw new Exception("Could not start a settlement recovery process");
    }
}
