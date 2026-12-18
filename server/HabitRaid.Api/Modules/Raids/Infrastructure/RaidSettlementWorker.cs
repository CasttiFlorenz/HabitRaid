using HabitRaid.Api.Modules.Raids.Application;

namespace HabitRaid.Api.Modules.Raids.Infrastructure;

internal sealed class RaidSettlementWorker(IServiceScopeFactory scopes, TimeProvider clock,
    ILogger<RaidSettlementWorker> logger) : BackgroundService
{
    protected override async Task ExecuteAsync(CancellationToken stoppingToken)
    {
        using var timer = new PeriodicTimer(TimeSpan.FromSeconds(15), clock);
        do
        {
            try
            {
                await using var scope = scopes.CreateAsyncScope();
                var store = scope.ServiceProvider.GetRequiredService<RaidSettlementStore>();
                foreach (var runId in await store.ExpiredRunsAsync(clock.GetUtcNow(), stoppingToken))
                    await RunAsync(runId, expire: true, stoppingToken);
                foreach (var runId in await store.UnfinishedAsync(stoppingToken))
                    await RunAsync(runId, expire: false, stoppingToken);
            }
            catch (Exception error) when (!stoppingToken.IsCancellationRequested)
            {
                logger.LogWarning(error, "The raid settlement scan will retry.");
            }
        } while (await timer.WaitForNextTickAsync(stoppingToken));
    }

    private async Task RunAsync(Guid runId, bool expire, CancellationToken ct)
    {
        try
        {
            await using var scope = scopes.CreateAsyncScope();
            if (expire)
                await scope.ServiceProvider.GetRequiredService<RaidSettlementStore>()
                    .CloseExpiredAsync(runId, clock.GetUtcNow(), ct);
            else
                await scope.ServiceProvider.GetRequiredService<RaidSettlementService>().ProcessAsync(runId, ct);
        }
        catch (Exception error) when (!ct.IsCancellationRequested)
        {
            logger.LogWarning(error, "Raid {RaidRunId} has unfinished settlement work.", runId);
        }
    }
}
