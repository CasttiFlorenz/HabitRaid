using System.Data;
using System.Text;
using System.Text.Json;
using HabitRaid.Api.Modules.Habits.Domain;
using HabitRaid.Api.Modules.CheckIns.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Habits.Application;

internal sealed record PatchHabitRequest(JsonElement Name, JsonElement Visibility);
internal sealed record HabitPlanReference(Guid Id, int Version);
internal sealed record HabitDetail(Guid Id, string Name, string Status, string Visibility, HabitPlanReference? CurrentPlan);
internal sealed record HabitManagementResult(HabitDetail? Value, int Status = 200, string? ErrorCode = null);

internal sealed class HabitManagementService(HabitRaidDbContext db, TimeProvider clock)
{
    internal async Task<HabitDetail?> DetailAsync(Guid accountId, Guid habitId, CancellationToken ct)
    {
        await using var transaction = await db.Database.BeginTransactionAsync(IsolationLevel.RepeatableRead, ct);
        var habit = await db.Habits.AsNoTracking().SingleOrDefaultAsync(h => h.Id == habitId && h.AccountId == accountId, ct);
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
        var hasName = input.Name.ValueKind != JsonValueKind.Undefined;
        var hasVisibility = input.Visibility.ValueKind != JsonValueKind.Undefined;
        if (!hasName && !hasVisibility) return Error(400, "invalid_habit_update");
        string? name = null;
        string? visibility = null;
        if (hasName)
        {
            if (input.Name.ValueKind != JsonValueKind.String) return Error(400, "invalid_habit_name");
            name = input.Name.GetString()!.Trim();
            if (name.EnumerateRunes().Count() is < 2 or > 30 || name.Contains('\0'))
                return Error(400, "invalid_habit_name");
        }
        if (hasVisibility)
        {
            visibility = input.Visibility.ValueKind == JsonValueKind.String ? input.Visibility.GetString() switch
            {
                "private" => "Private", "summary" => "Summary", "detail" => "Detail", _ => null
            } : null;
            if (visibility is null) return Error(400, "invalid_habit_visibility");
        }
        await using var transaction = await db.Database.BeginTransactionAsync(ct);
        var habit = await LockAsync(accountId, habitId, ct);
        if (habit is null) return Error(404, "habit_not_found");
        habit.Name = name ?? habit.Name;
        habit.Visibility = visibility ?? habit.Visibility;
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
        var state = archived ? "Archived" : "Active";
        await db.Habits.Where(h => h.Id == habitId).ExecuteUpdateAsync(s => s.SetProperty(h => h.Status, state), ct);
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
        return new(result with { Status = state });
    }

    internal async Task<HabitManagementResult> DeleteAsync(Guid accountId, Guid habitId, bool confirmed, CancellationToken ct)
    {
        if (!confirmed) return Error(400, "habit_delete_confirmation_required");
        await using var transaction = await db.Database.BeginTransactionAsync(ct);
        if (await LockAsync(accountId, habitId, ct) is null) return Error(404, "habit_not_found");
        if (await db.DailyCheckIns.AnyAsync(r => r.HabitId == habitId, ct))
            return Error(409, "habit_has_history");
        // A model request happens outside the DB transaction. Keep its task until it completes.
        if (await db.AgentTasks.AnyAsync(t => t.HabitId == habitId && t.Status == "Running", ct))
            return Error(409, "habit_generation_in_progress");
        await db.CheckInTimers.Where(t => t.HabitId == habitId).ExecuteDeleteAsync(ct);
        await db.AgentTasks.Where(t => t.HabitId == habitId).ExecuteDeleteAsync(ct);
        await db.AgentDrafts.Where(d => d.HabitId == habitId).ExecuteDeleteAsync(ct);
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

    private async Task<Habit?> LockAsync(Guid accountId, Guid habitId, CancellationToken ct)
    {
        // Same account -> habit order as check-in posting and account purge.
        var id = await db.Database.SqlQuery<Guid>($"""
            SELECT "Id" AS "Value" FROM "Accounts" WHERE "Id" = {accountId} FOR KEY SHARE
            """).SingleOrDefaultAsync(ct);
        if (id == Guid.Empty) return null;
        return (await db.Habits.FromSqlInterpolated($"""
            SELECT * FROM "Habits" WHERE "Id" = {habitId} AND "AccountId" = {accountId} FOR UPDATE
            """).ToArrayAsync(ct)).SingleOrDefault();
    }

    private async Task<HabitDetail> DetailAsync(Habit habit, CancellationToken ct)
    {
        var now = clock.GetUtcNow().UtcDateTime;
        var plan = await db.CheckInPlans.AsNoTracking().Where(p => p.HabitId == habit.Id && p.CreatedAtUtc <= now)
            .OrderByDescending(p => p.Version).Select(p => new HabitPlanReference(p.Id, p.Version)).FirstOrDefaultAsync(ct);
        return new(habit.Id, habit.Name, habit.Status, habit.Visibility.ToLowerInvariant(), plan);
    }

    private static HabitManagementResult Error(int status, string code) => new(null, status, code);
}
