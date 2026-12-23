namespace HabitRaid.Api.Modules.Agent.Domain;

internal sealed class WeeklyReport
{
    public Guid AccountId { get; init; }
    public DateOnly WeekStart { get; init; }
    public required string StatisticsJson { get; init; }
    public string? Advice { get; init; }
    public required string Status { get; init; }
    public Guid AttemptId { get; init; }
    public DateTimeOffset UpdatedAt { get; init; }
}
