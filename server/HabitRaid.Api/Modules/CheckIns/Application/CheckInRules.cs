using HabitRaid.Api.Modules.CheckIns.Domain;

namespace HabitRaid.Api.Modules.CheckIns.Application;

internal static class CheckInRules
{
    internal const int MaximumCount = 100_000;
    internal const int RuleVersion = 1;
    internal static readonly TimeSpan MaximumElapsed = TimeSpan.FromDays(1);
    internal static readonly TimeSpan TimerLifetime = TimeSpan.FromHours(25);

    internal static int PointsFor(string method) => method switch
    {
        "Count" or "Timer" => 1,
        _ => throw new ArgumentOutOfRangeException(nameof(method))
    };

    internal static decimal CompletionRatio(int actual, int target) => (decimal)actual / target;

    internal static bool IsCountInputValid(int? count, string? unit) =>
        count is >= 1 and <= MaximumCount && unit is null or { Length: >= 1 and <= 40 };

    internal static (DateOnly Start, DateOnly EndExclusive) WeekOf(DateOnly date)
    {
        var start = date.AddDays(-(((int)date.DayOfWeek + 6) % 7));
        return (start, start.AddDays(7));
    }

    internal static long TimerTicks(CheckInTimer timer, DateTime now)
    {
        var running = timer.RunningSinceUtc is { } since ? Math.Max(0, (now - since).Ticks) : 0;
        return Math.Min(MaximumElapsed.Ticks, timer.AccumulatedTicks + running);
    }

    internal static bool TryTransition(CheckInTimer timer, string action, DateTime now)
    {
        if (action == "pause" && timer.Status == TimerStatus.Running)
        {
            timer.AccumulatedTicks = TimerTicks(timer, now);
            timer.RunningSinceUtc = null;
            timer.Status = TimerStatus.Paused;
        }
        else if (action == "resume" && timer.Status == TimerStatus.Paused)
        {
            timer.RunningSinceUtc = now < timer.StartedAtUtc ? timer.StartedAtUtc : now;
            timer.Status = TimerStatus.Running;
        }
        else
        {
            return false;
        }
        timer.StateVersion++;
        return true;
    }
}
