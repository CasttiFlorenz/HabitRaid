using HabitRaid.Api.Modules.Notifications.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Notifications.Infrastructure;

internal sealed class SettlementNotificationStore(HabitRaidDbContext db)
{
    internal async Task<bool> EnqueueAsync(Guid runId, Guid accountId, DateTimeOffset readyAt, CancellationToken ct)
    {
        if (db.Database.CurrentTransaction is null)
            throw new InvalidOperationException("Enqueue inside the settlement transaction.");

        return await db.Database.ExecuteSqlInterpolatedAsync($"""
            INSERT INTO "SettlementNotifications"
                ("Id", "RaidRunId", "AccountId", "Target", "Status", "Attempts", "NextAttemptAtUtc")
            VALUES ({Guid.NewGuid()}, {runId}, {accountId}, 'raid-report', 'Pending', 0, {readyAt.ToUniversalTime()})
            ON CONFLICT ("RaidRunId", "AccountId") DO NOTHING
            """, ct) == 1;
    }

    private IQueryable<SettlementNotification> Outstanding =>
        db.SettlementNotifications.AsNoTracking().Where(n => n.NextAttemptAtUtc != null &&
            db.RaidSettlements.Any(s => s.RaidRunId == n.RaidRunId && s.CompletedAtUtc != null));

    internal Task<SettlementNotification[]> PendingForAsync(Guid accountId, CancellationToken ct) =>
        Outstanding.Where(n => n.AccountId == accountId)
            .OrderBy(n => n.NextAttemptAtUtc).ThenBy(n => n.Id).ToArrayAsync(ct);

    internal Task<SettlementNotification[]> DueAsync(DateTimeOffset now, int limit, CancellationToken ct)
    {
        ArgumentOutOfRangeException.ThrowIfNegativeOrZero(limit);
        return Outstanding.Where(n => n.NextAttemptAtUtc <= now.ToUniversalTime())
            .OrderBy(n => n.NextAttemptAtUtc).ThenBy(n => n.Id).Take(limit).ToArrayAsync(ct);
    }

    // Only the observed attempt can advance. A late callback cannot reopen a delivered notification.
    internal async Task<bool> RecordAttemptAsync(Guid id, Guid accountId, int expectedAttempts,
        DateTimeOffset attemptedAt, DateTimeOffset? retryAt, CancellationToken ct)
    {
        if (retryAt <= attemptedAt) throw new ArgumentOutOfRangeException(nameof(retryAt));
        var attempted = attemptedAt.ToUniversalTime();
        var next = retryAt?.ToUniversalTime();
        var status = next.HasValue ? DeliveryStatus.Retry : DeliveryStatus.Delivered;
        return await Outstanding.Where(n => n.Id == id && n.AccountId == accountId &&
                n.Attempts == expectedAttempts && n.NextAttemptAtUtc <= attempted)
            .ExecuteUpdateAsync(set => set.SetProperty(n => n.Attempts, n => n.Attempts + 1)
                .SetProperty(n => n.LastAttemptAtUtc, attempted)
                .SetProperty(n => n.NextAttemptAtUtc, next)
                .SetProperty(n => n.Status, status), ct) == 1;
    }
}
