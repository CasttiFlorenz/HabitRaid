namespace HabitRaid.Api.Modules.Agent.Domain;

// A recommendation is never a CheckInPlan. Only the confirmation flow may create one.
public sealed class AgentDraft
{
    public Guid Id { get; init; }
    public Guid AccountId { get; init; }
    public Guid HabitId { get; init; }
    public Guid RequestId { get; init; }
    public int Version { get; init; } = 1;
    public string Status { get; set; } = "PendingConfirmation";
    public static readonly TimeSpan Lifetime = TimeSpan.FromHours(24);
    public int HabitVersion { get; init; }
    public int RuleVersion { get; init; } = 1;
    public required string RecommendationJson { get; init; }
    public DateTime CreatedAtUtc { get; init; }
}

public sealed class AgentTask
{
    public Guid Id { get; init; }
    public Guid AccountId { get; init; }
    public Guid HabitId { get; init; }
    public Guid RequestId { get; init; }
    public required string InputHash { get; init; }
    public required string Status { get; set; }
    public string? ErrorCode { get; set; }
    public Guid? DraftId { get; set; }
    public DateTime CreatedAtUtc { get; init; }
    public DateTime? CompletedAtUtc { get; set; }
}
