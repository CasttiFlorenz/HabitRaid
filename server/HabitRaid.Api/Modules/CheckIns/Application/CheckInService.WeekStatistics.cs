using System.Data;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.CheckIns.Application;

internal sealed record HabitStatistics(Guid HabitId, string Name, int Target, string Unit, int Completed);
internal sealed record WeekStatistics(DateOnly Start, DateOnly EndExclusive, HabitStatistics[] Habits);

internal sealed partial class CheckInService
{
    internal async Task<WeekStatistics> WeekStatisticsAsync(Guid accountId, DateOnly? date, CancellationToken ct)
    {
        var now = UtcNow();
        var today = CheckInCalendar.DateAt(now);
        var (current, next) = CheckInRules.WeekOf(today);
        if (date >= next) throw new ArgumentOutOfRangeException(nameof(date));
        var (start, end) = CheckInRules.WeekOf(date ?? current.AddDays(-1));
        var from = CheckInCalendar.StartUtc(start);
        // Use an exclusive cutoff at PostgreSQL precision. Never preview a scheduled plan.
        var until = start == current ? now.AddTicks(TimeSpan.TicksPerMicrosecond) : CheckInCalendar.StartUtc(end);
        await using var tx = await db.Database.BeginTransactionAsync(IsolationLevel.RepeatableRead, ct);

        // A later edit or archive must not replace the last plan effective during this week.
        var plans = await (
            from habit in db.Habits.AsNoTracking()
            where habit.AccountId == accountId && habit.CreatedAtUtc < until
            from plan in db.CheckInPlans.Where(p => p.HabitId == habit.Id && p.CreatedAtUtc < until)
                .OrderByDescending(p => p.Version).Take(1)
            orderby habit.Id
            select new { habit.Id, habit.Status, Target = new WeekHabitTarget(habit.Id, habit.Name,
                plan.Version, plan.Method, plan.WeeklyTargetDays, plan.WeeklyTargetCount) }).ToArrayAsync(ct);

        var availability = await db.HabitTargetRevisions.AsNoTracking()
            .Where(r => r.AccountId == accountId && r.EffectiveAtUtc < until)
            .GroupBy(r => r.HabitId)
            .Select(g => g.OrderByDescending(r => r.EffectiveAtUtc).ThenByDescending(r => r.Id).First())
            .ToDictionaryAsync(r => r.HabitId, ct);
        var valid = await db.DailyCheckIns.AsNoTracking().Where(c => c.AccountId == accountId &&
                c.Status == "Valid" && c.CheckInDate >= start && c.CheckInDate < end)
            .Select(c => new { c.HabitId, c.CheckInDate }).ToArrayAsync(ct);
        var counts = await ApprovedBetween(accountId, start, end).GroupBy(s => s.HabitId)
            .Select(g => new { Id = g.Key, Total = g.Count() }).ToDictionaryAsync(x => x.Id, x => x.Total, ct);
        await tx.CommitAsync(ct);

        var dates = valid.ToLookup(c => c.HabitId, c => c.CheckInDate);
        List<HabitStatistics> habits = [];
        foreach (var plan in plans)
        {
            var revision = availability.GetValueOrDefault(plan.Id);
            var inactive = revision == null ? plan.Status != "Active"
                : revision.PlanVersion == null && revision.EffectiveAtUtc <= from;
            if (inactive && !dates.Contains(plan.Id) && !counts.ContainsKey(plan.Id)) continue;
            if (WeeklyProgressRules.ReportHabit(plan.Target, start, today, dates[plan.Id], counts.GetValueOrDefault(plan.Id)) is { } entry)
                habits.Add(entry);
        }
        return new(start, end, habits.ToArray());
    }
}
