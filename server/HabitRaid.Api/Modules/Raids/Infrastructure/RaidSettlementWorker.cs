using HabitRaid.Api.Modules.Raids.Application;

namespace HabitRaid.Api.Modules.Raids.Infrastructure;

internal sealed class RaidSettlementWorker(IServiceScopeFactory scopes, TimeProvider clock,
    RaidIntervals intervals, ILogger<RaidSettlementWorker> logger) : BackgroundService
{
    protected override async Task ExecuteAsync(CancellationToken stoppingToken)
    {
        using var timer = new PeriodicTimer(intervals.Scan, clock);
        do
        {
            try
            {
                await using var scan = scopes.CreateAsyncScope();
                var store = scan.ServiceProvider.GetRequiredService<RaidSettlementStore>();
                foreach (var runId in await store.UnfinishedAsync(stoppingToken))
                {
                    try
                    {
                        await using var job = scopes.CreateAsyncScope();
                        await job.ServiceProvider.GetRequiredService<RaidSettlementService>()
                            .ProcessAsync(runId, stoppingToken);
                    }
                    catch (Exception error) when (!stoppingToken.IsCancellationRequested)
                    {
                        logger.LogWarning("Settlement {RaidRunId} failed ({Type}), will retry", runId, error.GetType().Name);
                    }
                }
            }
            catch (Exception error) when (!stoppingToken.IsCancellationRequested)
            {
                logger.LogWarning("Settlement scan failed ({Type}), will retry", error.GetType().Name);
            }
        } while (await timer.WaitForNextTickAsync(stoppingToken));
    }
}
