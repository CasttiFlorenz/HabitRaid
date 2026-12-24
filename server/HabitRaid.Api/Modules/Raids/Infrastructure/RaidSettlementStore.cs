using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Raids.Infrastructure;

internal sealed class RaidSettlementStore(HabitRaidDbContext db)
{
    // The caller holds the run lock and saves the ended run and this snapshot together.
    public RaidSettlement Stage(RaidRun run, RaidEndReason reason, DateTimeOffset endedAtUtc,
        IReadOnlyDictionary<Guid, int>? hp = null)
    {
        if (run.Participants.Count == 0 || run.Participants.Any(p => p.RaidRunId != run.Id))
            throw new InvalidOperationException("Load the run with its participants before ending it.");

        var result = new RaidSettlement
        {
            RaidRunId = run.Id, Reason = reason, EndedAtUtc = endedAtUtc, FinalBossHp = run.BossHp,
            ExperiencePercent = run.Rules.ExperiencePercent,
            Contributions = run.Participants.Select(p => new RaidSettlementContribution
            {
                RaidRunId = run.Id, AccountId = p.AccountId, Contribution = p.Contribution, FinalHp = hp?[p.AccountId]
            }).ToList()
        };
        db.RaidSettlements.Add(result);
        return result;
    }

    public Task<RaidSettlement?> FindAsync(Guid runId, CancellationToken ct) =>
        db.RaidSettlements.AsNoTracking().Include(s => s.Contributions)
            .SingleOrDefaultAsync(s => s.RaidRunId == runId, ct);

    // Include interrupted and failed work. The worker claims the row inside its settlement transaction.
    public Task<Guid[]> UnfinishedAsync(CancellationToken ct) =>
        db.RaidSettlements.AsNoTracking().Where(s => s.CompletedAtUtc == null)
            .OrderBy(s => s.EndedAtUtc).ThenBy(s => s.RaidRunId).Select(s => s.RaidRunId).ToArrayAsync(ct);
}
