namespace HabitRaid.Api.Modules.Rewards.Domain;

// One aggregate XP grant and one grant per distinct inventory item per player and settlement.
internal sealed class SettlementReward
{
    internal const string Experience = "experience";
    public Guid RaidRunId { get; init; }
    public Guid AccountId { get; init; }
    public required string RewardKey { get; init; }
    public long Amount { get; init; }
    public Guid? ExperienceSourceId { get; init; }
    public string? ItemId { get; init; }
}
