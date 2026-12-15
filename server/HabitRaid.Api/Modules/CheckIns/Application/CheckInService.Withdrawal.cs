using HabitRaid.Api.Modules.CheckIns.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.CheckIns.Application;

internal sealed record WithdrawCheckInResponse(Guid CheckInId, string Status, int PointsReversed,
    long ActionPointBalance);

internal sealed partial class CheckInService
{
    internal async Task<CheckInResult<WithdrawCheckInResponse>> WithdrawAsync(Guid accountId,
        Guid checkInId, CancellationToken ct)
    {
        var records = db.DailyCheckIns.Where(value => value.Id == checkInId && value.AccountId == accountId);
        var habitId = await records.Select(value => (Guid?)value.HabitId).SingleOrDefaultAsync(ct);
        if (habitId is null)
            return CheckInResult<WithdrawCheckInResponse>.Reject(404, "check_in_not_found");

        await using var transaction = await db.Database.BeginTransactionAsync(ct);
        // Use the same lock order as submission and account deletion.
        if (await LockHabitAsync(accountId, habitId.Value, ct) is null)
            return CheckInResult<WithdrawCheckInResponse>.Reject(404, "check_in_not_found");
        var record = await db.DailyCheckIns.FromSqlInterpolated($"""
            SELECT * FROM "DailyCheckIns" WHERE "Id" = {checkInId} AND "AccountId" = {accountId} FOR UPDATE
            """).SingleOrDefaultAsync(ct);
        if (record is null)
            return CheckInResult<WithdrawCheckInResponse>.Reject(404, "check_in_not_found");

        var balances = db.ActionPointAccounts.Where(value => value.AccountId == accountId);
        var postings = db.ActionPointLedgerEntries.Where(value => value.CheckInId == checkInId);
        if (record.Status == "Withdrawn")
        {
            var debit = await postings.SingleOrDefaultAsync(value => value.Direction == "Debit", ct);
            if (debit is null)
                return CheckInResult<WithdrawCheckInResponse>.Reject(409, "check_in_debit_missing");
            var currentBalance = await balances.Select(value => value.Balance).SingleAsync(ct);
            return CheckInResult<WithdrawCheckInResponse>.Ok(
                new(checkInId, record.Status, debit.Amount, currentBalance));
        }
        if (record.Status != "Valid")
            return CheckInResult<WithdrawCheckInResponse>.Reject(409, "check_in_unavailable");
        if (record.SettledAtUtc is not null)
            return CheckInResult<WithdrawCheckInResponse>.Reject(409, "check_in_already_settled");

        var credit = await postings.SingleOrDefaultAsync(value => value.Direction == "Credit", ct);
        if (credit is null)
            return CheckInResult<WithdrawCheckInResponse>.Reject(409, "check_in_credit_missing");

        var affected = await balances.Where(value => value.Balance >= credit.Amount)
            .ExecuteUpdateAsync(update => update.SetProperty(value => value.Balance,
                value => value.Balance - credit.Amount), ct);
        if (affected == 0)
            return CheckInResult<WithdrawCheckInResponse>.Reject(409, "insufficient_action_point_balance");

        // The balance update holds the same account lock as allocation. If a raid already
        // owns any part of this credit, roll the provisional balance change back with the transaction.
        if (await db.RaidIncomeAllocations.AnyAsync(a => a.CreditId == credit.Id, ct))
            return CheckInResult<WithdrawCheckInResponse>.Reject(409, "check_in_already_spent");

        record.Status = "Withdrawn";
        db.ActionPointLedgerEntries.Add(new ActionPointLedgerEntry
        {
            Id = Guid.NewGuid(), AccountId = accountId, CheckInId = checkInId, Direction = "Debit",
            Amount = credit.Amount, RuleVersion = credit.RuleVersion, Reason = "CheckInWithdrawn", PostedAtUtc = UtcNow()
        });
        var balance = await balances.Select(value => value.Balance).SingleAsync(ct);
        await db.SaveChangesAsync(ct);
        await transaction.CommitAsync(ct);
        return CheckInResult<WithdrawCheckInResponse>.Ok(new(checkInId, record.Status, credit.Amount, balance));
    }
}
