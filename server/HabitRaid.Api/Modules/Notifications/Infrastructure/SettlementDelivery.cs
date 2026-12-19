using HabitRaid.Api.Modules.Identity.Application;
using HabitRaid.Api.Modules.Notifications.Domain;
using HabitRaid.Api.Modules.Raids.Application;
using HabitRaid.Api.Persistence;
using HabitRaid.Api.Realtime;
using Microsoft.AspNetCore.SignalR;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Notifications.Infrastructure;

internal sealed record ReportNotice(Guid NotificationId, Guid RunId, string Target)
{
    internal static ReportNotice From(SettlementNotification n) => new(n.Id, n.RaidRunId, n.Target);
}

internal sealed class SettlementDelivery(HabitRaidDbContext db, SettlementNotificationStore store,
    TimeProvider clock, RaidIntervals intervals, RaidSubscriptions subscriptions, ILoginSessionRepository sessions,
    IHubContext<RaidHub> hub)
{
    internal async Task<ReportNotice[]> InboxAsync(Guid actor, CancellationToken ct) =>
        (await store.PendingForAsync(actor, ct)).Select(ReportNotice.From).ToArray();

    internal async Task<bool> AcknowledgeAsync(Guid id, Guid actor, CancellationToken ct)
    {
        var owned = db.SettlementNotifications.Where(n => n.Id == id && n.AccountId == actor &&
            db.RaidSettlements.Any(s => s.RaidRunId == n.RaidRunId && s.CompletedAtUtc != null));
        var now = clock.GetUtcNow();
        // A pull can be acknowledged before the first background scan.
        if (await owned.Where(n => n.Status != DeliveryStatus.Delivered).ExecuteUpdateAsync(set => set
            .SetProperty(n => n.Status, DeliveryStatus.Delivered)
            .SetProperty(n => n.Attempts, n => n.Attempts == 0 ? 1 : n.Attempts)
            .SetProperty(n => n.LastAttemptAtUtc, n => n.LastAttemptAtUtc ?? now)
            .SetProperty(n => n.NextAttemptAtUtc, (DateTimeOffset?)null), ct) == 1) return true;
        return await owned.AnyAsync(n => n.Status == DeliveryStatus.Delivered, ct);
    }

    internal async Task TrySendAsync(SettlementNotification n, CancellationToken ct)
    {
        // Reserve this attempt before network I/O. A crash or lost ACK leaves a durable retry.
        var now = clock.GetUtcNow();
        if (!await store.RecordAttemptAsync(n.Id, n.AccountId, n.Attempts, now, now + intervals.Retry, ct)) return;
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct);
        timeout.CancelAfter(TimeSpan.FromSeconds(4));
        List<string> clients = [];
        foreach (var (key, identity) in subscriptions.Entries)
            if (key.Run == n.RaidRunId && identity.Account == n.AccountId &&
                await sessions.IsActiveAsync(identity.Session, identity.Account, timeout.Token))
                clients.Add(key.Connection);
        if (clients.Count > 0)
            await hub.Clients.Clients(clients).SendAsync("RaidReportReady", ReportNotice.From(n), timeout.Token);
    }
}

internal sealed class SettlementDeliveryWorker(IServiceScopeFactory scopes, TimeProvider clock,
    RaidIntervals intervals, ILogger<SettlementDeliveryWorker> log) : BackgroundService
{
    protected override async Task ExecuteAsync(CancellationToken ct)
    {
        using var timer = new PeriodicTimer(intervals.Scan, clock);
        do
        {
            try
            {
                await using var scope = scopes.CreateAsyncScope();
                var store = scope.ServiceProvider.GetRequiredService<SettlementNotificationStore>();
                foreach (var n in await store.DueAsync(clock.GetUtcNow(), 100, ct))
                {
                    try
                    {
                        await using var job = scopes.CreateAsyncScope();
                        await job.ServiceProvider.GetRequiredService<SettlementDelivery>().TrySendAsync(n, ct);
                    }
                    catch (Exception e) when (!ct.IsCancellationRequested)
                    {
                        log.LogWarning("Notification {Id} attempt {Attempt} failed ({Type}), will retry",
                            n.Id, n.Attempts + 1, e.GetType().Name);
                    }
                }
            }
            catch (Exception e) when (!ct.IsCancellationRequested)
            {
                log.LogWarning("Notification scan failed ({Type}), will retry", e.GetType().Name);
            }
        } while (await timer.WaitForNextTickAsync(ct));
    }
}
