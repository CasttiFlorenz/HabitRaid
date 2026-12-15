using HabitRaid.Api.Modules.Rewards.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Rewards.Infrastructure;

internal sealed class SettlementRewardStore(HabitRaidDbContext db)
{
    internal Task<SettlementReward[]> ForSettlementAsync(Guid runId, CancellationToken ct) =>
        db.SettlementRewards.AsNoTracking().Where(r => r.RaidRunId == runId)
            .OrderBy(r => r.AccountId).ThenBy(r => r.RewardKey).ToArrayAsync(ct);

    internal Task<bool> TryReserveExperienceAsync(Guid runId, Guid accountId, long amount, CancellationToken ct)
    {
        ArgumentOutOfRangeException.ThrowIfNegativeOrZero(amount);
        return ReserveAsync(runId, accountId, SettlementReward.Experience, amount, runId, null, ct);
    }

    internal Task<bool> TryReserveItemAsync(Guid runId, Guid accountId, string itemId, CancellationToken ct)
    {
        ArgumentException.ThrowIfNullOrWhiteSpace(itemId);
        return ReserveAsync(runId, accountId, itemId, 1, null, itemId, ct);
    }

    // True: post the corresponding XP entry or ensure ownership inside this same transaction.
    // False: exact replay. Do not touch the account. A changed amount is not a replay.
    private async Task<bool> ReserveAsync(Guid runId, Guid accountId, string key, long amount,
        Guid? xpSource, string? itemId, CancellationToken ct)
    {
        if (db.Database.CurrentTransaction is null)
            throw new InvalidOperationException("Reward posting requires a settlement transaction.");

        var inserted = await db.Database.ExecuteSqlInterpolatedAsync($"""
            INSERT INTO "SettlementRewards"
                ("RaidRunId", "AccountId", "RewardKey", "Amount", "ExperienceSourceId", "ItemId")
            VALUES ({runId}, {accountId}, {key}, {amount}, {xpSource}, {itemId})
            ON CONFLICT ("RaidRunId", "AccountId", "RewardKey") DO NOTHING
            """, ct);
        if (inserted == 1) return true;
        if (!await db.SettlementRewards.AnyAsync(r => r.RaidRunId == runId && r.AccountId == accountId &&
                r.RewardKey == key && r.Amount == amount && r.ExperienceSourceId == xpSource && r.ItemId == itemId, ct))
            throw new InvalidOperationException("Reward differs from the existing grant.");
        return false;
    }
}
