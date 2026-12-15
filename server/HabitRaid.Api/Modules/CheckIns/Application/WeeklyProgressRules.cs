namespace HabitRaid.Api.Modules.CheckIns.Application;

internal sealed record HabitWeeklyProgress(Guid HabitId, DateOnly Start, DateOnly EndExclusive,
    string TimeZone, int? PlanVersion, int? TargetDays, int AchievedDays, bool TargetMet,
    DateOnly Today, bool TodayAchieved);

internal static class WeeklyProgressRules
{
    internal static HabitWeeklyProgress Summarize(Guid habitId, DateOnly date, DateOnly today,
        int? planVersion, int? targetDays, IEnumerable<DateOnly> validDates)
    {
        var (start, end) = CheckInRules.WeekOf(date);
        var days = validDates.Where(day => day >= start && day < end && day <= today).Distinct().ToArray();
        return new(habitId, start, end, CheckInCalendar.Zone, planVersion, targetDays, days.Length,
            targetDays.HasValue && days.Length >= targetDays.Value, today, days.Contains(today));
    }
}
