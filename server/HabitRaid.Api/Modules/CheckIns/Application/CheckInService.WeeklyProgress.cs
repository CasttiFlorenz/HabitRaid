using System.Data;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.CheckIns.Application;

internal sealed partial class CheckInService
{
    internal async Task<CheckInResult<HabitWeeklyProgress>> WeeklyProgressAsync(Guid accountId, Guid habitId,
        DateOnly? date, CancellationToken ct)
    {
        var now = UtcNow();
        var today = CheckInCalendar.DateAt(now);
        var requested = date ?? today;
        // Reject future weeks before calculating boundaries, including DateOnly.MaxValue.
        var (currentStart, currentEnd) = CheckInRules.WeekOf(today);
        if (requested >= currentEnd)
            return CheckInResult<HabitWeeklyProgress>.Reject(400, "future_week_not_supported");
        var (start, end) = CheckInRules.WeekOf(requested);
        await using var transaction = await db.Database.BeginTransactionAsync(IsolationLevel.RepeatableRead, ct);
        if (!await db.Habits.AsNoTracking().AnyAsync(h => h.Id == habitId && h.AccountId == accountId, ct))
            return CheckInResult<HabitWeeklyProgress>.Reject(404, "habit_not_found");

        // Historical targets are selected at the week boundary; later edits cannot replace them.
        var plans = db.CheckInPlans.AsNoTracking().Where(plan => plan.HabitId == habitId);
        plans = start == currentStart
            ? plans.Where(plan => plan.CreatedAtUtc <= now)
            : plans.Where(plan => plan.CreatedAtUtc < CheckInCalendar.StartUtc(end));
        var selected = await plans.OrderByDescending(plan => plan.Version)
            .Select(plan => new { plan.Version, plan.WeeklyTargetDays, plan.WeeklyTargetCount }).FirstOrDefaultAsync(ct);
        if (selected?.WeeklyTargetCount is int target)
        {
            var approvals = ApprovedBetween(accountId, start, end).Where(s => s.HabitId == habitId);
            var total = await approvals.CountAsync(ct);
            var achieved = today >= start && today < end &&
                await ApprovedBetween(accountId, today, today.AddDays(1)).AnyAsync(s => s.HabitId == habitId, ct);
            await transaction.CommitAsync(ct);
            return CheckInResult<HabitWeeklyProgress>.Ok(new(habitId, start, end, CheckInCalendar.Zone,
                selected.Version, null, 0, total >= target, today, achieved, target, total));
        }
        var days = await db.DailyCheckIns.AsNoTracking().Where(record => record.AccountId == accountId &&
                record.HabitId == habitId && record.Status == "Valid" &&
                record.CheckInDate >= start && record.CheckInDate < end && record.CheckInDate <= today)
            .Select(record => record.CheckInDate).Distinct().ToArrayAsync(ct);
        await transaction.CommitAsync(ct);
        return CheckInResult<HabitWeeklyProgress>.Ok(WeeklyProgressRules.Summarize(habitId, requested,
            today, selected?.Version, selected?.WeeklyTargetDays, days));
    }
}
