using System.Data;
using HabitRaid.Api.Modules.CheckIns.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.CheckIns.Application;

internal sealed partial class CheckInService
{
    internal async Task<TodayProgress[]> TodayAsync(Guid accountId, CancellationToken ct)
    {
        await using var transaction = await db.Database.BeginTransactionAsync(IsolationLevel.RepeatableRead, ct);
        var now = UtcNow();
        var date = CheckInCalendar.DateAt(now);
        var plans = await (from habit in db.Habits.AsNoTracking()
                           where habit.AccountId == accountId && habit.Status == "Active"
                           from plan in db.CheckInPlans.AsNoTracking()
                               .Where(p => p.HabitId == habit.Id && p.CreatedAtUtc <= now)
                               .OrderByDescending(p => p.Version).Take(1)
                           where plan.WeeklyTargetDays != null || plan.WeeklyTargetCount != null
                           select plan).ToArrayAsync(ct);
        var completed = await db.DailyCheckIns.AsNoTracking().Where(r => r.AccountId == accountId &&
            r.CheckInDate == date && r.Status == "Valid" && r.Method != "Review").ToDictionaryAsync(r => r.HabitId, ct);
        var reviews = await ApprovedBetween(accountId, CheckInRules.WeekOf(date).Start, date.AddDays(1))
            .GroupBy(s => s.HabitId).Select(g => new { Id = g.Key, Count = g.Count() })
            .ToDictionaryAsync(x => x.Id, x => x.Count, ct);
        var counts = await db.CountIncrements.AsNoTracking().Where(x => x.AccountId == accountId &&
                x.CheckInDate == date && x.Open).GroupBy(x => new { x.HabitId, x.PlanVersion })
            .Select(g => new { g.Key.HabitId, g.Key.PlanVersion, Actual = g.Max(x => x.ActualValue) })
            .ToDictionaryAsync(x => (x.HabitId, x.PlanVersion), x => x.Actual, ct);
        var timers = await db.CheckInTimers.AsNoTracking().Where(t => t.AccountId == accountId &&
                (t.Status == TimerStatus.Running || t.Status == TimerStatus.Paused))
            .ToDictionaryAsync(t => (t.HabitId, t.PlanVersion), ct);
        await transaction.CommitAsync(ct);
        return plans.Select(p =>
        {
            if (p.WeeklyTargetCount is int target)
            {
                var total = reviews.GetValueOrDefault(p.HabitId);
                return new TodayProgress(p.HabitId, p.Version, date, total, target, total >= target);
            }
            if (completed.TryGetValue(p.HabitId, out var record))
                return new TodayProgress(p.HabitId, record.PlanVersion, date, record.ActualValue, record.TargetValue, true);
            var key = (p.HabitId, p.Version);
            var actual = counts.GetValueOrDefault(key);
            if (timers.TryGetValue(key, out var timer) && IsUsable(timer, now))
                actual = (int)(CheckInRules.TimerTicks(timer, now) / TimeSpan.TicksPerSecond);
            return new TodayProgress(p.HabitId, p.Version, date, actual, p.TargetCount ?? p.TargetDurationSeconds!.Value, false);
        }).ToArray();
    }
}
