using System.Text.Json.Serialization;
using HabitRaid.Api.Modules.Habits.Domain;

namespace HabitRaid.Api.Modules.CheckIns.Application;

internal sealed record HabitWeeklyProgress(Guid HabitId, DateOnly Start, DateOnly EndExclusive,
    string TimeZone, int? PlanVersion, int? TargetDays, int AchievedDays, bool TargetMet,
    DateOnly Today, bool TodayAchieved,
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] int? TargetCount = null,
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] int? AchievedCount = null)
{
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)]
    public string? Unit => TargetCount.HasValue ? "次" : null;
}

internal sealed record WeekHabitTarget(Guid HabitId, string Name, int Version, string Method,
    int? TargetDays, int? TargetCount);

internal static class WeeklyProgressRules
{
    internal static HabitStatistics? ReportHabit(WeekHabitTarget plan, DateOnly start, DateOnly today,
        IEnumerable<DateOnly> validDates, int approved = 0)
    {
        // F13-09 supplies approved submissions by approval date independently of the daily check-in records.
        if (plan.Method == CheckInPlan.ReviewMethod && plan.TargetCount is int times)
            return new(plan.HabitId, plan.Name, times, CheckInPlan.CountUnit, approved);
        if (plan.TargetDays is not int days) return null;
        var progress = Summarize(plan.HabitId, start, today, plan.Version, days, validDates);
        return new(plan.HabitId, plan.Name, days, "天", progress.AchievedDays);
    }

    internal static HabitWeeklyProgress Summarize(Guid habitId, DateOnly date, DateOnly today,
        int? planVersion, int? targetDays, IEnumerable<DateOnly> validDates)
    {
        var (start, end) = CheckInRules.WeekOf(date);
        var days = validDates.Where(day => day >= start && day < end && day <= today).Distinct().ToArray();
        return new(habitId, start, end, CheckInCalendar.Zone, planVersion, targetDays, days.Length,
            targetDays.HasValue && days.Length >= targetDays.Value, today, days.Contains(today));
    }
}
