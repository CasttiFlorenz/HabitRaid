using HabitRaid.Api.Modules.CheckIns.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.CheckIns.Application;

internal sealed record WithdrawCheckInResponse(Guid CheckInId, string Status, int PointsReversed,
    long ActionPointBalance);

internal static class CheckInWithdrawalRules
{
    internal static string? StatusError(DailyCheckIn record) => record.Status switch
    {
        "Valid" when record.SettledAtUtc is not null => "check_in_already_settled",
        "Valid" => null,
        _ => "check_in_unavailable"
    };

    internal static string? FundingError(bool spent, long balance, int creditAmount)
    {
        if (spent) return "check_in_already_spent";
        return balance < creditAmount ? "insufficient_action_point_balance" : null;
    }
}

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
            """).AsNoTracking().SingleOrDefaultAsync(ct);
        if (record is null)
            return CheckInResult<WithdrawCheckInResponse>.Reject(404, "check_in_not_found");

        if (record.Method == HabitRaid.Api.Modules.Habits.Domain.CheckInPlan.ReviewMethod)
            return CheckInResult<WithdrawCheckInResponse>.Reject(409, "review_withdrawal_forbidden");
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
        if (CheckInWithdrawalRules.StatusError(record) is { } statusError)
            return CheckInResult<WithdrawCheckInResponse>.Reject(409, statusError);

        var credit = await postings.SingleOrDefaultAsync(value => value.Direction == "Credit", ct);
        if (credit is null)
            return CheckInResult<WithdrawCheckInResponse>.Reject(409, "check_in_credit_missing");

        // Raid debits and FIFO allocation take this same row lock before spending a credit.
        var current = await LockActionPointBalanceAsync(accountId, ct) ?? 0;
        var spent = await db.RaidIncomeAllocations.AnyAsync(a => a.CreditId == credit.Id, ct);
        if (CheckInWithdrawalRules.FundingError(spent, current, credit.Amount) is { } fundingError)
            return CheckInResult<WithdrawCheckInResponse>.Reject(409, fundingError);

        var balance = current - credit.Amount;
        await balances.ExecuteUpdateAsync(update => update.SetProperty(value => value.Balance, balance), ct);
        await records.ExecuteUpdateAsync(update => update.SetProperty(value => value.Status, "Withdrawn"), ct);
        db.ActionPointLedgerEntries.Add(new ActionPointLedgerEntry
        {
            Id = Guid.NewGuid(), AccountId = accountId, CheckInId = checkInId, Direction = "Debit",
            Amount = credit.Amount, RuleVersion = credit.RuleVersion, Reason = "CheckInWithdrawn", PostedAtUtc = UtcNow()
        });
        await db.SaveChangesAsync(ct);
        await transaction.CommitAsync(ct);
        return CheckInResult<WithdrawCheckInResponse>.Ok(new(checkInId, "Withdrawn", credit.Amount, balance));
    }
}
