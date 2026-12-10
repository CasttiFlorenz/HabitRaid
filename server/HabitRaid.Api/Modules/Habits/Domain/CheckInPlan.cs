namespace HabitRaid.Api.Modules.Habits.Domain;

// Only confirmed plans belong here; Agent candidates use AgentDraft.
public sealed class CheckInPlan
{
    public Guid Id { get; init; }
    public Guid HabitId { get; init; }
    public int Version { get; init; }
    public required string Method { get; init; }
    public int? TargetCount { get; init; }
    public int? TargetDurationSeconds { get; init; }
    public string? TargetUnit { get; init; }
    public string? EvidenceType { get; init; }
    public int? EvidenceMaxBytes { get; init; }
    public DateTime CreatedAtUtc { get; init; }
}
