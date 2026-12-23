using System.Data;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using HabitRaid.Api.Modules.Habits.Domain;
using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.CheckIns.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Habits.Application;

internal sealed record HabitSummary(int ActiveCount, int ActiveLimit);
internal sealed record HabitReminder(bool Enabled, string? Time);
internal sealed record UpdateHabitReminderRequest(bool? Enabled, string? Time);
internal sealed record HabitReminderResult(HabitReminder? Value, int Status = 200, string? ErrorCode = null);
internal sealed record PatchHabitRequest(JsonElement Name);
internal sealed record HabitPlanReference(Guid Id, int Version);
internal sealed record HabitDetail(Guid Id, string Name, string Status, HabitPlanReference? CurrentPlan);
internal sealed record HabitManagementResult(HabitDetail? Value, int Status = 200, string? ErrorCode = null);

internal sealed class HabitManagementService(HabitRaidDbContext db, TimeProvider clock)
{
    internal async Task<HabitSummary> SummaryAsync(Guid accountId, CancellationToken ct) =>
        new(await db.Habits.CountAsync(h => h.AccountId == accountId && h.Status == "Active", ct), Habit.ActiveLimit);

    internal Task<HabitReminder?> ReminderAsync(Guid accountId, Guid habitId, CancellationToken ct) =>
        db.Habits.AsNoTracking().Where(h => h.Id == habitId && h.AccountId == accountId && h.Status != "Deleted")
            .Select(h => new HabitReminder(h.ReminderEnabled, h.ReminderTime)).SingleOrDefaultAsync(ct);

    internal async Task<HabitReminderResult> UpdateReminderAsync(Guid accountId, Guid habitId,
        UpdateHabitReminderRequest input, CancellationToken ct)
    {
        if (input.Enabled is null || (input.Enabled == true && input.Time is null) ||
            (input.Time is not null && !Regex.IsMatch(input.Time, @"\A([01][0-9]|2[0-3]):[0-5][0-9]\z")))
            return new(null, 400, "invalid_habit_reminder");
        await using var transaction = await db.Database.BeginTransactionAsync(ct);
        var habit = await LockAsync(accountId, habitId, ct);
        if (habit is null) return new(null, 404, "habit_not_found");
        if (input.Enabled == true && habit.Status != "Active")
            return new(null, 409, "habit_inactive");
        habit.ReminderEnabled = input.Enabled.Value;
        habit.ReminderTime = input.Time;
        await db.SaveChangesAsync(ct);
        await transaction.CommitAsync(ct);
        return new(new(habit.ReminderEnabled, habit.ReminderTime));
    }

    internal async Task<HabitDetail?> DetailAsync(Guid accountId, Guid habitId, CancellationToken ct)
    {
        await using var transaction = await db.Database.BeginTransactionAsync(IsolationLevel.RepeatableRead, ct);
        var habit = await db.Habits.AsNoTracking().SingleOrDefaultAsync(h => h.Id == habitId && h.AccountId == accountId && h.Status != "Deleted", ct);
        var detail = habit is null ? null : await DetailAsync(habit, ct);
        await transaction.CommitAsync(ct);
        return detail;
    }

    internal Task<HabitResponse[]> ArchivedAsync(Guid accountId, CancellationToken ct) =>
        db.Habits.AsNoTracking().Where(h => h.AccountId == accountId && h.Status == "Archived")
            .OrderBy(h => h.CreatedAtUtc).ThenBy(h => h.Id)
            .Select(h => new HabitResponse(h.Id, h.Name)).ToArrayAsync(ct);

    internal async Task<HabitManagementResult> UpdateAsync(Guid accountId, Guid habitId,
        PatchHabitRequest input, CancellationToken ct)
    {
        if (input.Name.ValueKind == JsonValueKind.Undefined) return Error(400, "invalid_habit_update");
        if (input.Name.ValueKind != JsonValueKind.String) return Error(400, "invalid_habit_name");
        var name = input.Name.GetString()!.Trim();
        if (name.EnumerateRunes().Count() is < 2 or > Habit.NameMaxLength || name.Contains('\0'))
            return Error(400, "invalid_habit_name");
        await using var transaction = await db.Database.BeginTransactionAsync(ct);
        var habit = await LockAsync(accountId, habitId, ct);
        if (habit is null) return Error(404, "habit_not_found");
        habit.Name = name;
        await db.SaveChangesAsync(ct);
        var result = await DetailAsync(habit, ct);
        await transaction.CommitAsync(ct);
        return new(result);
    }

    internal async Task<HabitManagementResult> SetArchivedAsync(Guid accountId, Guid habitId, bool archived, CancellationToken ct)
    {
        await using var transaction = await db.Database.BeginTransactionAsync(ct);
        var habit = await LockAsync(accountId, habitId, ct);
        if (habit is null) return Error(404, "habit_not_found");
        if (!archived && habit.Status != "Active" &&
            await db.Habits.CountAsync(h => h.AccountId == accountId && h.Status == "Active", ct) >= Habit.ActiveLimit)
            return Error(409, "active_habit_limit_reached");
        var state = archived ? "Archived" : "Active";
        if (habit.Status != state)
            await RecordAvailabilityAsync(accountId, habitId, !archived, ct);
        habit.SetArchived(archived);
        await db.SaveChangesAsync(ct);
        if (archived)
        {
            // Expire unfinished timers so archived time cannot be counted after recovery.
            await db.CheckInTimers.Where(t => t.HabitId == habitId &&
                    (t.Status == TimerStatus.Running || t.Status == TimerStatus.Paused))
                .ExecuteUpdateAsync(s => s.SetProperty(t => t.Status, TimerStatus.Expired)
                    .SetProperty(t => t.RunningSinceUtc, (DateTime?)null)
                    .SetProperty(t => t.StateVersion, t => t.StateVersion + 1), ct);
        }
        var result = await DetailAsync(habit, ct);
        await transaction.CommitAsync(ct);
        return new(result);
    }

