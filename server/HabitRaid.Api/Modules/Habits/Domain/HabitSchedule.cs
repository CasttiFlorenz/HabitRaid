namespace HabitRaid.Api.Modules.Habits.Domain;

public sealed class HabitSchedule
{
    public Guid HabitId { get; init; }
    public int Version { get; init; }
    public required string Type { get; init; }
    public int[]? Weekdays { get; init; }
    public DateOnly? StartDate { get; init; }
    public int? CycleLengthDays { get; init; }
    public int[]? CycleDays { get; init; }
    public required string TimeZone { get; init; }
    public TimeOnly? ReminderTime { get; init; }
    public DateTime EffectiveFromUtc { get; init; }
}
