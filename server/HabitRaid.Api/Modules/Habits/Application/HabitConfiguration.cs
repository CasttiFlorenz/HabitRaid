using System.Text;
using HabitRaid.Api.Modules.Habits.Domain;

namespace HabitRaid.Api.Modules.Habits.Application;

internal sealed record CreateHabitRequest(
    string? Name, Guid? RequestId, string? Goal, string? Visibility,
    HabitScheduleInput? Schedule, CheckInPlanInput? CheckInPlan);

internal sealed record HabitScheduleInput(
    string? Type, int[]? Weekdays, DateOnly? StartDate, int? CycleLengthDays,
    int[]? CycleDays, string? TimeZone, TimeOnly? ReminderTime)
{
    public HabitScheduleInput? Normalize()
    {
        if (TimeZone is not { Length: > 0 and <= 100 } ||
            !TimeZoneInfo.TryConvertIanaIdToWindowsId(TimeZone, out _) ||
            ReminderTime is { } reminder && reminder.Ticks % TimeSpan.TicksPerSecond != 0)
            return null;

        return Type switch
        {
            "Weekly" when StartDate is null && CycleLengthDays is null && CycleDays is null &&
                ValidDays(Weekdays, 7) => this with { Weekdays = Weekdays!.Order().ToArray() },
            "Cycle" when Weekdays is null && StartDate is not null && CycleLengthDays is > 0 &&
                ValidDays(CycleDays, CycleLengthDays.Value) => this with { CycleDays = CycleDays!.Order().ToArray() },
            _ => null
        };
    }

    private static bool ValidDays(int[]? days, int maxDay) =>
        days is { Length: > 0 } && days.All(day => day >= 1 && day <= maxDay) &&
        days.Distinct().Count() == days.Length;

    public HabitSchedule ToSchedule(Guid habitId, DateTime now) => new()
    {
        HabitId = habitId, Version = 1, Type = Type!, Weekdays = Weekdays, StartDate = StartDate,
        CycleLengthDays = CycleLengthDays, CycleDays = CycleDays, TimeZone = TimeZone!,
        ReminderTime = ReminderTime, EffectiveFromUtc = now
    };
}

internal sealed record CheckInPlanInput(
    string? Method, int? TargetDurationSeconds, int? TargetCount, string? TargetUnit,
    string? EvidenceType, int? EvidenceMaxBytes)
{
    public CheckInPlanInput? Normalize()
    {
        var noCount = TargetCount is null && TargetUnit is null;
        var noEvidence = EvidenceType is null && EvidenceMaxBytes is null;
        var unit = TargetUnit?.Trim();

        return Method switch
        {
            "ManualConfirmation" when TargetDurationSeconds is null && noCount && noEvidence => this,
            "Timed" when TargetDurationSeconds is > 0 && noCount && noEvidence => this,
            "Count" when TargetDurationSeconds is null && TargetCount is > 0 && noEvidence &&
                unit is { Length: > 0 } && unit.EnumerateRunes().Count() <= 40 && !unit.Contains('\0')
                => this with { TargetUnit = unit },
            "Evidence" when TargetDurationSeconds is null && noCount &&
                EvidenceType is ("Image" or "Text") && EvidenceMaxBytes is > 0 => this,
            _ => null
        };
    }

    public CheckInPlan ToPlan(Guid habitId, DateTime now) => new()
    {
        Id = Guid.NewGuid(), HabitId = habitId, Version = 1, Method = Method!,
        TargetDurationSeconds = TargetDurationSeconds, TargetCount = TargetCount, TargetUnit = TargetUnit,
        EvidenceType = EvidenceType, EvidenceMaxBytes = EvidenceMaxBytes, CreatedAtUtc = now
    };
}

internal sealed record HabitDetailsResponse(
    Guid Id, string Name, string? Goal, string Visibility, string Status,
    DateTime CreatedAtUtc, HabitScheduleResponse? Schedule, CheckInPlanResponse? CheckInPlan);

internal sealed record HabitScheduleResponse(
    int Version, string Type, int[]? Weekdays, DateOnly? StartDate, int? CycleLengthDays,
    int[]? CycleDays, string TimeZone, TimeOnly? ReminderTime, DateTime EffectiveFromUtc);

internal sealed record CheckInPlanResponse(
    Guid Id, int Version, string Method, int? TargetDurationSeconds, int? TargetCount,
    string? TargetUnit, string? EvidenceType, int? EvidenceMaxBytes);

internal sealed record HabitConfiguration(Habit Habit, HabitSchedule? Schedule, CheckInPlan? CheckInPlan)
{
    public HabitDetailsResponse ToResponse() => new(
        Habit.Id, Habit.Name, Habit.Goal, Habit.Visibility, Habit.Status, Habit.CreatedAtUtc,
        Schedule is { } schedule ? new(
            schedule.Version, schedule.Type, schedule.Weekdays, schedule.StartDate, schedule.CycleLengthDays,
            schedule.CycleDays, schedule.TimeZone, schedule.ReminderTime, schedule.EffectiveFromUtc) : null,
        CheckInPlan is { } plan ? new(
            plan.Id, plan.Version, plan.Method, plan.TargetDurationSeconds, plan.TargetCount, plan.TargetUnit,
            plan.EvidenceType, plan.EvidenceMaxBytes) : null);
}
