namespace HabitRaid.Api.Modules.Raids.Domain;

internal sealed class RaidAction
{
    public Guid Id { get; init; }
    public Guid RaidRunId { get; init; }
    public Guid AccountId { get; init; }
    public Guid RequestId { get; init; }
    public required string Kind { get; init; }
    public int VersionBefore { get; init; }
    public int VersionAfter { get; init; }
    public int BossHpBefore { get; init; }
    public int BossHpAfter { get; init; }
    public int ContributionBefore { get; init; }
    public int ContributionAfter { get; init; }
    public Guid? TargetAccountId { get; init; }
    public int EffectAmount { get; init; }
    public int? InspirationStacks { get; init; }
    public int PointCost { get; init; }
    public Guid LedgerEntryId { get; init; }
    public DateTimeOffset CreatedAt { get; init; }
}
