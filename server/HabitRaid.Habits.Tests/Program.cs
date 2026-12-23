using HabitRaid.Api.Modules.Habits.Application;
using HabitRaid.Api.Modules.Habits.Domain;

var reviewPlan = new SavePlanRequest(Guid.NewGuid(), 1, "review", null, null, null, "次", 10);
Check(reviewPlan.Validate() == null, "review target above seven");
foreach (var invalidTarget in new int?[] { null, 0, -1 })
    Check((reviewPlan with { WeeklyTargetCount = invalidTarget }).Validate() != null, "invalid review count");
Check((reviewPlan with { WeeklyTargetDays = 1 }).Validate() != null, "mixed daily and weekly target");
var reviewRepo = new MemoryHabits();
var creator = new HabitService(reviewRepo);
var ownerId = Guid.NewGuid();
var createKey = Guid.NewGuid();
Check((await creator.CreateAsync(ownerId, "practice", createKey, default, 10)).Status == HabitCreationStatus.Created &&
    reviewRepo.Rows.Single().Value.Plan is { Method: "Review", WeeklyTargetCount: 10, TargetUnit: "次" },
    "review creation");
Check((await creator.CreateAsync(ownerId, "practice", createKey, default, 11)).Status == HabitCreationStatus.Conflict,
    "review creation request conflict");
var repository = new MemoryHabits();
var service = new HabitService(repository);
var account = Guid.NewGuid();
var request = Guid.NewGuid();
var ct = CancellationToken.None;

foreach (var invalid in new[] { "", "  ", "a", new string('a', 101), new string('阅', 101) })
    Check((await service.CreateAsync(account, invalid, request, ct)).Status == HabitCreationStatus.InvalidName, "invalid name");
Check(repository.Rows.Count == 0, "invalid names do not persist");
Check((await service.CreateAsync(account, "Read", Guid.Empty, ct)).Status == HabitCreationStatus.InvalidRequestId, "empty request UUID");

var created = await service.CreateAsync(account, "  Read  ", request, ct);
Check(created.Status == HabitCreationStatus.Created && created.Habit?.Name == "Read", "valid name is trimmed");
Check(repository.Rows.Values.Single().Plan is { Version: 1, Method: "ManualConfirmation" }, "initial plan");
Check(await service.CreateAsync(account, "Read", request, ct) == created, "replay returns original result");
Check((await service.CreateAsync(account, "Walk", request, ct)).Status == HabitCreationStatus.Conflict, "changed payload conflicts");
Check(repository.Rows.Count == 1, "retry creates no extra records");
Check((await service.ListAsync(Guid.NewGuid(), ct)).Length == 0, "other account sees empty list");
Check((await service.CreateAsync(Guid.NewGuid(), new string('阅', 100), Guid.NewGuid(), ct)).Status ==
    HabitCreationStatus.Created, "100 Chinese characters are accepted");
Check((await service.CreateAsync(Guid.NewGuid(), string.Concat(Enumerable.Repeat("📚", 100)), Guid.NewGuid(), ct)).Status ==
    HabitCreationStatus.Created, "100 Unicode code points are accepted");
var count = new SavePlanRequest(Guid.NewGuid(), 1, "count", 3, 10, null, "pages");
var timed = new SavePlanRequest(Guid.NewGuid(), 2, "timed", 4, null, 600, null);
Check(count.Validate() is null && timed.Validate() is null, "valid count and timed targets");
Check((count with { TargetDurationSeconds = 600 }).Validate() == "invalid_count_target", "count rejects duration");
Check((count with { Unit = null }).Validate() is null, "count permits an omitted unit");
foreach (var invalidUnit in new[] { "", " ", "a\0b", new string('a', 41) })
    Check((count with { Unit = invalidUnit }).Validate() == "invalid_count_target", "reject malformed explicit unit");
foreach (var invalidCount in new[] { 0, 100001 })
    Check((count with { Unit = null, TargetCount = invalidCount }).Validate() == "invalid_count_target", "count bounds");
Check((count with { WeeklyTargetDays = 0 }).Validate() == "invalid_weekly_target", "weekly target minimum");
Check((count with { WeeklyTargetDays = 8 }).Validate() == "invalid_weekly_target", "weekly target bounds");
Check((timed with { TargetDurationSeconds = 59 }).Validate() == "invalid_duration_target", "timer minimum duration");
foreach (var seconds in new[] { 60, 90, 86400 })
    Check((timed with { TargetDurationSeconds = seconds }).Validate() is null, "timer second precision and bounds");
Check((timed with { TargetDurationSeconds = 86401 }).Validate() == "invalid_duration_target", "timer maximum");
Check((timed with { TargetCount = 1 }).Validate() == "invalid_duration_target", "timer rejects count");
Check((timed with { ExpectedVersion = null }).Validate() == "invalid_expected_version", "expected version required");
for (var i = 1; i < Habit.ActiveLimit; i++)
    Check((await service.CreateAsync(account, "Habit " + i, Guid.NewGuid(), ct)).Status == HabitCreationStatus.Created, "below limit");
Check((await service.CreateAsync(account, "Over limit", Guid.NewGuid(), ct)).Status == HabitCreationStatus.LimitReached, "20 active limit");
Check(await service.CreateAsync(account, "Read", request, ct) == created, "replay works at limit");
Check((await service.CreateAsync(Guid.NewGuid(), "Other account", Guid.NewGuid(), ct)).Status == HabitCreationStatus.Created, "per account limit");
Console.WriteLine("Habit service and active limit unit checks passed.");

static void Check(bool condition, string scenario)
{
    if (!condition)
        throw new InvalidOperationException($"Failed: {scenario}");
}

internal sealed class MemoryHabits : IHabitRepository
{
    public Dictionary<Guid, (Habit Habit, CheckInPlan Plan)> Rows { get; } = new();

    public Task<int?> InitialReviewTargetAsync(Guid habitId, CancellationToken ct) =>
        Task.FromResult(Rows[habitId].Plan.WeeklyTargetCount);

    public Task<Habit?> FindAsync(Guid accountId, Guid habitId, CancellationToken ct) =>
        Task.FromResult(Rows.TryGetValue(habitId, out var pair) && pair.Habit.AccountId == accountId ? pair.Habit : null);

    public Task<HabitCreationStatus> TryCreateAsync(Habit habit, CheckInPlan plan, CancellationToken ct) =>
        Task.FromResult(Rows.ContainsKey(habit.Id) ? HabitCreationStatus.Conflict :
            Rows.Values.Count(row => row.Habit.AccountId == habit.AccountId && row.Habit.Status == "Active") >= Habit.ActiveLimit
                ? HabitCreationStatus.LimitReached : Rows.TryAdd(habit.Id, (habit, plan))
                    ? HabitCreationStatus.Created : HabitCreationStatus.Conflict);

    public Task<HabitResponse[]> ListAsync(Guid accountId, CancellationToken ct) =>
        Task.FromResult(Rows.Values.Where(pair => pair.Habit.AccountId == accountId)
            .Select(pair => new HabitResponse(pair.Habit.Id, pair.Habit.Name)).ToArray());
}
