using System.Data;
using System.Text.Json.Serialization;
using HabitRaid.Api.Modules.CheckIns.Domain;
using HabitRaid.Api.Modules.Habits.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.CheckIns.Application;

internal sealed record CheckInPlanSnapshot(Guid Id, Guid HabitId, int Version, string Method,
    int? WeeklyTargetDays, int? TargetCount, int? TargetDurationSeconds, string? Unit, DateTime EffectiveAtUtc,
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] int? WeeklyTargetCount = null);
internal sealed record CheckInDetailResponse(CheckInResponse CheckIn, CheckInPlanSnapshot Plan, string HabitName);
internal sealed record PageResponse<T>(T[] Items, int Page, int PageSize, long TotalCount, bool HasMore);
internal sealed record ActionPointBalanceResponse(long Balance);
internal sealed record ActionPointLedgerResponse(Guid Id, Guid? CheckInId, string Direction, int Amount,
    int RuleVersion, string Reason, DateTime PostedAtUtc,
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] Guid? RaidRunId,
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] Guid? RaidActionId)
{
    public Guid? SourceId => CheckInId ?? RaidActionId;
}

internal sealed partial class CheckInService
{
    private sealed class CheckInReadRow
    {
        public required DailyCheckIn Record { get; init; }
        public required CheckInPlan Plan { get; init; }
        public required string HabitName { get; init; }
    }

    private IQueryable<CheckInReadRow> RecordsFor(Guid accountId) =>
        from record in db.DailyCheckIns.AsNoTracking()
        join plan in db.CheckInPlans.AsNoTracking()
            on new { record.HabitId, Version = record.PlanVersion } equals new { plan.HabitId, plan.Version }
        join habit in db.Habits on record.HabitId equals habit.Id
        where record.AccountId == accountId
        select new CheckInReadRow { Record = record, Plan = plan, HabitName = record.HabitName ?? habit.Name };

    internal async Task<CheckInResult<CheckInDetailResponse>> DetailAsync(Guid accountId, Guid checkInId,
        CancellationToken ct)
    {
        var row = await RecordsFor(accountId).SingleOrDefaultAsync(value => value.Record.Id == checkInId, ct);
        return row is null
            ? CheckInResult<CheckInDetailResponse>.Reject(404, "check_in_not_found")
            : CheckInResult<CheckInDetailResponse>.Ok(Detail(row));
    }

    internal async Task<CheckInResult<PageResponse<CheckInDetailResponse>>> HistoryAsync(Guid accountId,
        Guid? habitId, int page, int pageSize, CancellationToken ct)
    {
        if (!ValidPage(page, pageSize))
            return CheckInResult<PageResponse<CheckInDetailResponse>>.Reject(400, "invalid_pagination");
        // Count and rows see one database snapshot, including concurrent submissions.
        await using var transaction = await db.Database.BeginTransactionAsync(IsolationLevel.RepeatableRead, ct);
        if (habitId.HasValue && !await db.Habits.AnyAsync(
                habit => habit.Id == habitId && habit.AccountId == accountId, ct))
            return CheckInResult<PageResponse<CheckInDetailResponse>>.Reject(404, "habit_not_found");
        var query = RecordsFor(accountId);
        if (habitId.HasValue)
            query = query.Where(value => value.Record.HabitId == habitId);
        var total = await query.LongCountAsync(ct);
        var offset = (page - 1) * pageSize;
        var rows = await query.OrderByDescending(value => value.Record.SubmittedAtUtc)
            .ThenByDescending(value => value.Record.Id).Skip(offset).Take(pageSize).ToArrayAsync(ct);
        await transaction.CommitAsync(ct);
        return CheckInResult<PageResponse<CheckInDetailResponse>>.Ok(
            new(rows.Select(Detail).ToArray(), page, pageSize, total, (long)offset + rows.Length < total));
    }

    internal async Task<ActionPointBalanceResponse> BalanceAsync(Guid accountId, CancellationToken ct) =>
        new(await db.ActionPointAccounts.AsNoTracking().Where(value => value.AccountId == accountId)
            .Select(value => value.Balance).SingleOrDefaultAsync(ct));

    internal async Task<CheckInResult<PageResponse<ActionPointLedgerResponse>>> LedgerAsync(Guid accountId,
        int page, int pageSize, CancellationToken ct)
    {
        if (!ValidPage(page, pageSize))
            return CheckInResult<PageResponse<ActionPointLedgerResponse>>.Reject(400, "invalid_pagination");
        await using var transaction = await db.Database.BeginTransactionAsync(IsolationLevel.RepeatableRead, ct);
        var query = db.ActionPointLedgerEntries.AsNoTracking().Where(value => value.AccountId == accountId);
        var total = await query.LongCountAsync(ct);
        var offset = (page - 1) * pageSize;
        var rows = await query.OrderByDescending(value => value.PostedAtUtc).ThenByDescending(value => value.Id)
            .Skip(offset).Take(pageSize).Select(value => new ActionPointLedgerResponse(value.Id,
                value.CheckInId, value.Direction, value.Amount, value.RuleVersion, value.Reason, value.PostedAtUtc,
                value.RaidRunId, value.RaidActionId))
            .ToArrayAsync(ct);
        await transaction.CommitAsync(ct);
        return CheckInResult<PageResponse<ActionPointLedgerResponse>>.Ok(
            new(rows, page, pageSize, total, (long)offset + rows.Length < total));
    }

    private static bool ValidPage(int page, int pageSize) =>
        page >= 1 && pageSize is >= 1 and <= 100 && (long)(page - 1) * pageSize <= int.MaxValue;

    private static CheckInDetailResponse Detail(CheckInReadRow row) =>
        new(ToResponse(row.Record, row.Record.Status), new(row.Plan.Id, row.Plan.HabitId, row.Plan.Version,
            row.Plan.Method, row.Plan.WeeklyTargetDays, row.Plan.TargetCount, row.Plan.TargetDurationSeconds,
            row.Plan.TargetUnit, row.Plan.CreatedAtUtc, row.Plan.WeeklyTargetCount), row.HabitName);
}
