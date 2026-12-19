namespace HabitRaid.Api.Modules.Raids.Domain;

internal sealed record RaidReward(Guid AccountId, int Experience, string? ItemId, string? NoRewardReason);

internal static class RaidRewardRules
{
    // The caller supplies the rules frozen when this raid started, not the current catalog.
    internal static RaidReward[] Calculate(RaidSettlement settlement, RaidRunRules rules) =>
        settlement.Contributions.OrderBy(player => player.AccountId)
            .Select(player => Calculate(settlement.Reason, player, rules)).ToArray();

    internal static RaidReward Calculate(RaidEndReason reason, RaidSettlementContribution player, RaidRunRules rules) =>
        reason switch
        {
            RaidEndReason.Wipe => new(player.AccountId, 0, null, "raid_wipe"),
            RaidEndReason.Timeout => new(player.AccountId, 0, null, "raid_timeout"),
            RaidEndReason.Victory when player.Contribution == 0 => new(player.AccountId, 0, null, "no_contribution"),
            RaidEndReason.Victory => new(player.AccountId, rules.VictoryExperience, rules.VictoryItemId, null),
            _ => throw new ArgumentOutOfRangeException(nameof(reason))
        };
}
