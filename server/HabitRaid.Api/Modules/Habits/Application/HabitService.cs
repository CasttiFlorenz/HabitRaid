using System.Text;
using System.Security.Cryptography;
using System.Text.Json;
using HabitRaid.Api.Modules.Habits.Domain;

namespace HabitRaid.Api.Modules.Habits.Application;

internal record HabitResponse(Guid Id, string Name);
internal enum HabitCreationStatus { Created, InvalidName, InvalidRequestId, InvalidSettings, InvalidSchedule, InvalidPlan, Conflict }
internal record HabitCreationResult(HabitCreationStatus Status, HabitDetailsResponse? Habit = null);

internal interface IHabitRepository
{
    Task<HabitConfiguration?> FindAsync(Guid accountId, Guid habitId, CancellationToken ct);
    Task<bool> TryCreateAsync(Habit habit, HabitSchedule schedule, CheckInPlan plan, CancellationToken ct);
    Task<HabitResponse[]> ListAsync(Guid accountId, CancellationToken ct);
}

internal sealed class HabitService(IHabitRepository repository)
{
    public Task<HabitResponse[]> ListAsync(Guid accountId, CancellationToken ct) =>
        repository.ListAsync(accountId, ct);

    public async Task<HabitDetailsResponse?> GetAsync(Guid accountId, Guid habitId, CancellationToken ct) =>
        (await repository.FindAsync(accountId, habitId, ct))?.ToResponse();

    public async Task<HabitCreationResult> CreateAsync(Guid accountId, CreateHabitRequest request, CancellationToken ct)
    {
        var name = request.Name?.Trim();
        if (name is null || name.EnumerateRunes().Count() is < 2 or > 30 || name.Contains('\0'))
            return new(HabitCreationStatus.InvalidName);
        if (request.RequestId is not { } requestId || requestId == Guid.Empty)
            return new(HabitCreationStatus.InvalidRequestId);

        var goal = request.Goal?.Trim();
        var visibility = request.Visibility ?? "Private";
        if (goal?.Contains('\0') == true || visibility is not ("Private" or "Summary" or "Detailed"))
            return new(HabitCreationStatus.InvalidSettings);
        if (request.Schedule?.Normalize() is not { } scheduleInput)
            return new(HabitCreationStatus.InvalidSchedule);
        if (request.CheckInPlan?.Normalize() is not { } planInput)
            return new(HabitCreationStatus.InvalidPlan);

        var normalized = new CreateHabitRequest(
            name, requestId, string.IsNullOrEmpty(goal) ? null : goal, visibility, scheduleInput, planInput);
        var fingerprint = Convert.ToHexString(SHA256.HashData(JsonSerializer.SerializeToUtf8Bytes(normalized)));

        // The primary key reserves the same create operation across instances and retries.
        var input = new byte[32];
        accountId.TryWriteBytes(input.AsSpan(0, 16));
        requestId.TryWriteBytes(input.AsSpan(16, 16));
        var habitId = new Guid(SHA256.HashData(input).AsSpan(0, 16));

        var existing = await repository.FindAsync(accountId, habitId, ct);
        if (existing is not null)
            return Replay(existing, fingerprint);

        var now = DateTime.UtcNow;
        // PostgreSQL timestamps have microsecond precision.
        now = now.AddTicks(-(now.Ticks % 10));
        var habit = new Habit
        {
            Id = habitId, AccountId = accountId, Name = name, Goal = normalized.Goal,
            Visibility = visibility, CreatedAtUtc = now, CreationHash = fingerprint
        };
        var schedule = scheduleInput.ToSchedule(habitId, now);
        var plan = planInput.ToPlan(habitId, now);

        if (await repository.TryCreateAsync(habit, schedule, plan, ct))
            return new(HabitCreationStatus.Created, new HabitConfiguration(habit, schedule, plan).ToResponse());

        existing = await repository.FindAsync(accountId, habitId, ct);
        return existing is null ? new(HabitCreationStatus.Conflict) : Replay(existing, fingerprint);
    }

    private static HabitCreationResult Replay(HabitConfiguration existing, string fingerprint) =>
        existing.Habit.CreationHash == fingerprint
            ? new(HabitCreationStatus.Created, existing.ToResponse())
            : new(HabitCreationStatus.Conflict);
}
