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

    // Settlement rechecks validity and takes the row locks in its own transaction.
    internal Task<Guid[]> UsedCheckInIdsAsync(Guid runId, CancellationToken ct) =>
        IncomeForRun(runId).Select(x => x.CheckInId).Distinct().Order().ToArrayAsync(ct);
}
