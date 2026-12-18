using HabitRaid.Api.Modules.CheckIns.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.CheckIns.Application;

internal enum RaidDebitStatus { Posted, Replay, InsufficientBalance, Conflict }

internal sealed record RaidDebit(RaidDebitStatus Status, int Charged, long Balance, Guid? LedgerEntryId)
{
    internal static RaidDebit Decide(long balance, Guid accountId, Guid runId, int cost, ActionPointLedgerEntry? prior)
    {
        ArgumentOutOfRangeException.ThrowIfNegativeOrZero(cost);
        if (prior is not null)
            return prior.AccountId == accountId && prior.RaidRunId == runId && prior.Amount == cost
                ? new(RaidDebitStatus.Replay, 0, balance, prior.Id)
                : new(RaidDebitStatus.Conflict, 0, balance, null);
        return balance < cost
            ? new(RaidDebitStatus.InsufficientBalance, 0, balance, null)
            : new(RaidDebitStatus.Posted, cost, balance - cost, Guid.NewGuid());
    }
}

internal sealed partial class CheckInService
{
    // The action store validates the participant and supplies the server-calculated cost.
    internal async Task<RaidDebit> DebitRaidAsync(Guid accountId, Guid runId, Guid actionId, int cost,
        CancellationToken ct)
    {
        if (db.Database.CurrentTransaction is null)
            throw new InvalidOperationException("Raid debits require an action transaction.");
        if (actionId == Guid.Empty) throw new ArgumentException("Missing action ID.", nameof(actionId));

        // Match the lock used by withdrawal and the FIFO trigger. Check replay after acquiring it.
        var balance = await LockActionPointBalanceAsync(accountId, ct) ?? 0;
        var prior = await db.ActionPointLedgerEntries.AsNoTracking()
            .SingleOrDefaultAsync(e => e.RaidActionId == actionId, ct);
        var result = RaidDebit.Decide(balance, accountId, runId, cost, prior);
        if (result.Status != RaidDebitStatus.Posted) return result;

        await db.Database.ExecuteSqlInterpolatedAsync($"""
            INSERT INTO "ActionPointLedgerEntries"
                ("Id", "AccountId", "RaidRunId", "RaidActionId", "Direction", "Reason", "Amount", "RuleVersion", "PostedAtUtc", "RaidBalanceAfter")
            VALUES ({result.LedgerEntryId}, {accountId}, {runId}, {actionId}, 'Debit', 'RaidAction',
                    {cost}, {CheckInRules.RuleVersion}, {UtcNow()}, {result.Balance})
            """, ct);
        await db.ActionPointAccounts.Where(a => a.AccountId == accountId)
            .ExecuteUpdateAsync(s => s.SetProperty(a => a.Balance, result.Balance), ct);
        return result;
    }

    private Task<long?> LockActionPointBalanceAsync(Guid accountId, CancellationToken ct) =>
        db.Database.SqlQuery<long?>($"""
            SELECT "Balance" AS "Value" FROM "ActionPointAccounts"
            WHERE "AccountId" = {accountId} FOR NO KEY UPDATE
            """).SingleOrDefaultAsync(ct);
}
