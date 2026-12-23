using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.Habits.Application;
using HabitRaid.Api.Modules.Habits.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Habits.Infrastructure;

internal sealed class PlanRepository(HabitRaidDbContext db, TimeProvider clock)
{
    public Task<CheckInPlan?> FindEffectiveAsync(Guid accountId, Guid habitId, DateTime atUtc,
        CancellationToken cancellationToken) =>
        db.CheckInPlans.AsNoTracking()
            .Where(plan => plan.HabitId == habitId && plan.CreatedAtUtc <= atUtc &&
                db.Habits.Any(habit => habit.Id == habitId && habit.AccountId == accountId && habit.Status != "Deleted"))
            .OrderByDescending(plan => plan.Version)
            .FirstOrDefaultAsync(cancellationToken);

    public async Task<(CheckInPlan? Plan, string? Error)> SaveAsync(Guid accountId, Guid habitId,
        SavePlanRequest input, CancellationToken cancellationToken)
    {
        await using var transaction = await db.Database.BeginTransactionAsync(cancellationToken);
        var habit = await LockHabitAsync(accountId, habitId, cancellationToken);
        if (habit is null) return (null, "plan_not_found");
        if (habit.Status != "Active") return (null, "habit_inactive");

        var result = await AppendLockedAsync(habitId, input, allowReplay: true, cancellationToken);
        if (result.Plan is not null)
            await transaction.CommitAsync(cancellationToken);
        return result;
    }

    internal async Task<Habit?> LockHabitAsync(Guid accountId, Guid habitId, CancellationToken ct) =>
        (await db.Habits.FromSqlInterpolated($"""
            SELECT * FROM "Habits" WHERE "Id" = {habitId} AND "AccountId" = {accountId} AND "Status" <> 'Deleted' FOR UPDATE
            """).AsNoTracking().ToListAsync(ct)).SingleOrDefault();

    // Both manual writes and draft decisions hold the same habit lock until commit.
    internal async Task<(CheckInPlan? Plan, string? Error)> AppendLockedAsync(Guid habitId,
        SavePlanRequest input, bool allowReplay, CancellationToken cancellationToken)
    {
        if (db.Database.CurrentTransaction is null)
            throw new InvalidOperationException("Saving a plan requires an active transaction.");
        var plans = db.CheckInPlans.AsNoTracking().Where(plan => plan.HabitId == habitId);
        var method = input.Method switch { "review" => CheckInPlan.ReviewMethod, "count" => "Count", _ => "Timer" };
        var unit = method is "Count" or CheckInPlan.ReviewMethod ? CheckInPlan.CountUnit : null;
        var replay = await plans.SingleOrDefaultAsync(plan => plan.RequestId == input.RequestId, cancellationToken);
        if (replay is not null)
            return allowReplay && replay.Version == input.ExpectedVersion + 1 && replay.Method == method &&
                replay.WeeklyTargetCount == input.WeeklyTargetCount && replay.WeeklyTargetDays == input.WeeklyTargetDays && replay.TargetCount == input.TargetCount &&
                replay.TargetDurationSeconds == input.TargetDurationSeconds &&
                // A pre-upgrade request may replay its original, nonstandard count unit.
                (replay.TargetUnit == unit || (method == "Count" && replay.TargetUnit == input.Unit?.Trim()))
                ? (replay, null) : (null, "plan_request_conflict");

        var current = await plans.OrderByDescending(plan => plan.Version).FirstOrDefaultAsync(cancellationToken);
        if (current is null)
            return (null, "plan_not_found");
        if (current.Version != input.ExpectedVersion)
            return (null, "plan_version_conflict");

        var utcNow = clock.GetUtcNow().UtcDateTime;
        // PostgreSQL timestamps round-trip to microsecond precision.
        var effectiveAt = utcNow.AddTicks(-(utcNow.Ticks % 10));
        if (current.Method == CheckInPlan.ReviewMethod ||
            (method == CheckInPlan.ReviewMethod && current.Method != "ManualConfirmation") ||
            current.CreatedAtUtc > utcNow)
            effectiveAt = CheckInCalendar.StartUtc(CheckInRules.WeekOf(CheckInCalendar.DateAt(utcNow)).EndExclusive);
        var replacement = new CheckInPlan
        {
            Id = Guid.NewGuid(),
            HabitId = habitId,
            Version = current.Version + 1,
            Method = method,
            WeeklyTargetDays = input.WeeklyTargetDays, WeeklyTargetCount = input.WeeklyTargetCount,
            TargetCount = input.TargetCount,
            TargetDurationSeconds = input.TargetDurationSeconds,
            TargetUnit = unit,
            RequestId = input.RequestId,
            CreatedAtUtc = effectiveAt
        };
        db.CheckInPlans.Add(replacement);
        await db.SaveChangesAsync(cancellationToken);
        await db.AgentDrafts.Where(d => d.HabitId == habitId && d.Status == "PendingConfirmation" &&
                d.HabitVersion < replacement.Version)
            .ExecuteUpdateAsync(set => set.SetProperty(d => d.Status, "Superseded"), cancellationToken);
        return (replacement, null);
    }
}
