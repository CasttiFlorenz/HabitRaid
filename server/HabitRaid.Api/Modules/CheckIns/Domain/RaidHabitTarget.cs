namespace HabitRaid.Api.Modules.CheckIns.Domain;

// Each revision is effective until the next change. A null target closes the active period.
internal sealed class HabitTargetRevision
{
    public long Id { get; init; }
    public Guid AccountId { get; init; }
    public Guid HabitId { get; init; }
    public DateTime EffectiveAtUtc { get; init; }
    public int? PlanVersion { get; init; }
    public int? WeeklyTargetDays { get; init; }
}

internal sealed class RaidDayTargets
{
    public Guid AccountId { get; init; }
    public DateTime StartedAtUtc { get; init; }
    public DateOnly BusinessDate { get; init; }
    public required string Targets { get; init; }
}