    internal async Task<HabitManagementResult> DeleteAsync(Guid accountId, Guid habitId, bool confirmed, CancellationToken ct)
    {
        if (!confirmed) return Error(400, "habit_delete_confirmation_required");
        await using var transaction = await db.Database.BeginTransactionAsync(ct);
        var habit = await LockAsync(accountId, habitId, ct);
        if (habit is null) return Error(404, "habit_not_found");
        var today = CheckInCalendar.DateAt(clock.GetUtcNow().UtcDateTime);
        var currentWeekStart = CheckInCalendar.StartUtc(CheckInRules.WeekOf(today).Start);
        var hasHistory = await db.DailyCheckIns.AnyAsync(r => r.HabitId == habitId, ct) ||
            await db.ReviewSubmissions.AnyAsync(r => r.HabitId == habitId, ct) ||
            await db.CheckInPlans.AnyAsync(p => p.HabitId == habitId && p.CreatedAtUtc < currentWeekStart &&
                (p.WeeklyTargetDays != null || p.WeeklyTargetCount != null), ct);
        // A model request happens outside the DB transaction. Keep its task until it completes.
        if (await db.AgentTasks.AnyAsync(t => t.HabitId == habitId && t.Status == "Running", ct))
            return Error(409, "habit_generation_in_progress");
        await RecordAvailabilityAsync(accountId, habitId, false, ct);
        await db.SaveChangesAsync(ct);
        await db.CheckInTimers.Where(t => t.HabitId == habitId &&
            !db.DailyCheckIns.Any(r => r.TimerId == t.Id)).ExecuteDeleteAsync(ct);
        await db.AgentTasks.Where(t => t.HabitId == habitId).ExecuteDeleteAsync(ct);
        await db.AgentDrafts.Where(d => d.HabitId == habitId).ExecuteDeleteAsync(ct);
        if (hasHistory)
        {
            // Keep the plans needed by past reports, including completed weeks with zero progress.
            habit.Delete();
            await db.CountIncrements.Where(x => x.HabitId == habitId).ExecuteDeleteAsync(ct);
            await db.SaveChangesAsync(ct);
            await transaction.CommitAsync(ct);
            return new(null, 204);
        }
        await db.CheckInPlans.Where(p => p.HabitId == habitId).ExecuteDeleteAsync(ct);
        var legacySchedules = await db.Database.SqlQuery<bool>($"""
            SELECT to_regclass('public."HabitSchedules"') IS NOT NULL AS "Value"
            """).SingleAsync(ct);
        if (legacySchedules)
            await db.Database.ExecuteSqlInterpolatedAsync($"""DELETE FROM "HabitSchedules" WHERE "HabitId" = {habitId}""", ct);
        await db.Habits.Where(h => h.Id == habitId).ExecuteDeleteAsync(ct);
        await transaction.CommitAsync(ct);
        return new(null, 204);
    }

    // Under the habit lock, preserve history even when an uncompleted habit is deleted.
    private async Task RecordAvailabilityAsync(Guid accountId, Guid habitId, bool active, CancellationToken ct)
    {
        var plan = active ? await db.CheckInPlans.AsNoTracking().Where(p => p.HabitId == habitId)
            .OrderByDescending(p => p.Version).FirstOrDefaultAsync(ct) : null;
        db.HabitTargetRevisions.Add(new HabitTargetRevision
        {
            AccountId = accountId, HabitId = habitId, EffectiveAtUtc = clock.GetUtcNow().UtcDateTime,
            PlanVersion = plan?.WeeklyTargetDays is null ? null : plan.Version,
            WeeklyTargetDays = plan?.WeeklyTargetDays
        });
    }

    private async Task<Habit?> LockAsync(Guid accountId, Guid habitId, CancellationToken ct)
    {
        // Serialize count changes; NO KEY UPDATE remains compatible with check-in KEY SHARE.
        var id = await db.Database.SqlQuery<Guid>($"""
            SELECT "Id" AS "Value" FROM "Accounts" WHERE "Id" = {accountId} FOR NO KEY UPDATE
            """).SingleOrDefaultAsync(ct);
        if (id == Guid.Empty) return null;
        return (await db.Habits.FromSqlInterpolated($"""
            SELECT * FROM "Habits" WHERE "Id" = {habitId} AND "AccountId" = {accountId} AND "Status" <> 'Deleted' FOR UPDATE
            """).ToArrayAsync(ct)).SingleOrDefault();
    }

    private async Task<HabitDetail> DetailAsync(Habit habit, CancellationToken ct)
    {
        var now = clock.GetUtcNow().UtcDateTime;
        var plan = await db.CheckInPlans.AsNoTracking().Where(p => p.HabitId == habit.Id && p.CreatedAtUtc <= now)
            .OrderByDescending(p => p.Version).Select(p => new HabitPlanReference(p.Id, p.Version)).FirstOrDefaultAsync(ct);
        return new(habit.Id, habit.Name, habit.Status, plan);
    }

    private static HabitManagementResult Error(int status, string code) => new(null, status, code);
}
