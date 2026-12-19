using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.Raids.Application;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;
using Npgsql;

internal static partial class RaidActionPostgresTests
{
    private static async Task CheckSettlementIncomeAsync(DbContextOptions<HabitRaidDbContext> options,
        HabitRaidDbContext db)
    {
        var (runId, owner, other) = await SeedAsync(db, "settlement-income");
        await FundAsync(options, owner);
        await FundAsync(options, other);
        var clock = new Clock(Start.AddMinutes(1));
        var checkIns = new CheckInService(db, clock);
        var store = new RaidActionStore(db, clock);
        var run = (await store.FindLatestAsync(runId, default))!;
        var players = run.Participants.Select(p => new RaidCharacter
        {
            RaidRunId = runId, AccountId = p.AccountId, DisplayName = "Adventurer", GrowthVersion = 1,
            Level = 1, MaxHp = 16, CurrentHp = 16, Attack = 6, Defense = 4, Alive = true, RescueLimit = 1
        }).ToArray();
        db.RaidCharacters.AddRange(players);
        await db.SaveChangesAsync();
        db.ChangeTracker.Clear();

        var at = clock.GetUtcNow().AddMinutes(1);
        await using (var tx = await db.Database.BeginTransactionAsync())
        {
            try
            {
                await checkIns.LockForSettlementAsync(runId, at, default);
                throw new Exception("Active raid was accepted for settlement locking");
            }
            catch (InvalidOperationException error) when (error.Message == "Expected a frozen raid settlement.") { }
            await tx.RollbackAsync();
        }

        // This lethal-action fixture spends exactly one real check-in credit using the same store as gameplay.
        var hit = new RaidActionWrite(runId, owner, Guid.NewGuid(), 0, "attack", 0, 24, 1, EffectAmount: 24);
        Require(await store.AppendAsync(hit, PostAsync, default,
            updated => RaidEnd.Finish(db, updated, clock.GetUtcNow(), players)) is not null,
            "Could not create a frozen victory settlement");
        Require(await new RaidSettlementStore(db).FindAsync(runId, default) is
            { Reason: RaidEndReason.Victory, Phase: SettlementPhase.Pending }, "Missing settlement");

        var used = (await checkIns.UsedCheckInIdsAsync(runId, default)).Single();
        var spare = await db.DailyCheckIns.Where(c => c.AccountId == owner && c.Id != used).Select(c => c.Id).SingleAsync();
        var usedRow = db.DailyCheckIns.Where(c => c.Id == used);
        var spareRow = db.DailyCheckIns.Where(c => c.Id == spare);
        var otherRows = db.DailyCheckIns.Where(c => c.AccountId == other);
        var ledger = db.ActionPointLedgerEntries.Where(e => e.AccountId == owner);
        var balance = db.ActionPointAccounts.Where(a => a.AccountId == owner);

        Require(await balance.Select(a => a.Balance).SingleAsync() == 1 && await ledger.CountAsync() == 3 &&
            (await WithdrawAsync(used)).Error?.ErrorCode == "check_in_already_spent",
            "Expected one unused point and one spent credit before settlement");

        // Simulate a failure after taking the settlement lock. No marker may survive rollback.
        await using (var tx = await db.Database.BeginTransactionAsync())
        {
            Require(await checkIns.LockForSettlementAsync(runId, at, default) == 1 &&
                await SettledAtAsync() == at.UtcDateTime && await spareRow.AllAsync(c => c.SettledAtUtc == null),
                "The settlement did not lock the precise credit used by the action");
            await tx.RollbackAsync();
        }
        Require(await SettledAtAsync() is null && await spareRow.AllAsync(c => c.SettledAtUtc == null),
            "A rolled-back settlement left a check-in marker");

        // Demonstrate fresh validity checking even if a caller sees a stale tracked record.
        await using (var tx = await db.Database.BeginTransactionAsync())
        {
            var cached = await usedRow.SingleAsync();
            await usedRow.ExecuteUpdateAsync(set => set.SetProperty(c => c.Status, "Withdrawn"));
            try
            {
                await checkIns.LockForSettlementAsync(runId, at, default);
                throw new Exception("Invalid income was accepted");
            }
            catch (InvalidOperationException error) when (error.Message == "A raid contains invalid check-in income.") { }
            Require(cached.Status == "Valid" && await SettledAtAsync() is null,
                "Settlement relied on a stale tracked record or marked invalid income");
            await tx.RollbackAsync();
        }
        db.ChangeTracker.Clear();

        // Let a second connection attempt withdrawal while the real database row lock is held.
        await using (var tx = await db.Database.BeginTransactionAsync())
        {
            Require(await checkIns.LockForSettlementAsync(runId, at, default) == 1, "Lock retry did not succeed");
            await using var contender = new HabitRaidDbContext(options);
            await contender.Database.OpenConnectionAsync();
            var pid = ((NpgsqlConnection)contender.Database.GetDbConnection()).ProcessID;
            var withdrawal = new CheckInService(contender, clock).WithdrawAsync(owner, used, default);
            await using var observer = new HabitRaidDbContext(options);
            var blocked = false;
            for (var attempt = 0; attempt < 50 && !withdrawal.IsCompleted; attempt++)
            {
                blocked = await observer.Database.SqlQuery<bool>($"""
                    SELECT cardinality(pg_blocking_pids({pid})) > 0 AS "Value"
                    """).SingleAsync();
                if (blocked) break;
                await Task.Delay(50);
            }
            Require(blocked, "The concurrent withdrawal did not wait for the settlement row lock");

            // #234 will call the same method within its full finalization transaction.
            await db.RaidSettlements.Where(s => s.RaidRunId == runId).ExecuteUpdateAsync(set => set
                .SetProperty(s => s.Phase, SettlementPhase.Completed).SetProperty(s => s.CompletedAtUtc, at));
            await tx.CommitAsync();
            Require((await withdrawal).Error?.ErrorCode == "check_in_already_settled",
                "Withdrawal did not observe the committed marker");
        }
        Require(await SettledAtAsync() == at.UtcDateTime && await spareRow.AllAsync(c => c.SettledAtUtc == null) &&
            await otherRows.AllAsync(c => c.SettledAtUtc == null) && await ledger.CountAsync() == 3 &&
            await balance.Select(a => a.Balance).SingleAsync() == 1,
            "Settlement touched unrelated check-ins or changed ledger or balance");

        await using (var tx = await db.Database.BeginTransactionAsync())
        {
            Require(await checkIns.LockForSettlementAsync(runId, at.AddHours(1), default) == 0,
                "Replaying settlement marked a record twice");
            await tx.CommitAsync();
        }
        Require(await SettledAtAsync() == at.UtcDateTime &&
            (await WithdrawAsync(used)).Error?.ErrorCode == "check_in_already_settled" &&
            (await WithdrawAsync(spare)).Value is { Status: "Withdrawn", ActionPointBalance: 0 } &&
            await ledger.CountAsync() == 4, "Existing timestamp was overwritten or unspent income was locked");
        Console.WriteLine("Settlement income: one consumed credit marked, rollback leaves null, concurrent withdrawal waits, replay preserves timestamp; unrelated credit withdrawn");

        Task<DateTime?> SettledAtAsync() => usedRow.Select(c => c.SettledAtUtc).SingleAsync();
        async Task<CheckInResult<WithdrawCheckInResponse>> WithdrawAsync(Guid id)
        {
            await using var connection = new HabitRaidDbContext(options);
            return await new CheckInService(connection, clock).WithdrawAsync(owner, id, default);
        }
    }
}
