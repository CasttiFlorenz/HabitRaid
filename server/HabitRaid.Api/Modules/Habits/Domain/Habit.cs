namespace HabitRaid.Api.Modules.Habits.Domain;

public sealed class Habit
{
    public const int ActiveLimit = 20;
    public const int NameMaxLength = 100;
    public Guid Id { get; init; }
    public Guid AccountId { get; init; }
    public required string Name { get; set; }
    public string Visibility { get; set; } = "Private";
    public string Status { get; private set; } = "Active";
    public bool ReminderEnabled { get; set; }
    public string? ReminderTime { get; set; }
    public DateTime CreatedAtUtc { get; init; }

    internal void SetArchived(bool archived)
    {
        Status = archived ? "Archived" : "Active";
        if (archived) ReminderEnabled = false;
    }
}
