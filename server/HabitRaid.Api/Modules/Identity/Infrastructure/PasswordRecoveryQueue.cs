using System.Threading.Channels;
using HabitRaid.Api.Modules.Identity.Application;

namespace HabitRaid.Api.Modules.Identity.Infrastructure;

internal sealed class PasswordRecoveryQueue(IServiceScopeFactory scopes, ILogger<PasswordRecoveryQueue> logger)
    : BackgroundService
{
    private readonly Channel<string> requests = Channel.CreateBounded<string>(
        new BoundedChannelOptions(100) { SingleReader = true, FullMode = BoundedChannelFullMode.DropWrite });

    public void Enqueue(string email) => requests.Writer.TryWrite(email);

    protected override async Task ExecuteAsync(CancellationToken stoppingToken)
    {
        await foreach (var email in requests.Reader.ReadAllAsync(stoppingToken))
        {
            try
            {
                await using var scope = scopes.CreateAsyncScope();
                await scope.ServiceProvider.GetRequiredService<PasswordRecoveryService>().SendAsync(email, stoppingToken);
            }
            catch (Exception) when (!stoppingToken.IsCancellationRequested)
            {
                // Avoid logging email addresses, tokens, or provider request/response bodies.
                logger.LogWarning("Password recovery request could not be processed.");
            }
        }
    }
}
