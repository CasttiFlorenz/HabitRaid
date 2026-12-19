using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.Identity.Infrastructure;
using HabitRaid.Api.Modules.Notifications.Infrastructure;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Raids.Application;

internal sealed class RaidSettlementService(HabitRaidDbContext db, TimeProvider clock, CheckInService checkIns,
    RaidSettlementGrants grants, SettlementNotificationStore notices)
{
    internal async Task<bool> ProcessAsync(Guid runId, CancellationToken ct)
    {
        try
        {
            return await CompleteAsync(runId, ct);
        }
        catch (Exception) when (!ct.IsCancellationRequested)
        {
            // CompleteAsync has disposed the failed transaction. Never overwrite a completed recovery.
            await db.RaidSettlements.Where(s => s.RaidRunId == runId && s.CompletedAtUtc == null)
                .ExecuteUpdateAsync(set => set.SetProperty(s => s.Phase, SettlementPhase.Failed), ct);
            throw;
        }
    }

    private async Task<bool> CompleteAsync(Guid runId, CancellationToken ct)
    {
        await using var transaction = await db.Database.BeginTransactionAsync(ct);
        var settlement = (await db.RaidSettlements.FromSqlInterpolated($"""
            SELECT * FROM "RaidSettlements" WHERE "RaidRunId" = {runId} AND "CompletedAtUtc" IS NULL
            FOR UPDATE SKIP LOCKED
            """).AsNoTracking().ToListAsync(ct)).SingleOrDefault();
        if (settlement is null) return false;

        var run = await db.RaidRuns.AsNoTracking().Include(r => r.Participants).SingleAsync(r => r.Id == runId, ct);
        settlement.Contributions.AddRange(await db.Set<RaidSettlementContribution>().AsNoTracking()
            .Where(c => c.RaidRunId == runId).ToListAsync(ct));
        if (run.Status == "Active" || settlement.Contributions.Count == 0 ||
            !run.Participants.Select(p => p.AccountId).ToHashSet()
                .SetEquals(settlement.Contributions.Select(c => c.AccountId)))
            throw new InvalidOperationException("Expected a complete frozen settlement.");

        var recipients = new List<RaidReward>();
        foreach (var reward in RaidRewardRules.Calculate(settlement, run.Rules))
        {
            // Keep deletion and reward posting in the same account lock order.
            if (await AccountLock.AcquireAsync(db, reward.AccountId, ct) is not null)
                recipients.Add(reward);
        }

        var completedAt = clock.GetUtcNow().ToUniversalTime();
        if (completedAt < settlement.EndedAtUtc) completedAt = settlement.EndedAtUtc;
        var experienceRule = await db.ExperienceRuleSets.MaxAsync(rule => rule.Version, ct);
        await checkIns.LockForSettlementAsync(runId, completedAt, ct);
        foreach (var reward in recipients)
        {
            await grants.GrantExperienceAsync(runId, reward, experienceRule, ct);
            await grants.GrantItemAsync(runId, reward, ct);
            await notices.EnqueueAsync(runId, reward.AccountId, completedAt, ct);
        }

        // The completion marker and the rewards become visible in the same commit.
        await db.RaidSettlements.Where(s => s.RaidRunId == runId).ExecuteUpdateAsync(set => set
            .SetProperty(s => s.Phase, SettlementPhase.Completed).SetProperty(s => s.CompletedAtUtc, completedAt), ct);
        await transaction.CommitAsync(ct);
        return true;
    }
}
