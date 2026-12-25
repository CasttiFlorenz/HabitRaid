using System.Globalization;
using System.Text.Json;
using HabitRaid.Api.Modules.Agent.Domain;
using HabitRaid.Api.Modules.Agent.Infrastructure;
using HabitRaid.Api.Modules.CheckIns.Application;

namespace HabitRaid.Api.Modules.Agent.Application;

internal sealed class WeeklyReportService(WeeklyReportStore store, CheckInService checkIns, TimeProvider clock)
{
    internal bool TryWeek(string value, out DateOnly start) =>
        DateOnly.TryParseExact(value, "yyyy-MM-dd", CultureInfo.InvariantCulture, DateTimeStyles.None, out start)
        && start > DateOnly.MinValue && start.DayOfWeek == DayOfWeek.Monday
        && start < CheckInRules.WeekOf(CheckInCalendar.DateAt(clock.GetUtcNow().UtcDateTime)).Start;

    internal async Task<WeeklyReportAdvice?> ReadAsync(Guid account, DateOnly start, CancellationToken ct) =>
        await store.ReadAsync(account, start, ct) is { } report ? Project(report) : null;

    internal async Task<WeeklyReportAdvice> RequestAsync(Guid account, DateOnly start, CancellationToken ct)
    {
        var existing = await store.ReadAsync(account, start, ct);
        if (existing != null && existing.Status != "Failed") return Project(existing);

        var statistics = existing == null ? await checkIns.WeekStatisticsAsync(account, start, ct) : ReadStatistics(existing);
        if (await store.EnqueueAsync(account, statistics, existing?.AttemptId, ct))
            return new(statistics, [], statistics.Habits.Length == 0 ? "Empty" : "Generating", false);
        var report = await store.ReadAsync(account, start, ct)
            ?? throw new InvalidOperationException("Enqueued weekly report is missing.");
        return Project(report);
    }

    internal static WeekStatistics ReadStatistics(WeeklyReport report) =>
        JsonSerializer.Deserialize<WeekStatistics>(report.StatisticsJson)
        ?? throw new InvalidOperationException("Weekly report statistics are missing.");

    private static WeeklyReportAdvice Project(WeeklyReport report)
    {
        var statistics = ReadStatistics(report);
        var advice = report.Advice == null ? [] : JsonSerializer.Deserialize<WeeklyHabitAdvice[]>(report.Advice) ?? [];
        var status = statistics.Habits.Length == 0 ? "Empty" : report.Status;
        return new(statistics, advice, status, status == "Failed");
    }
}
