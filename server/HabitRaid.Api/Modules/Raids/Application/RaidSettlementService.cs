using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.Identity.Infrastructure;
using HabitRaid.Api.Modules.Notifications.Infrastructure;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Rewards.Application;
using HabitRaid.Api.Modules.Rewards.Domain;
using HabitRaid.Api.Modules.Rewards.Infrastructure;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Raids.Application;

internal sealed class RaidSettlementService(HabitRaidDbContext db, TimeProvider clock, CheckInService checkIns,
    ExperienceService experience, SettlementRewardStore rewards, SettlementNotificationStore notices)
{
    internal async Task<bool> ProcessAsync(Guid runId, CancellationToken ct)
    {
        try
        {
            return await CompleteAsync(runId, ct);
        }
        catch (Exception) when (!ct.IsCancellationRequested)
        {
            // CompleteAsync has already released its transaction and rolled back every grant.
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

        var run = await db.RaidRuns.AsNoTracking().SingleAsync(r => r.Id == runId, ct);
        settlement.Contributions.AddRange(await db.Set<RaidSettlementContribution>().AsNoTracking()
            .Where(c => c.RaidRunId == runId).ToListAsync(ct));
        var recipients = new List<RaidReward>();
        foreach (var reward in RaidRewardRules.Calculate(settlement, run.Rules))
        {
            // Account purging also takes this lock before deleting points, experience or inventory.
            if (await AccountLock.AcquireAsync(db, reward.AccountId, ct) is not null)
                recipients.Add(reward);
        }

        await checkIns.LockForSettlementAsync(runId, settlement.EndedAtUtc, ct);
        var xpRuleVersion = await db.ExperienceRuleSets.MaxAsync(rule => rule.Version, ct);
        var completedAt = clock.GetUtcNow().ToUniversalTime();
        if (completedAt < settlement.EndedAtUtc) completedAt = settlement.EndedAtUtc;
        foreach (var reward in recipients)
        {
            if (reward.Experience > 0 &&
                await rewards.TryReserveExperienceAsync(runId, reward.AccountId, reward.Experience, ct))
                await experience.PostAsync(reward.AccountId, runId, reward.Experience, xpRuleVersion, ct);

            if (reward.ItemId is { } itemId &&
                await rewards.TryReserveItemAsync(runId, reward.AccountId, itemId, ct))
            {
                ProfileItems.DescribeOwned(itemId);
                await db.Database.ExecuteSqlInterpolatedAsync($"""
                    INSERT INTO "UserItems" ("AccountId", "ItemId") VALUES ({reward.AccountId}, {itemId})
                    ON CONFLICT ("AccountId", "ItemId") DO NOTHING
                    """, ct);
            }
            await notices.EnqueueAsync(runId, reward.AccountId, completedAt, ct);
        }
        await db.RaidSettlements.Where(s => s.RaidRunId == runId).ExecuteUpdateAsync(set => set
            .SetProperty(s => s.Phase, SettlementPhase.Completed).SetProperty(s => s.CompletedAtUtc, completedAt), ct);
        await transaction.CommitAsync(ct);
        return true;
    }
}
