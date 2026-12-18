using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Raids.Infrastructure;

internal sealed class RaidSettlementStore(HabitRaidDbContext db)
{
    internal async Task<RaidRun?> LockRunAsync(Guid runId, CancellationToken ct) =>
        (await db.RaidRuns.FromSqlInterpolated($"""
            SELECT * FROM "RaidRuns" WHERE "Id" = {runId} FOR UPDATE
            """).AsNoTracking().ToListAsync(ct)).SingleOrDefault();

    internal Task<Dictionary<Guid, int>> ReadFinalHpAsync(Guid runId, CancellationToken ct) =>
        db.RaidCharacters.AsNoTracking().Where(c => c.RaidRunId == runId)
            .ToDictionaryAsync(c => c.AccountId, c => c.CurrentHp, ct);

    internal Task<Guid[]> ExpiredRunsAsync(DateTimeOffset now, CancellationToken ct) =>
        db.RaidRuns.AsNoTracking().Where(r => r.Status == "Active" && r.EndsAt <= now)
            .OrderBy(r => r.EndsAt).ThenBy(r => r.Id).Select(r => r.Id).ToArrayAsync(ct);

    internal async Task<bool> CloseExpiredAsync(Guid runId, DateTimeOffset now, CancellationToken ct)
    {
        await using var transaction = await db.Database.BeginTransactionAsync(ct);
        var run = await LockRunAsync(runId, ct);
        if (run is null || run.Status != "Active" || run.EndsAt > now) return false;
        run.Participants.AddRange(await db.Set<RaidRunParticipant>().AsNoTracking()
            .Where(p => p.RaidRunId == runId).ToListAsync(ct));
        db.RaidRuns.Attach(run);
        var hp = await ReadFinalHpAsync(runId, ct);
        // Boss HP zero can occur in runs recorded before automatic end handling was installed.
        Stage(run, run.BossHp == 0 ? RaidEndReason.Victory : RaidEndReason.Timeout, run.EndsAt, hp);
        await db.SaveChangesAsync(ct);
        await transaction.CommitAsync(ct);
        db.ChangeTracker.Clear();
        return true;
    }

    // The caller holds the run lock and saves the ended run and this snapshot together.
    public RaidSettlement Stage(RaidRun run, RaidEndReason reason, DateTimeOffset endedAtUtc,
        IReadOnlyDictionary<Guid, int>? finalHp = null)
    {
        if (run.Participants.Count == 0 || run.Participants.Any(p => p.RaidRunId != run.Id))
            throw new InvalidOperationException("Load the run with its participants before ending it.");

        run.Status = "Ended";
        var result = new RaidSettlement
        {
            RaidRunId = run.Id, Reason = reason, EndedAtUtc = endedAtUtc, FinalBossHp = run.BossHp,
            Contributions = run.Participants.Select(p => new RaidSettlementContribution
            {
                RaidRunId = run.Id, AccountId = p.AccountId, Contribution = p.Contribution,
                FinalHp = finalHp?.TryGetValue(p.AccountId, out var hp) == true ? hp : null
            }).ToList()
        };
        db.RaidSettlements.Add(result);
        return result;
    }

    public Task<RaidSettlement?> FindAsync(Guid runId, CancellationToken ct) =>
        db.RaidSettlements.AsNoTracking().Include(s => s.Contributions)
            .SingleOrDefaultAsync(s => s.RaidRunId == runId, ct);

    // Include interrupted and failed work. The worker claims a row inside its settlement transaction.
    public Task<Guid[]> UnfinishedAsync(CancellationToken ct) =>
        db.RaidSettlements.AsNoTracking().Where(s => s.CompletedAtUtc == null)
            .OrderBy(s => s.EndedAtUtc).ThenBy(s => s.RaidRunId).Select(s => s.RaidRunId).ToArrayAsync(ct);
}
