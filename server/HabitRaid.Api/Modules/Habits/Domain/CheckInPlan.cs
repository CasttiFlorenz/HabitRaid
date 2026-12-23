namespace HabitRaid.Api.Modules.Habits.Domain;

// Only confirmed plans belong here; Agent candidates use AgentDraft.
public sealed class CheckInPlan
{
    public const string ReviewMethod = "Review";
    public int? WeeklyTargetCount { get; init; }
    public const string CountUnit = "次";
    public Guid Id { get; init; }
    public Guid HabitId { get; init; }
    public int Version { get; init; }
    public required string Method { get; init; }
    public int? TargetCount { get; init; }
    public int? TargetDurationSeconds { get; init; }
    public int? WeeklyTargetDays { get; init; }
    public string? TargetUnit { get; init; }
    public Guid? RequestId { get; init; }
    public DateTime CreatedAtUtc { get; init; }
}
