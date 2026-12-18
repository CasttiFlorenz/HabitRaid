using System.Collections.Concurrent;
using HabitRaid.Api.Modules.Identity.Application;
using HabitRaid.Api.Modules.Identity.Presentation;
using HabitRaid.Api.Modules.Raids.Application;
using HabitRaid.Api.Persistence;
using Microsoft.AspNetCore.SignalR;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Realtime;

internal sealed class RaidSubscriptions
{
    internal readonly ConcurrentDictionary<(string Connection, Guid Run), (Guid Account, Guid Session)> Entries = new();

    internal void Remove(string connection)
    {
        foreach (var key in Entries.Keys.Where(k => k.Connection == connection))
            Entries.TryRemove(key, out _);
    }
}

internal sealed class RaidHub(HabitRaidDbContext db, RaidSubscriptions subscriptions,
    ILoginSessionRepository sessions) : Hub
{
    public async Task Subscribe(Guid runId)
    {
        var ct = Context.ConnectionAborted;
        if (ActiveLoginSessionRequirement.ReadSession(Context.User!) is not { } identity ||
            !await sessions.IsActiveAsync(identity.SessionId, identity.AccountId, ct))
            throw new HubException("session_inactive");
        if (!await db.RaidRuns.AnyAsync(r => r.Id == runId &&
            r.Participants.Any(p => p.AccountId == identity.AccountId), ct))
            throw new HubException("raid_run_not_found");
        subscriptions.Entries[(Context.ConnectionId, runId)] = identity;
    }

    public void Unsubscribe(Guid runId) => subscriptions.Entries.TryRemove((Context.ConnectionId, runId), out _);

    public override Task OnDisconnectedAsync(Exception? exception)
    {
        subscriptions.Remove(Context.ConnectionId);
        return base.OnDisconnectedAsync(exception);
    }
}

internal sealed class RaidEvents(IHubContext<RaidHub> hub, RaidSubscriptions subscriptions,
    ILoginSessionRepository sessions, ILogger<RaidEvents> logger) : IRaidEvents
{
    public async Task PublishAsync(Guid runId, int version)
    {
        using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(5));
        try
        {
            List<string> clients = [];
            foreach (var (key, user) in subscriptions.Entries)
            {
                if (key.Run != runId) continue;
                if (await sessions.IsActiveAsync(user.Session, user.Account, timeout.Token))
                    clients.Add(key.Connection);
                else subscriptions.Entries.TryRemove(key, out _);
            }
            if (clients.Count != 0)
                await hub.Clients.Clients(clients).SendAsync("RaidChanged", new { runId, version }, timeout.Token);
        }
        catch (Exception ex)
        {
            logger.LogWarning(ex, "Notification failed for committed raid {RunId} version {Version}", runId, version);
        }
    }
}
