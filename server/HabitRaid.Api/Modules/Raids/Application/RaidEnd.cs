using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Raids.Application;

internal interface IRaidEvents
{
    Task PublishAsync(Guid runId, int version);
}

internal static class RaidEnd
{
    internal static RaidEndReason? Decide(DateTimeOffset at, DateTimeOffset deadline, int bossHp, bool survivors) =>
        at >= deadline ? RaidEndReason.Timeout : bossHp == 0 ? RaidEndReason.Victory :
            !survivors ? RaidEndReason.Wipe : null;

    // Called while the writer holds the run lock. A hit or night has already advanced its version.
    internal static void Finish(HabitRaidDbContext db, RaidRun run, DateTimeOffset at, IReadOnlyCollection<RaidCharacter> players)
    {
        var reason = Decide(at, run.EndsAt, run.BossHp, players.Any(p => p.Alive));
        if (run.Status != "Active" || reason == null) return;
        run.Status = "Ended";
        if (reason == RaidEndReason.Timeout) run.StateVersion = checked(run.StateVersion + 1);
        new RaidSettlementStore(db).Stage(run, reason.Value, reason == RaidEndReason.Timeout ? run.EndsAt : at,
            players.ToDictionary(p => p.AccountId, p => p.CurrentHp));
    }
}

internal sealed class RaidDeadlineWorker(IServiceScopeFactory scopes, TimeProvider clock,
    ILogger<RaidDeadlineWorker> logger) : BackgroundService
{
    protected override async Task ExecuteAsync(CancellationToken ct)
    {
        using var timer = new PeriodicTimer(TimeSpan.FromSeconds(5), clock);
        do
        {
            try
            {
                await using var scan = scopes.CreateAsyncScope();
                var db = scan.ServiceProvider.GetRequiredService<HabitRaidDbContext>();
                var now = clock.GetUtcNow();
                var due = await db.RaidRuns.Where(r => r.Status == "Active" && r.EndsAt <= now)
                    .OrderBy(r => r.EndsAt).Select(r => r.Id).ToListAsync(ct);
                foreach (var id in due)
                {
                    try
                    {
                        await using var job = scopes.CreateAsyncScope();
                        await job.ServiceProvider.GetRequiredService<RaidNightService>()
                            .ResolveThroughAsync(id, DateOnly.MaxValue, ct);
                    }
                    catch (Exception e) when (!ct.IsCancellationRequested)
                    {
                        logger.LogError(e, "Retry ending raid {RunId} on next scan", id);
                    }
                }
            }
            catch (Exception e) when (!ct.IsCancellationRequested)
            {
                logger.LogError(e, "Raid deadline scan failed");
            }
        } while (await timer.WaitForNextTickAsync(ct));
    }
}
