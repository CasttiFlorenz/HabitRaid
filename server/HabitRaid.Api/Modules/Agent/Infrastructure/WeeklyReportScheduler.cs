using HabitRaid.Api.Modules.CheckIns.Application;

namespace HabitRaid.Api.Modules.Agent.Infrastructure;

// Scheduling must not wait for an in-flight model call in the separate generation worker.
internal sealed class WeeklyReportScheduler(IServiceScopeFactory scopes, TimeProvider clock,
    ILogger<WeeklyReportScheduler> logger) : BackgroundService
{
    internal static DateOnly LastClosedWeek(DateTimeOffset now) =>
        CheckInRules.WeekOf(CheckInCalendar.DateAt(now.UtcDateTime)).Start.AddDays(-7);

    protected override async Task ExecuteAsync(CancellationToken ct)
    {
        DateOnly? lastScan = null;
        using var timer = new PeriodicTimer(TimeSpan.FromSeconds(2));
        do
        {
            try
            {
                var week = LastClosedWeek(clock.GetUtcNow());
                if (lastScan == week) continue;
                if (await ScheduleAsync(week, ct)) lastScan = week;
                else await Task.Delay(TimeSpan.FromSeconds(30), ct);
            }
            catch (Exception error) when (!ct.IsCancellationRequested)
            {
                // Retry a failed database scan. Already queued accounts are excluded on the next pass.
                logger.LogWarning("Weekly report scheduling interrupted by {FailureType}.", error.GetType().Name);
                await Task.Delay(TimeSpan.FromSeconds(30), ct);
            }
        } while (await timer.WaitForNextTickAsync(ct));
    }

    private async Task<bool> ScheduleAsync(DateOnly week, CancellationToken ct)
    {
        await using var scope = scopes.CreateAsyncScope();
        var store = scope.ServiceProvider.GetRequiredService<WeeklyReportStore>();
        var checkIns = scope.ServiceProvider.GetRequiredService<CheckInService>();
        var candidates = await store.CandidatesAsync(week, ct);
        var complete = true;
        foreach (var account in candidates)
        {
            ct.ThrowIfCancellationRequested();
            if (LastClosedWeek(clock.GetUtcNow()) != week) break;
            try
            {
                var stats = await checkIns.WeekStatisticsAsync(account, week, ct);
                // A null attempt never replaces a failed report; only an explicit retry can do so.
                if (stats.Habits.Length > 0) await store.EnqueueAsync(account, stats, null, ct);
            }
            catch (Exception error) when (!ct.IsCancellationRequested)
            {
                complete = false;
                logger.LogWarning("Weekly report scheduling will retry after {FailureType}.", error.GetType().Name);
            }
        }
        return complete;
    }
}
