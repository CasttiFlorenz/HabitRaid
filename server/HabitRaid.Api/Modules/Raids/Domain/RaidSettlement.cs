namespace HabitRaid.Api.Modules.Raids.Domain;

internal enum RaidEndReason { Victory, Wipe, Timeout }
internal enum SettlementPhase { Pending, Processing, Failed, Completed }

internal sealed class RaidSettlement
{
    public Guid RaidRunId { get; init; }
    public RaidEndReason Reason { get; init; }
    public DateTimeOffset EndedAtUtc { get; init; }
    public int FinalBossHp { get; init; }
    public int? ExperiencePercent { get; init; }
    public SettlementPhase Phase { get; set; } = SettlementPhase.Pending;
    public DateTimeOffset? CompletedAtUtc { get; set; }
    public List<RaidSettlementContribution> Contributions { get; init; } = [];
}

internal sealed class RaidSettlementContribution
{
    public Guid RaidRunId { get; init; }
    public Guid AccountId { get; init; }
    public int? FinalHp { get; init; }
    public int Contribution { get; init; }
}
