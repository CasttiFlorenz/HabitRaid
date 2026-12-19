using HabitRaid.Api.Modules.Identity.Infrastructure;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Rewards.Application;
using HabitRaid.Api.Modules.Rewards.Domain;
using HabitRaid.Api.Modules.Rewards.Infrastructure;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Raids.Application;

internal sealed record RaidExperienceReport(long Amount, long? ExperienceBefore, long? ExperienceAfter,
    int? LevelBefore, int? LevelAfter);
internal sealed record RaidItemReport(string Id, string Category, string Name, string Resource);

internal sealed class RaidSettlementGrants(HabitRaidDbContext db, ExperienceService experience,
    SettlementRewardStore rewards)
{
    internal async Task<RaidExperienceReport?> GrantExperienceAsync(Guid runId, RaidReward reward,
        int experienceRuleVersion, CancellationToken ct)
    {
        if (reward.Experience == 0) return null;
        await LockRecipientAsync(reward.AccountId, ct);
        if (await rewards.TryReserveExperienceAsync(runId, reward.AccountId, reward.Experience, ct))
            await experience.PostAsync(reward.AccountId, runId, reward.Experience, experienceRuleVersion, ct);

        // Read the original posting rather than the player's current progress after later raids.
        var entry = await db.ExperienceEntries.AsNoTracking()
            .SingleAsync(e => e.AccountId == reward.AccountId && e.SourceId == runId, ct);
        return new(entry.Amount, entry.ExperienceBefore, entry.ExperienceBefore + entry.Amount,
            entry.LevelBefore, entry.LevelAfter);
    }

    internal async Task<RaidItemReport?> GrantItemAsync(Guid runId, RaidReward reward, CancellationToken ct)
    {
        if (reward.ItemId is not { } itemId) return null;
        var (item, category) = ProfileItems.DescribeOwned(itemId);
        await LockRecipientAsync(reward.AccountId, ct);
        if (await rewards.TryReserveItemAsync(runId, reward.AccountId, itemId, ct))
            await db.Database.ExecuteSqlInterpolatedAsync($"""
                INSERT INTO "UserItems" ("AccountId", "ItemId") VALUES ({reward.AccountId}, {itemId})
                ON CONFLICT ("AccountId", "ItemId") DO NOTHING
                """, ct);

        return new(item.Id, category, item.Name, item.Resource);
    }

    private async Task LockRecipientAsync(Guid accountId, CancellationToken ct)
    {
        if (db.Database.CurrentTransaction is null)
            throw new InvalidOperationException("Reward posting requires a settlement transaction.");
        if (await AccountLock.AcquireAsync(db, accountId, ct) is null)
            throw new InvalidOperationException("Unknown reward recipient.");
    }
}
