using System.Text;
using System.Security.Cryptography;
using HabitRaid.Api.Modules.Habits.Domain;

namespace HabitRaid.Api.Modules.Habits.Application;

internal record HabitResponse(Guid Id, string Name);
internal enum HabitCreationStatus { Created, InvalidName, InvalidReviewTarget, InvalidRequestId, Conflict, LimitReached }
internal record HabitCreationResult(HabitCreationStatus Status, HabitResponse? Habit = null);

internal interface IHabitRepository
{
    Task<int?> InitialReviewTargetAsync(Guid habitId, CancellationToken ct);
    Task<Habit?> FindAsync(Guid accountId, Guid habitId, CancellationToken ct);
    Task<HabitCreationStatus> TryCreateAsync(Habit habit, CheckInPlan plan, CancellationToken ct);
    Task<HabitResponse[]> ListAsync(Guid accountId, CancellationToken ct);
}

internal sealed class HabitService(IHabitRepository repository)
{
    public Task<HabitResponse[]> ListAsync(Guid accountId, CancellationToken ct) =>
        repository.ListAsync(accountId, ct);

    public async Task<HabitCreationResult> CreateAsync(Guid accountId, string? rawName, Guid? requestId, CancellationToken ct, int? weeklyReviewTarget = null)
    {
        if (weeklyReviewTarget is <= 0) return new(HabitCreationStatus.InvalidReviewTarget);
        var name = rawName?.Trim();
        if (name is null || name.EnumerateRunes().Count() is < 2 or > Habit.NameMaxLength || name.Contains('\0'))
            return new(HabitCreationStatus.InvalidName);
        if (requestId is null || requestId == Guid.Empty)
            return new(HabitCreationStatus.InvalidRequestId);

        // The primary key reserves the same create operation across instances and retries.
        var input = new byte[32];
        accountId.TryWriteBytes(input.AsSpan(0, 16));
        requestId.Value.TryWriteBytes(input.AsSpan(16, 16));
        var habitId = new Guid(SHA256.HashData(input).AsSpan(0, 16));

        var existing = await repository.FindAsync(accountId, habitId, ct);
        if (existing is not null)
            return await ReplayAsync(existing, name, weeklyReviewTarget, ct);

        var now = DateTime.UtcNow;
        var habit = new Habit { Id = habitId, AccountId = accountId, Name = name, CreatedAtUtc = now };
        var plan = new CheckInPlan
        {
            Id = Guid.NewGuid(), HabitId = habitId, Version = 1,
            Method = weeklyReviewTarget.HasValue ? CheckInPlan.ReviewMethod : "ManualConfirmation",
            WeeklyTargetCount = weeklyReviewTarget, TargetUnit = weeklyReviewTarget.HasValue ? CheckInPlan.CountUnit : null,
            CreatedAtUtc = now
        };

        var status = await repository.TryCreateAsync(habit, plan, ct);
        if (status == HabitCreationStatus.Created)
            return new(status, new(habit.Id, habit.Name));
        if (status == HabitCreationStatus.LimitReached)
            return new(status);

        existing = await repository.FindAsync(accountId, habitId, ct);
        return existing is null ? new(HabitCreationStatus.Conflict) : await ReplayAsync(existing, name, weeklyReviewTarget, ct);
    }

    private async Task<HabitCreationResult> ReplayAsync(Habit habit, string name, int? target, CancellationToken ct) =>
        habit.Name == name && await repository.InitialReviewTargetAsync(habit.Id, ct) == target
            ? new(HabitCreationStatus.Created, new(habit.Id, habit.Name))
            : new(HabitCreationStatus.Conflict);
}
