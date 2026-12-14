using System.Data;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.CheckIns.Application;

internal sealed partial class CheckInService
{
    internal async Task<CheckInResult<HabitWeeklyProgress>> WeeklyProgressAsync(Guid accountId, Guid habitId,
        DateOnly? date, CancellationToken ct)
    {
        var now = UtcNow();
        var today = DateOnly.FromDateTime(now);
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
            : plans.Where(plan => plan.CreatedAtUtc < end.ToDateTime(TimeOnly.MinValue, DateTimeKind.Utc));
        var selected = await plans.OrderByDescending(plan => plan.Version)
            .Select(plan => new { plan.Version, plan.WeeklyTargetDays }).FirstOrDefaultAsync(ct);
        var days = await db.DailyCheckIns.AsNoTracking().Where(record => record.AccountId == accountId &&
                record.HabitId == habitId && record.Status == "Valid" &&
                record.CheckInDate >= start && record.CheckInDate < end && record.CheckInDate <= today)
            .Select(record => record.CheckInDate).Distinct().ToArrayAsync(ct);
        await transaction.CommitAsync(ct);
        return CheckInResult<HabitWeeklyProgress>.Ok(WeeklyProgressRules.Summarize(habitId, requested,
            today, selected?.Version, selected?.WeeklyTargetDays, days));
    }
}
