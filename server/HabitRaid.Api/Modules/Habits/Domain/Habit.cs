namespace HabitRaid.Api.Modules.Habits.Domain;

public sealed class Habit
{
    public Guid Id { get; init; }
    public Guid AccountId { get; init; }
    public required string Name { get; init; }
    public string? Goal { get; init; }
    public string Visibility { get; init; } = "Private";
    public string Status { get; private set; } = "Active";
    public DateTime CreatedAtUtc { get; init; }
    internal string? CreationHash { get; init; }
}
