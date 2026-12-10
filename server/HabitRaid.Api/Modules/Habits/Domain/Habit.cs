namespace HabitRaid.Api.Modules.Habits.Domain;

public sealed class Habit
{
    public Guid Id { get; init; }
    public Guid AccountId { get; init; }
    public required string Name { get; init; }
    public string Status { get; private set; } = "Active";
    public DateTime CreatedAtUtc { get; init; }
}
