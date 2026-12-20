using HabitRaid.Api.Modules.CheckIns.Domain;
using HabitRaid.Api.Modules.Habits.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;
using Npgsql;

namespace HabitRaid.Api.Modules.CheckIns.Application;

internal sealed partial class CheckInService(HabitRaidDbContext db, TimeProvider clock)
{
    internal async Task<CheckInResult<CheckInResponse>> SubmitAsync(Guid accountId, Guid habitId,
        SubmitCheckInRequest input, CancellationToken ct)
    {
        if (input.RequestId == Guid.Empty || input.PlanVersion < 1)
            return Reject(400, "invalid_check_in_request");
        var unit = input.Unit?.Trim();
        if (input.TimerId.HasValue)
        {
            if (input.TimerId == Guid.Empty || input.Count.HasValue || unit is not null)
                return Reject(400, "invalid_timer_input");
        }
        else if (!CheckInRules.IsCountInputValid(input.Count, unit))
        {
            return Reject(400, "invalid_count_input");
        }

        await using var transaction = await db.Database.BeginTransactionAsync(ct);
        var habit = await LockHabitAsync(accountId, habitId, ct);
        if (habit is null)
            return Reject(404, "habit_not_found");

        var previous = await db.DailyCheckIns.AsNoTracking().SingleOrDefaultAsync(
            record => record.AccountId == accountId && record.RequestId == input.RequestId, ct);
        if (previous is not null)
        {
            if (previous.HabitId != habitId || previous.PlanVersion != input.PlanVersion ||
                previous.TimerId != input.TimerId ||
                (input.TimerId is null && (previous.ActualValue != input.Count ||
                    (unit is not null && previous.Unit != unit))))
                return Reject(409, "check_in_request_conflict");
            return CheckInResult<CheckInResponse>.Ok(ToResponse(previous, "Valid"));
        }

        var now = UtcNow();
        var plan = await CurrentPlanAsync(habitId, now, ct);
        if (habit.Status != "Active" || plan is not { WeeklyTargetDays: not null })
            return Reject(409, "check_in_unavailable");
        if (plan.Version != input.PlanVersion)
            return Reject(409, "plan_version_conflict");
        var date = CheckInCalendar.DateAt(now);
        if (await db.DailyCheckIns.AnyAsync(
            record => record.HabitId == habitId && record.CheckInDate == date && record.Status == "Valid", ct))
            return Reject(409, "daily_check_in_exists");

        CheckInTimer? timer = null;
        int actual;
        int target;
        if (input.TimerId is { } timerId)
        {
            if (plan.Method != "Timer" || plan.TargetDurationSeconds is not > 0)
                return Reject(409, "check_in_method_conflict");
            timer = await db.CheckInTimers.SingleOrDefaultAsync(value =>
                value.Id == timerId && value.HabitId == habitId && value.AccountId == accountId, ct);
            if (timer is null)
                return Reject(404, "timer_not_found");
            if (timer.PlanVersion != plan.Version || !IsUsable(timer, now))
                return Reject(409, "timer_unavailable");
            actual = (int)(CheckInRules.TimerTicks(timer, now) / TimeSpan.TicksPerSecond);
            target = plan.TargetDurationSeconds.Value;
        }
        else
        {
            if (plan.Method != "Count" || plan.TargetCount is not > 0)
                return Reject(409, "check_in_method_conflict");
            // Only older clients supply a unit. Keep the plan's value for historical reads.
            unit ??= plan.TargetUnit;
            if (!string.Equals(unit, plan.TargetUnit, StringComparison.Ordinal))
                return Reject(400, "check_in_unit_mismatch");
            actual = input.Count!.Value;
            target = plan.TargetCount.Value;
        }

        if (actual < target)
            return new(null, 422, new("check_in_target_not_met", actual, target,
                CheckInRules.CompletionRatio(actual, target)));

        var (start, endExclusive) = CheckInRules.WeekOf(date);
        var achievedDays = 1 + await db.DailyCheckIns.CountAsync(record =>
            record.HabitId == habitId && record.Status == "Valid" &&
            record.CheckInDate >= start && record.CheckInDate < endExclusive, ct);
        var points = CheckInRules.PointsFor(plan.Method);

        // Increment the balance inside the same transaction and serialize postings for this account.
        await db.Database.ExecuteSqlInterpolatedAsync($"""
            INSERT INTO "ActionPointAccounts" ("AccountId", "Balance") VALUES ({accountId}, {points})
            ON CONFLICT ("AccountId") DO UPDATE
            SET "Balance" = "ActionPointAccounts"."Balance" + EXCLUDED."Balance"
            """, ct);
        var balance = await db.ActionPointAccounts.Where(value => value.AccountId == accountId)
            .Select(value => value.Balance).SingleAsync(ct);

        var checkIn = new DailyCheckIn
        {
            Id = Guid.NewGuid(), AccountId = accountId, HabitId = habitId, PlanVersion = plan.Version,
            RequestId = input.RequestId, CheckInDate = date, SubmittedAtUtc = now, Visibility = habit.Visibility,
            Method = plan.Method, ActualValue = actual, TargetValue = target, Unit = unit, TimerId = timer?.Id,
            WeeklyTargetDays = plan.WeeklyTargetDays.Value, AchievedDaysAfterSubmit = achievedDays,
            BalanceAfterSubmit = balance, PointsAwarded = points, RuleVersion = CheckInRules.RuleVersion
        };
        db.DailyCheckIns.Add(checkIn);
        db.ActionPointLedgerEntries.Add(new()
        {
            Id = Guid.NewGuid(), AccountId = accountId, CheckInId = checkIn.Id, Direction = "Credit",
            Amount = points, RuleVersion = CheckInRules.RuleVersion, Reason = "CheckInCompleted", PostedAtUtc = now
        });
        if (timer is not null)
        {
            timer.AccumulatedTicks = CheckInRules.TimerTicks(timer, now);
            timer.RunningSinceUtc = null;
            timer.Status = TimerStatus.Completed;
            timer.StateVersion++;
        }

        try
        {
            await db.SaveChangesAsync(ct);
            await transaction.CommitAsync(ct);
        }
        catch (DbUpdateException error) when (error.InnerException is PostgresException
            { SqlState: PostgresErrorCodes.UniqueViolation, ConstraintName: "IX_DailyCheckIns_AccountId_RequestId" })
        {
            await transaction.RollbackAsync(ct);
            return Reject(409, "check_in_request_conflict");
        }
        return CheckInResult<CheckInResponse>.Ok(ToResponse(checkIn, checkIn.Status), 201);
    }

