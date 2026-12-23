using System.Text.Json;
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
        if (input.Increment && (input.Count != 1 || input.TimerId.HasValue || unit is not null))
            return Reject(400, "invalid_count_input");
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

        var step = await db.CountIncrements.AsNoTracking().SingleOrDefaultAsync(
            x => x.AccountId == accountId && x.RequestId == input.RequestId, ct);
        if (step is not null)
            return input.Increment && step.HabitId == habitId && step.PlanVersion == input.PlanVersion
                ? CheckInResult<CheckInResponse>.Ok(JsonSerializer.Deserialize<CheckInResponse>(step.ResponseJson)!)
                : Reject(409, "check_in_request_conflict");
        var previous = await db.DailyCheckIns.AsNoTracking().SingleOrDefaultAsync(
            record => record.AccountId == accountId && record.RequestId == input.RequestId, ct);
        if (previous is not null)
        {
            if (input.Increment || previous.HabitId != habitId || previous.PlanVersion != input.PlanVersion ||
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
            actual = input.Increment ? 1 + (await OpenCounts(habitId, plan.Version, date)
                .Select(x => (int?)x.ActualValue).MaxAsync(ct) ?? 0) : input.Count!.Value;
            target = plan.TargetCount.Value;
        }

        if (actual < target && !input.Increment)
            return new(null, 422, new("check_in_target_not_met", actual, target,
                CheckInRules.CompletionRatio(actual, target)));

        var (start, endExclusive) = CheckInRules.WeekOf(date);
        var achievedDays = await db.DailyCheckIns.CountAsync(record =>
            record.HabitId == habitId && record.Status == "Valid" &&
            record.CheckInDate >= start && record.CheckInDate < endExclusive, ct);
        if (actual < target)
        {
            var progress = new CheckInResponse(Guid.NewGuid(), habitId, plan.Version, date, now,
                "InProgress", plan.Method, actual, target, unit, null, CheckInRules.CompletionRatio(actual, target),
                new(start, endExclusive, plan.WeeklyTargetDays.Value, achievedDays,
                    achievedDays >= plan.WeeklyTargetDays.Value), 0, (await BalanceAsync(accountId, ct)).Balance,
                CheckInRules.RuleVersion);
            RememberIncrement(accountId, input.RequestId, progress);
            await db.SaveChangesAsync(ct);
            await transaction.CommitAsync(ct);
            return CheckInResult<CheckInResponse>.Ok(progress, 201);
        }
        achievedDays++;
        var points = CheckInRules.PointsFor(plan.Method);

        var balance = await CreditAsync(accountId, points, ct);
        var checkIn = new DailyCheckIn
        {
            Id = Guid.NewGuid(), AccountId = accountId, HabitId = habitId, HabitName = habit.Name, PlanVersion = plan.Version,
            RequestId = input.RequestId, CheckInDate = date, SubmittedAtUtc = now,
            Method = plan.Method, ActualValue = actual, TargetValue = target, Unit = unit, TimerId = timer?.Id,
            WeeklyTargetDays = plan.WeeklyTargetDays.Value, AchievedDaysAfterSubmit = achievedDays,
            BalanceAfterSubmit = balance, PointsAwarded = points, RuleVersion = CheckInRules.RuleVersion
        };
        db.DailyCheckIns.Add(checkIn);
        // Close the completed series without changing any replay snapshots.
        if (plan.Method == "Count")
            await OpenCounts(habitId, plan.Version, date).ExecuteUpdateAsync(
                update => update.SetProperty(x => x.Open, false), ct);
        if (input.Increment) RememberIncrement(accountId, input.RequestId, ToResponse(checkIn, checkIn.Status));
        AddCredit(checkIn, now);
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
            checkIn.PointsAwarded, checkIn.BalanceAfterSubmit, checkIn.RuleVersion);
    }

    private DateTime UtcNow()
    {
        var now = clock.GetUtcNow().UtcDateTime;
        return now.AddTicks(-(now.Ticks % TimeSpan.TicksPerMicrosecond));
    }

    private async Task<Habit?> LockHabitAsync(Guid accountId, Guid habitId, CancellationToken ct)
    {
        // Serialize request IDs across the partial and completed tables before locking the habit.
        var account = await db.Database.SqlQuery<Guid>($"""
            SELECT "Id" AS "Value" FROM "Accounts" WHERE "Id" = {accountId} FOR NO KEY UPDATE
            """).SingleOrDefaultAsync(ct);
        if (account == Guid.Empty)
            return null;

        // Plan edits acquire the habit lock too.
        return await db.Habits.FromSqlInterpolated($"""
            SELECT * FROM "Habits" WHERE "Id" = {habitId} AND "AccountId" = {accountId} AND "Status" <> 'Deleted' FOR UPDATE
            """).AsNoTracking().SingleOrDefaultAsync(ct);
    }

    private IQueryable<CountIncrement> OpenCounts(Guid habitId, int version, DateOnly date) =>
        db.CountIncrements.Where(x => x.HabitId == habitId && x.PlanVersion == version &&
            x.CheckInDate == date && x.Open);

    private void RememberIncrement(Guid accountId, Guid requestId, CheckInResponse response) =>
        db.CountIncrements.Add(new CountIncrement
        {
            AccountId = accountId, RequestId = requestId, HabitId = response.HabitId,
            PlanVersion = response.PlanVersion, CheckInDate = response.CheckInDate,
            ActualValue = response.ActualValue, Open = response.Status == "InProgress",
            ResponseJson = JsonSerializer.Serialize(response)
        });

    private Task<CheckInPlan?> CurrentPlanAsync(Guid habitId, DateTime now, CancellationToken ct) =>
        db.CheckInPlans.AsNoTracking().Where(plan => plan.HabitId == habitId && plan.CreatedAtUtc <= now)
            .OrderByDescending(plan => plan.Version).FirstOrDefaultAsync(ct);

    private async Task<long> CreditAsync(Guid accountId, int points, CancellationToken ct)
    {
        // Increment the balance inside the same transaction and serialize postings for this account.
        await db.Database.ExecuteSqlInterpolatedAsync($"""
            INSERT INTO "ActionPointAccounts" ("AccountId", "Balance") VALUES ({accountId}, {points})
            ON CONFLICT ("AccountId") DO UPDATE
            SET "Balance" = "ActionPointAccounts"."Balance" + EXCLUDED."Balance"
            """, ct);
        var balance = await db.ActionPointAccounts.Where(value => value.AccountId == accountId)
            .Select(value => value.Balance).SingleAsync(ct);

        return balance;
    }

    private void AddCredit(DailyCheckIn checkIn, DateTime now)
    {
        db.ActionPointLedgerEntries.Add(new()
        {
            Id = Guid.NewGuid(), AccountId = checkIn.AccountId, CheckInId = checkIn.Id, Direction = "Credit",
            Amount = checkIn.PointsAwarded, RuleVersion = CheckInRules.RuleVersion, Reason = "CheckInCompleted", PostedAtUtc = now
        });
    }
}
