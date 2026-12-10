using HabitRaid.Api.Modules.Habits.Application;
using HabitRaid.Api.Modules.Habits.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;
using Npgsql;

namespace HabitRaid.Api.Modules.Habits.Infrastructure;

internal sealed class HabitRepository(HabitRaidDbContext db) : IHabitRepository
{
    public Task<HabitConfiguration?> FindAsync(Guid accountId, Guid habitId, CancellationToken ct) =>
        db.Habits.AsNoTracking()
            .Where(habit => habit.AccountId == accountId && habit.Id == habitId)
            .Select(habit => new HabitConfiguration(habit,
                db.HabitSchedules.FirstOrDefault(schedule => schedule.HabitId == habit.Id && schedule.Version == 1),
                db.CheckInPlans.FirstOrDefault(plan => plan.HabitId == habit.Id && plan.Version == 1)))
            .SingleOrDefaultAsync(ct);

    public Task<HabitResponse[]> ListAsync(Guid accountId, CancellationToken ct) =>
        db.Habits.AsNoTracking().Where(habit => habit.AccountId == accountId)
            .OrderBy(habit => habit.CreatedAtUtc).ThenBy(habit => habit.Id)
            .Select(habit => new HabitResponse(habit.Id, habit.Name)).ToArrayAsync(ct);

    public async Task<bool> TryCreateAsync(Habit habit, HabitSchedule schedule, CheckInPlan plan, CancellationToken ct)
    {
        db.Add(habit);
        db.Add(schedule);
        db.Add(plan);
        try
        {
            await db.SaveChangesAsync(ct);
            return true;
        }
        catch (DbUpdateException error) when (error.InnerException is PostgresException
            { SqlState: PostgresErrorCodes.UniqueViolation, ConstraintName: "PK_Habits" })
        {
            db.Entry(plan).State = EntityState.Detached;
            db.Entry(schedule).State = EntityState.Detached;
            db.Entry(habit).State = EntityState.Detached;
            return false;
        }
    }
}
