namespace HabitRaid.Api.Modules.Raids.Domain;

internal sealed record RaidReward(Guid AccountId, int Experience, string? ItemId, string? NoRewardReason);

internal static class RaidRewardRules
{
    // The caller supplies the rules frozen when this raid started, not the current catalog.
    internal static RaidReward[] Calculate(RaidSettlement settlement, RaidRunRules rules)
    {
        long total = settlement.Contributions.Sum(p => (long)p.Contribution);
        return settlement.Contributions.OrderBy(p => p.AccountId)
            .Select(p => Calculate(settlement.Reason, p, rules, total)).ToArray();
    }

    private static RaidReward Calculate(RaidEndReason reason, RaidSettlementContribution player,
        RaidRunRules rules, long total) =>
        reason switch
        {
            RaidEndReason.Wipe => new(player.AccountId, 0, null, "raid_wipe"),
            RaidEndReason.Timeout => new(player.AccountId, 0, null, "raid_timeout"),
            RaidEndReason.Victory when player.Contribution == 0 => new(player.AccountId, 0, null, "no_contribution"),
            RaidEndReason.Victory => new(player.AccountId,
                (int)((long)rules.VictoryExperience * player.Contribution / total), rules.VictoryItemId, null),
            _ => throw new ArgumentOutOfRangeException(nameof(reason))
        };
}
