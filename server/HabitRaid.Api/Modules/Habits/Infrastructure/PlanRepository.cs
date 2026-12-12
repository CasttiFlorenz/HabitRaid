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
                db.Habits.Any(habit => habit.Id == habitId && habit.AccountId == accountId))
            .OrderByDescending(plan => plan.Version)
            .FirstOrDefaultAsync(cancellationToken);

    public async Task<(CheckInPlan? Plan, string? Error)> SaveAsync(Guid accountId, Guid habitId,
        SavePlanRequest input, CancellationToken cancellationToken)
    {
        await using var transaction = await db.Database.BeginTransactionAsync(cancellationToken);
        var locked = await db.Database.SqlQuery<Guid>($"""
            SELECT "Id" FROM "Habits" WHERE "Id" = {habitId} AND "AccountId" = {accountId} FOR UPDATE
            """).ToListAsync(cancellationToken);
        if (locked.Count == 0)
            return (null, "plan_not_found");

        var plans = db.CheckInPlans.AsNoTracking().Where(plan => plan.HabitId == habitId);
        var method = input.Method == "count" ? "Count" : "Timer";
        var unit = method == "Count" ? input.Unit?.Trim() : null;
        var replay = await plans.SingleOrDefaultAsync(plan => plan.RequestId == input.RequestId, cancellationToken);
        if (replay is not null)
            return replay.Version == input.ExpectedVersion + 1 && replay.Method == method &&
                replay.WeeklyTargetDays == input.WeeklyTargetDays && replay.TargetCount == input.TargetCount &&
                replay.TargetDurationSeconds == input.TargetDurationSeconds && replay.TargetUnit == unit
                ? (replay, null) : (null, "plan_request_conflict");

        var current = await plans.OrderByDescending(plan => plan.Version).FirstOrDefaultAsync(cancellationToken);
        if (current is null)
            return (null, "plan_not_found");
        if (current.Version != input.ExpectedVersion)
            return (null, "plan_version_conflict");

        var utcNow = clock.GetUtcNow().UtcDateTime;
        // PostgreSQL timestamps round-trip to microsecond precision.
        var effectiveAt = utcNow.AddTicks(-(utcNow.Ticks % 10));
        var replacement = new CheckInPlan
        {
            Id = Guid.NewGuid(),
            HabitId = habitId,
            Version = current.Version + 1,
            Method = method,
            WeeklyTargetDays = input.WeeklyTargetDays,
            TargetCount = input.TargetCount,
            TargetDurationSeconds = input.TargetDurationSeconds,
            TargetUnit = unit,
            RequestId = input.RequestId,
            CreatedAtUtc = effectiveAt
        };
        db.CheckInPlans.Add(replacement);
        await db.SaveChangesAsync(cancellationToken);
        await transaction.CommitAsync(cancellationToken);
        return (replacement, null);
    }
}
