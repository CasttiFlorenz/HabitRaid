using HabitRaid.Api.Modules.CheckIns.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.CheckIns.Application;

internal sealed partial class CheckInService
{
    internal async Task<CheckInResult<TimerResponse>> StartTimerAsync(Guid accountId, Guid habitId,
        StartTimerRequest input, CancellationToken ct)
    {
        if (input.RequestId == Guid.Empty || input.PlanVersion < 1)
            return TimerReject(400, "invalid_timer_request");
        await using var transaction = await db.Database.BeginTransactionAsync(ct);
        var habit = await LockHabitAsync(accountId, habitId, ct);
        if (habit is null)
            return TimerReject(404, "habit_not_found");

        var now = UtcNow();
        var previous = await db.CheckInTimers.AsNoTracking().SingleOrDefaultAsync(
            timer => timer.HabitId == habitId && timer.StartRequestId == input.RequestId, ct);
        if (previous is not null)
            return previous.PlanVersion == input.PlanVersion
                ? CheckInResult<TimerResponse>.Ok(ToTimerResponse(previous, now))
                : TimerReject(409, "timer_request_conflict");

        var plan = await CurrentPlanAsync(habitId, now, ct);
        if (habit.Status != "Active" || plan is not { WeeklyTargetDays: not null, Method: "Timer", TargetDurationSeconds: > 0 })
            return TimerReject(409, "timer_unavailable");
        if (plan.Version != input.PlanVersion)
            return TimerReject(409, "plan_version_conflict");
        if (await db.DailyCheckIns.AnyAsync(record => record.HabitId == habitId &&
            record.CheckInDate == CheckInCalendar.DateAt(now) && record.Status == "Valid", ct))
            return TimerReject(409, "daily_check_in_exists");

        var active = await ActiveTimers(habitId).SingleOrDefaultAsync(ct);
        if (active is not null)
        {
            if (active.PlanVersion == plan.Version && IsUsable(active, now))
                return TimerReject(409, "active_timer_exists");
            active.AccumulatedTicks = CheckInRules.TimerTicks(active, now);
            active.RunningSinceUtc = null;
            active.Status = TimerStatus.Expired;
            active.StateVersion++;
            // Release the partial unique index slot before inserting the replacement.
            await db.SaveChangesAsync(ct);
        }

        var timer = new CheckInTimer
        {
            Id = Guid.NewGuid(), AccountId = accountId, HabitId = habitId, PlanVersion = plan.Version,
            StartRequestId = input.RequestId, StartedAtUtc = now, RunningSinceUtc = now
        };
        db.CheckInTimers.Add(timer);
        await db.SaveChangesAsync(ct);
        await transaction.CommitAsync(ct);
        return CheckInResult<TimerResponse>.Ok(ToTimerResponse(timer, now), 201);
    }

    internal async Task<CheckInResult<TimerResponse>> CurrentTimerAsync(Guid accountId, Guid habitId,
        CancellationToken ct)
    {
        var timer = await ActiveTimers(habitId).AsNoTracking()
            .SingleOrDefaultAsync(value => value.AccountId == accountId, ct);
        var now = UtcNow();
        if (timer is null || !IsUsable(timer, now))
            return TimerReject(404, "timer_not_found");
        var plan = await CurrentPlanAsync(habitId, now, ct);
        return plan?.Version == timer.PlanVersion
            ? CheckInResult<TimerResponse>.Ok(ToTimerResponse(timer, now))
            : TimerReject(404, "timer_not_found");
    }

    internal async Task<CheckInResult<TimerResponse>> ChangeTimerAsync(Guid accountId, Guid habitId, Guid timerId,
        ChangeTimerRequest input, CancellationToken ct)
    {
        if (input.Action is not ("pause" or "resume") || input.StateVersion < 1)
            return TimerReject(400, "invalid_timer_transition");
        await using var transaction = await db.Database.BeginTransactionAsync(ct);
        var habit = await LockHabitAsync(accountId, habitId, ct);
        var timer = habit is null ? null : await db.CheckInTimers.SingleOrDefaultAsync(
            value => value.Id == timerId && value.HabitId == habitId && value.AccountId == accountId, ct);
        if (timer is null)
            return TimerReject(404, "timer_not_found");
        var now = UtcNow();
        var plan = await CurrentPlanAsync(habitId, now, ct);
        if (habit!.Status != "Active" || plan?.Version != timer.PlanVersion || !IsUsable(timer, now))
            return TimerReject(409, "timer_unavailable");
        if (input.StateVersion != timer.StateVersion || !CheckInRules.TryTransition(timer, input.Action, now))
            return TimerReject(409, "timer_state_conflict");

        await db.SaveChangesAsync(ct);
        await transaction.CommitAsync(ct);
        return CheckInResult<TimerResponse>.Ok(ToTimerResponse(timer, now));
    }

    private IQueryable<CheckInTimer> ActiveTimers(Guid habitId) =>
        db.CheckInTimers.Where(timer => timer.HabitId == habitId
            && (timer.Status == TimerStatus.Running || timer.Status == TimerStatus.Paused));

    private static bool IsUsable(CheckInTimer timer, DateTime now) =>
        timer.Status is TimerStatus.Running or TimerStatus.Paused &&
        now < timer.StartedAtUtc + CheckInRules.TimerLifetime;

    private static CheckInResult<TimerResponse> TimerReject(int status, string code) =>
        CheckInResult<TimerResponse>.Reject(status, code);

    private static TimerResponse ToTimerResponse(CheckInTimer timer, DateTime now)
    {
        var expires = timer.StartedAtUtc + CheckInRules.TimerLifetime;
        var expired = now >= expires && timer.Status is TimerStatus.Running or TimerStatus.Paused;
        return new(timer.Id, timer.HabitId, timer.PlanVersion, expired ? "Expired" : timer.Status.ToString(),
            timer.StateVersion, timer.StartedAtUtc, expired ? null : timer.RunningSinceUtc,
            (int)(CheckInRules.TimerTicks(timer, expired ? expires : now) / TimeSpan.TicksPerSecond), expires);
    }
}
