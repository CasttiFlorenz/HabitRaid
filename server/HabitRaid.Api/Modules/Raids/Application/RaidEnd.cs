using HabitRaid.Api.Modules.CheckIns.Application;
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
    internal static RaidEndReason? Decide(DateTimeOffset at, DateTimeOffset deadline, int? bossHp, bool survivors) =>
        at >= deadline ? RaidEndReason.Timeout : bossHp == 0 ? RaidEndReason.Victory :
            !survivors ? RaidEndReason.Wipe : null;

    // Called while the writer holds the run lock. A hit or night has already advanced its version.
    internal static void Finish(HabitRaidDbContext db, RaidRun run, DateTimeOffset at, IReadOnlyCollection<RaidCharacter> players)
    {
        var reason = Decide(at, run.EndsAt, run.Rules.ChallengeVersion == null ? run.BossHp : null, players.Any(p => p.Alive));
        if (run.Status != "Active" || reason == null) return;
        run.Status = "Ended";
        if (reason == RaidEndReason.Timeout) run.StateVersion = checked(run.StateVersion + 1);
        new RaidSettlementStore(db).Stage(run, reason.Value, reason == RaidEndReason.Timeout ? run.EndsAt : at,
            players.ToDictionary(p => p.AccountId, p => p.CurrentHp));
    }
}

internal sealed record RaidIntervals(TimeSpan Scan, TimeSpan Retry)
{
    internal static RaidIntervals Read(IConfiguration config)
    {
        TimeSpan Seconds(string key, int fallback)
        {
            var value = config.GetValue("Raids:" + key, fallback);
            return value is >= 1 and <= 86400 ? TimeSpan.FromSeconds(value) :
                throw new InvalidOperationException($"Raids:{key} must be 1..86400");
        }
        return new(Seconds("ScanSeconds", 5), Seconds("NotificationRetrySeconds", 30));
    }
}

internal sealed class RaidDeadlineWorker(IServiceScopeFactory scopes, TimeProvider clock,
    RaidIntervals intervals, ILogger<RaidDeadlineWorker> logger) : BackgroundService
{
    protected override async Task ExecuteAsync(CancellationToken ct)
    {
        using var timer = new PeriodicTimer(intervals.Scan, clock);
        do
        {
            try
            {
                await using var scan = scopes.CreateAsyncScope();
                var db = scan.ServiceProvider.GetRequiredService<HabitRaidDbContext>();
                var now = clock.GetUtcNow();
                var today = CheckInCalendar.DateAt(now.UtcDateTime);
                var midnight = new DateTimeOffset(CheckInCalendar.StartUtc(today));
                var yesterday = today.AddDays(-1);
                var due = await db.RaidRuns.Where(r => r.Status == "Active" &&
                    (r.EndsAt <= now || (r.StartedAt < midnight &&
                        !db.RaidNights.Any(n => n.RaidRunId == r.Id && n.BusinessDate == yesterday))))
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
                        logger.LogError("Raid {RunId} advance failed ({Type}), will retry", id, e.GetType().Name);
                    }
                }
            }
            catch (Exception e) when (!ct.IsCancellationRequested)
            {
                logger.LogError("Raid scan failed ({Type})", e.GetType().Name);
            }
        } while (await timer.WaitForNextTickAsync(ct));
    }
}
