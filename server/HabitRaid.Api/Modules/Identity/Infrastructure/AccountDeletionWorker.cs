using HabitRaid.Api.Modules.Identity.Application;

namespace HabitRaid.Api.Modules.Identity.Infrastructure;

internal sealed class AccountDeletionWorker(
    IServiceScopeFactory scopes, IConfiguration config, TimeProvider clock, ILogger<AccountDeletionWorker> logger)
    : BackgroundService
{
    protected override async Task ExecuteAsync(CancellationToken stoppingToken)
    {
        var seconds = Math.Clamp(config.GetValue("AccountRecovery:DeletionSweepSeconds", 60), 1, 3600);
        using var timer = new PeriodicTimer(TimeSpan.FromSeconds(seconds), clock);
        while (await timer.WaitForNextTickAsync(stoppingToken))
        {
            try
            {
                await using var scope = scopes.CreateAsyncScope();
                var due = await scope.ServiceProvider.GetRequiredService<AccountDeletionService>()
                    .FindDueAccountsAsync(stoppingToken);
                foreach (var id in due)
                    await PurgeAsync(id, stoppingToken);
            }
            catch (Exception) when (!stoppingToken.IsCancellationRequested)
            {
                logger.LogWarning("Account deletion scan failed and will retry.");
            }
        }
    }

    private async Task PurgeAsync(Guid id, CancellationToken ct)
    {
        try
        {
            await using var scope = scopes.CreateAsyncScope();
            await scope.ServiceProvider.GetRequiredService<AccountDeletionService>().PurgeAsync(id, ct);
        }
        catch (Exception) when (!ct.IsCancellationRequested)
        {
            // A retry starts from the unchanged account after the deletion transaction rolls back.
            logger.LogWarning("An expired account deletion request could not complete and will retry.");
        }
    }
}
