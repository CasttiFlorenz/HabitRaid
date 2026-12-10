using System.Text.Json;
using HabitRaid.Api.Modules.Habits.Application;
using HabitRaid.Api.Modules.Habits.Domain;

var repository = new MemoryHabits();
var service = new HabitService(repository);
var account = Guid.NewGuid();
var other = Guid.NewGuid();
var ct = CancellationToken.None;
var weekly = new HabitScheduleInput("Weekly", [5, 1, 3], null, null, null, "Asia/Shanghai", new TimeOnly(20, 0));
var manual = new CheckInPlanInput("ManualConfirmation", null, null, null, null, null);
var request = new CreateHabitRequest("  Run regularly  ", Guid.NewGuid(), "  Improve fitness  ", null, weekly, manual);

foreach (var invalid in new[] { "", "  ", "a", new string('a', 31) })
    await RejectAsync(request with { Name = invalid }, HabitCreationStatus.InvalidName);
await RejectAsync(request with { RequestId = Guid.Empty }, HabitCreationStatus.InvalidRequestId);
await RejectAsync(request with { Visibility = "Public" }, HabitCreationStatus.InvalidSettings);
await RejectAsync(request with { Schedule = null }, HabitCreationStatus.InvalidSchedule);
await RejectAsync(request with { Schedule = weekly with { Weekdays = [1, 1] } }, HabitCreationStatus.InvalidSchedule);
await RejectAsync(request with { Schedule = weekly with { Weekdays = [0, 1] } }, HabitCreationStatus.InvalidSchedule);
await RejectAsync(request with { Schedule = weekly with { CycleLengthDays = 7 } }, HabitCreationStatus.InvalidSchedule);
await RejectAsync(request with { Schedule = weekly with { TimeZone = "somewhere" } }, HabitCreationStatus.InvalidSchedule);
await RejectAsync(request with { CheckInPlan = null }, HabitCreationStatus.InvalidPlan);
await RejectAsync(request with { CheckInPlan = manual with { TargetCount = 1 } }, HabitCreationStatus.InvalidPlan);
await RejectAsync(request with { CheckInPlan = manual with { Method = "Timed", TargetDurationSeconds = 0 } }, HabitCreationStatus.InvalidPlan);
await RejectAsync(request with { CheckInPlan = manual with { Method = "Count", TargetCount = 5 } }, HabitCreationStatus.InvalidPlan);
await RejectAsync(request with { CheckInPlan = manual with { Method = "Evidence", EvidenceType = "Text" } }, HabitCreationStatus.InvalidPlan);
Check(repository.Rows.Count == 0, "invalid input must leave no persisted rows");

var created = await CreateAsync(request);
Check(created.Name == "Run regularly" && created.Goal == "Improve fitness" && created.Visibility == "Private", "habit profile");
Check(created.Schedule?.Weekdays?.SequenceEqual([1, 3, 5]) == true && created.Schedule.ReminderTime == new TimeOnly(20, 0), "weekly schedule");
Check(created.CheckInPlan is { Version: 1, Method: "ManualConfirmation" }, "explicit manual plan");

var replay = await CreateAsync(request with
{
    Name = created.Name, Goal = created.Goal, Visibility = "Private",
    Schedule = weekly with { Weekdays = [1, 3, 5] }
});
Check(JsonSerializer.Serialize(replay) == JsonSerializer.Serialize(created) && repository.Rows.Count == 1, "normalized retry is identical");
await RejectAsync(request with { Goal = "New goal" }, HabitCreationStatus.Conflict);
await RejectAsync(request with { Visibility = "Summary" }, HabitCreationStatus.Conflict);
await RejectAsync(request with { Schedule = weekly with { Weekdays = [2, 4] } }, HabitCreationStatus.Conflict);
await RejectAsync(request with { CheckInPlan = manual with { Method = "Timed", TargetDurationSeconds = 1800 } }, HabitCreationStatus.Conflict);
Check(await service.GetAsync(other, created.Id, ct) is null, "configuration is private to its owner");
Check((await service.ListAsync(other, ct)).Length == 0, "other account sees an empty list");

var cycle = new HabitScheduleInput("Cycle", null, new DateOnly(2026, 12, 10), 4, [1, 3], "Asia/Shanghai", null);
await RejectAsync(request with { Schedule = cycle with { CycleDays = [1, 5] } }, HabitCreationStatus.InvalidSchedule);
var timed = await CreateAsync(request with
{
    RequestId = Guid.NewGuid(), Schedule = cycle,
    CheckInPlan = manual with { Method = "Timed", TargetDurationSeconds = 1800 }
});
Check(timed.Schedule is { Type: "Cycle", CycleLengthDays: 4 } &&
    timed.CheckInPlan is { Method: "Timed", TargetDurationSeconds: 1800 }, "cyclic timed plan");
var counted = await CreateAsync(request with
{
    RequestId = Guid.NewGuid(),
    CheckInPlan = manual with { Method = "Count", TargetCount = 10, TargetUnit = "  pages  " }
});
Check(counted.CheckInPlan is { Method: "Count", TargetCount: 10, TargetUnit: "pages" }, "count plan and unit");
foreach (var type in new[] { "Image", "Text" })
{
    var evidence = await CreateAsync(request with
    {
        RequestId = Guid.NewGuid(),
        CheckInPlan = manual with { Method = "Evidence", EvidenceType = type, EvidenceMaxBytes = 4096 }
    });
    Check(evidence.CheckInPlan is { Method: "Evidence", EvidenceMaxBytes: 4096 } &&
        evidence.CheckInPlan.EvidenceType == type, "evidence plan");
}
Console.WriteLine("Habit configuration, validation and replay unit checks passed.");

async Task RejectAsync(CreateHabitRequest input, HabitCreationStatus expected)
{
    var result = await service.CreateAsync(account, input, ct);
    Check(result.Status == expected && result.Habit is null, $"expected {expected}, got {result.Status}");
}

async Task<HabitDetailsResponse> CreateAsync(CreateHabitRequest input)
{
    var result = await service.CreateAsync(account, input, ct);
    return result.Habit ?? throw new InvalidOperationException($"Expected a created habit, got {result.Status}.");
}

static void Check(bool condition, string scenario)
{
    if (!condition)
        throw new InvalidOperationException($"Failed: {scenario}");
}

internal sealed class MemoryHabits : IHabitRepository
{
    public Dictionary<Guid, HabitConfiguration> Rows { get; } = new();

    public Task<HabitConfiguration?> FindAsync(Guid accountId, Guid habitId, CancellationToken ct) =>
        Task.FromResult(Rows.TryGetValue(habitId, out var row) && row.Habit.AccountId == accountId ? row : null);

    public Task<bool> TryCreateAsync(Habit habit, HabitSchedule schedule, CheckInPlan plan, CancellationToken ct) =>
        Task.FromResult(Rows.TryAdd(habit.Id, new(habit, schedule, plan)));

    public Task<HabitResponse[]> ListAsync(Guid accountId, CancellationToken ct) =>
        Task.FromResult(Rows.Values.Where(row => row.Habit.AccountId == accountId)
            .Select(row => new HabitResponse(row.Habit.Id, row.Habit.Name)).ToArray());
}
