using HabitRaid.Api.Modules.Habits.Application;
using HabitRaid.Api.Modules.Habits.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;
using Npgsql;

namespace HabitRaid.Api.Modules.Habits.Infrastructure;

internal sealed class HabitRepository(HabitRaidDbContext db) : IHabitRepository
{
    public Task<int?> InitialReviewTargetAsync(Guid habitId, CancellationToken ct) =>
        db.CheckInPlans.Where(p => p.HabitId == habitId && p.Version == 1)
            .Select(p => p.WeeklyTargetCount).SingleOrDefaultAsync(ct);

    public Task<Habit?> FindAsync(Guid accountId, Guid habitId, CancellationToken ct) =>
        db.Habits.AsNoTracking().SingleOrDefaultAsync(habit => habit.AccountId == accountId && habit.Id == habitId && habit.Status != "Deleted", ct);

    public Task<HabitResponse[]> ListAsync(Guid accountId, CancellationToken ct) =>
        db.Habits.AsNoTracking().Where(habit => habit.AccountId == accountId && habit.Status == "Active")
            .OrderBy(habit => habit.CreatedAtUtc).ThenBy(habit => habit.Id)
            .Select(habit => new HabitResponse(habit.Id, habit.Name)).ToArrayAsync(ct);

    public async Task<HabitCreationStatus> TryCreateAsync(Habit habit, CheckInPlan plan, CancellationToken ct)
    {
        await using var transaction = await db.Database.BeginTransactionAsync(ct);
        // Serialize capacity changes per account before taking any habit lock.
        var account = await db.Database.SqlQuery<Guid>($"""
            SELECT "Id" AS "Value" FROM "Accounts" WHERE "Id" = {habit.AccountId} FOR NO KEY UPDATE
            """).SingleOrDefaultAsync(ct);
        if (account == Guid.Empty || await db.Habits.AnyAsync(h => h.Id == habit.Id, ct))
            return HabitCreationStatus.Conflict;
        if (await db.Habits.CountAsync(h => h.AccountId == habit.AccountId && h.Status == "Active", ct) >= Habit.ActiveLimit)
            return HabitCreationStatus.LimitReached;
        db.Add(habit);
        db.Add(plan);
        try
        {
            await db.SaveChangesAsync(ct);
            await transaction.CommitAsync(ct);
            return HabitCreationStatus.Created;
        }
        catch (DbUpdateException error) when (error.InnerException is PostgresException
            { SqlState: PostgresErrorCodes.UniqueViolation, ConstraintName: "PK_Habits" })
        {
            db.Entry(plan).State = EntityState.Detached;
            db.Entry(habit).State = EntityState.Detached;
            return HabitCreationStatus.Conflict;
        }
    }
}
