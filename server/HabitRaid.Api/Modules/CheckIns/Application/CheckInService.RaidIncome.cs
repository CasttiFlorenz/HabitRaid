using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.CheckIns.Application;

internal sealed record RaidIncomeShare
{
    public Guid AccountId { get; init; }
    public Guid RaidRunId { get; init; }
    public Guid RaidActionId { get; init; }
    public Guid DebitId { get; init; }
    public Guid CreditId { get; init; }
    public Guid CheckInId { get; init; }
    public int Amount { get; init; }
}

internal sealed partial class CheckInService
{
    private IQueryable<RaidIncomeShare> IncomeForRun(Guid runId) =>
        from debit in db.ActionPointLedgerEntries.AsNoTracking()
        join part in db.RaidIncomeAllocations on debit.Id equals part.DebitId
        join credit in db.ActionPointLedgerEntries on part.CreditId equals credit.Id
        where debit.RaidRunId == runId
        select new RaidIncomeShare
        {
            AccountId = debit.AccountId, RaidRunId = runId, RaidActionId = debit.RaidActionId!.Value,
            DebitId = debit.Id, CreditId = credit.Id, CheckInId = credit.CheckInId!.Value, Amount = part.Amount
        };

    internal Task<RaidIncomeShare[]> ActionIncomeAsync(Guid accountId, Guid runId, Guid actionId,
        CancellationToken ct) =>
        IncomeForRun(runId).Where(x => x.AccountId == accountId && x.RaidActionId == actionId)
            .OrderBy(x => x.CreditId).ToArrayAsync(ct);

    internal Task<Guid[]> UsedCheckInIdsAsync(Guid runId, CancellationToken ct) =>
        IncomeForRun(runId).Select(x => x.CheckInId).Distinct().Order().ToArrayAsync(ct);

    // Call inside the settlement transaction after claiming the frozen settlement.
    internal async Task<int> LockForSettlementAsync(Guid runId, DateTimeOffset settledAt, CancellationToken ct)
    {
        if (db.Database.CurrentTransaction is null)
            throw new InvalidOperationException("Check-in settlement requires a transaction.");
        settledAt = settledAt.ToUniversalTime();
        if (!await db.RaidSettlements.AnyAsync(s => s.RaidRunId == runId && s.EndedAtUtc <= settledAt, ct))
            throw new InvalidOperationException("Expected a frozen raid settlement.");

        var ids = await UsedCheckInIdsAsync(runId, ct);
        if (ids.Length == 0) return 0;

        // Match withdrawal's row lock and take shared-income rows in a stable order.
        var locked = await db.DailyCheckIns.FromSqlInterpolated($"""
            SELECT * FROM "DailyCheckIns" WHERE "Id" = ANY({ids}) ORDER BY "Id" FOR UPDATE
            """).AsNoTracking().ToArrayAsync(ct);
        if (locked.Length != ids.Length || locked.Any(c => c.Status != "Valid"))
            throw new InvalidOperationException("A raid contains invalid check-in income.");

        // A credit may fund more than one raid. Preserve its first committed settlement time.
        return await db.DailyCheckIns.Where(c => ids.Contains(c.Id) && c.SettledAtUtc == null)
            .ExecuteUpdateAsync(set => set.SetProperty(c => c.SettledAtUtc, settledAt.UtcDateTime), ct);
    }
}
