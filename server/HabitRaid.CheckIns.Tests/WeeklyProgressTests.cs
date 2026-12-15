using HabitRaid.Api.Modules.CheckIns.Application;

internal static class WeeklyProgressTests
{
    internal static void Run()
    {
        var habit = Guid.NewGuid();
        var monday = new DateOnly(2026, 12, 7);
        var today = monday.AddDays(2);
        HabitWeeklyProgress Read(DateOnly anchor, int? target, params DateOnly[] dates) =>
            WeeklyProgressRules.Summarize(habit, anchor, today, 2, target, dates);
        var two = Read(today, 3, monday, today, today, monday.AddDays(-1), monday.AddDays(7));
        Check(two.AchievedDays == 2 && !two.TargetMet && two.TodayAchieved, "2/3 and same-day deduplication");
        Check(two.Start == monday && two.EndExclusive == monday.AddDays(7) && two.TimeZone == "Asia/Shanghai", "Beijing Monday boundaries");
        Check(Read(today, 2, monday, today).TargetMet, "Target reached");
        var empty = Read(today, 3);
        Check(empty.AchievedDays == 0 && !empty.TargetMet && !empty.TodayAchieved, "Empty progress");
        Check(!Read(today, null, monday).TargetMet, "Unconfigured target stays unset");
        var old = Read(monday.AddDays(-1), 3, monday.AddDays(-1), monday, today);
        Check(old.AchievedDays == 1 && !old.TodayAchieved, "Historical week excludes today and next week");
        Check(Read(today, 3, today.AddDays(1)).AchievedDays == 0, "Future records do not contribute");
        var year = WeeklyProgressRules.Summarize(habit, new DateOnly(2027, 1, 1), new DateOnly(2027, 1, 3),
            2, 1, [new(2026, 12, 31)]);
        Check(year.Start == new DateOnly(2026, 12, 28) && year.EndExclusive == new DateOnly(2027, 1, 4) &&
              year.AchievedDays == 1 && year.TargetMet, "Cross-year week");
        var newWeek = WeeklyProgressRules.Summarize(habit, monday.AddDays(7), monday.AddDays(7),
            2, 3, [monday, today]);
        Check(newWeek.AchievedDays == 0 && !newWeek.TodayAchieved, "New week resets progress");
        Console.WriteLine("Weekly progress: deduplication, empty, Beijing, cross-week and cross-year tests passed.");
    }

    private static void Check(bool value, string message)
    {
        if (!value) throw new InvalidOperationException(message);
    }
}