    private static CheckInResult<CheckInResponse> Reject(int status, string code) =>
        CheckInResult<CheckInResponse>.Reject(status, code);

    private static CheckInResponse ToResponse(DailyCheckIn checkIn, string status)
    {
        var (start, endExclusive) = CheckInRules.WeekOf(checkIn.CheckInDate);
        return new(checkIn.Id, checkIn.HabitId, checkIn.PlanVersion, checkIn.CheckInDate, checkIn.SubmittedAtUtc,
            status, checkIn.Method, checkIn.ActualValue, checkIn.TargetValue, checkIn.Unit, checkIn.TimerId,
            CheckInRules.CompletionRatio(checkIn.ActualValue, checkIn.TargetValue),
            new(start, endExclusive, checkIn.WeeklyTargetDays, checkIn.AchievedDaysAfterSubmit,
                checkIn.AchievedDaysAfterSubmit >= checkIn.WeeklyTargetDays),
            checkIn.PointsAwarded, checkIn.BalanceAfterSubmit, checkIn.RuleVersion, checkIn.Visibility.ToLowerInvariant());
    }

    private DateTime UtcNow()
    {
        var now = clock.GetUtcNow().UtcDateTime;
        return now.AddTicks(-(now.Ticks % TimeSpan.TicksPerMicrosecond));
    }

    private async Task<Habit?> LockHabitAsync(Guid accountId, Guid habitId, CancellationToken ct)
    {
        // Lock account before habit, in the same order as account deletion.
        var account = await db.Database.SqlQuery<Guid>($"""
            SELECT "Id" AS "Value" FROM "Accounts" WHERE "Id" = {accountId} FOR KEY SHARE
            """).SingleOrDefaultAsync(ct);
        if (account == Guid.Empty)
            return null;

        // Plan edits acquire the habit lock too.
        return await db.Habits.FromSqlInterpolated($"""
            SELECT * FROM "Habits" WHERE "Id" = {habitId} AND "AccountId" = {accountId} FOR UPDATE
            """).AsNoTracking().SingleOrDefaultAsync(ct);
    }

    private Task<CheckInPlan?> CurrentPlanAsync(Guid habitId, DateTime now, CancellationToken ct) =>
        db.CheckInPlans.AsNoTracking().Where(plan => plan.HabitId == habitId && plan.CreatedAtUtc <= now)
            .OrderByDescending(plan => plan.Version).FirstOrDefaultAsync(ct);
}
