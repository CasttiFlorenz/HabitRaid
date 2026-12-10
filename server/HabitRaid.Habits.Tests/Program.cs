using HabitRaid.Api.Modules.Habits.Application;
using HabitRaid.Api.Modules.Habits.Domain;

var repository = new MemoryHabits();
var service = new HabitService(repository);
var account = Guid.NewGuid();
var request = Guid.NewGuid();
var ct = CancellationToken.None;

foreach (var invalid in new[] { "", "  ", "a", new string('a', 31) })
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
Console.WriteLine("Habit service unit checks passed.");

static void Check(bool condition, string scenario)
{
    if (!condition)
        throw new InvalidOperationException($"Failed: {scenario}");
}

internal sealed class MemoryHabits : IHabitRepository
{
    public Dictionary<Guid, (Habit Habit, CheckInPlan Plan)> Rows { get; } = new();

    public Task<Habit?> FindAsync(Guid accountId, Guid habitId, CancellationToken ct) =>
        Task.FromResult(Rows.TryGetValue(habitId, out var pair) && pair.Habit.AccountId == accountId ? pair.Habit : null);

    public Task<bool> TryCreateAsync(Habit habit, CheckInPlan plan, CancellationToken ct) =>
        Task.FromResult(Rows.TryAdd(habit.Id, (habit, plan)));

    public Task<HabitResponse[]> ListAsync(Guid accountId, CancellationToken ct) =>
        Task.FromResult(Rows.Values.Where(pair => pair.Habit.AccountId == accountId)
            .Select(pair => new HabitResponse(pair.Habit.Id, pair.Habit.Name)).ToArray());
}
