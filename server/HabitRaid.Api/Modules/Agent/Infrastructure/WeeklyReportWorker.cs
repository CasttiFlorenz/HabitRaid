using HabitRaid.Api.Modules.Agent.Application;

namespace HabitRaid.Api.Modules.Agent.Infrastructure;

internal sealed class WeeklyReportWorker(IServiceScopeFactory scopes, ILogger<WeeklyReportWorker> logger) : BackgroundService
{
    protected override async Task ExecuteAsync(CancellationToken ct)
    {
        using var timer = new PeriodicTimer(TimeSpan.FromSeconds(2));
        do
        {
            try
            {
                while (!ct.IsCancellationRequested && await GenerateNextAsync(ct)) { }
            }
            catch (Exception error) when (!ct.IsCancellationRequested)
            {
                logger.LogError("Weekly report worker will retry after {FailureType}.", error.GetType().Name);
            }
        } while (await timer.WaitForNextTickAsync(ct));
    }

    private async Task<bool> GenerateNextAsync(CancellationToken ct)
    {
        await using var scope = scopes.CreateAsyncScope();
        var store = scope.ServiceProvider.GetRequiredService<WeeklyReportStore>();
        var report = await store.TakeNextAsync(ct);
        if (report == null) return false;

        WeeklyHabitAdvice[]? advice = null;
        try
        {
            var service = scope.ServiceProvider.GetRequiredService<WeeklyReportAdviceService>();
            var result = await service.GenerateAsync(WeeklyReportService.ReadStatistics(report), ct, report.AccountId);
            if (!result.CanRetry) advice = result.Advice;
        }
        catch (Exception error) when (!ct.IsCancellationRequested)
        {
            logger.LogWarning("Weekly report generation failed after {FailureType}.", error.GetType().Name);
        }
        await store.FinishAsync(report, advice, ct);
        return true;
    }
}
