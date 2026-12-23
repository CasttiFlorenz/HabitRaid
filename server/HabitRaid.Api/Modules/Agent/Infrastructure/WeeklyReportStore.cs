using System.Text.Json;
using HabitRaid.Api.Modules.Agent.Domain;
using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Agent.Infrastructure;

internal sealed class WeeklyReportStore(HabitRaidDbContext db, TimeProvider clock)
{
    private IQueryable<WeeklyReport> ForWeek(Guid accountId, DateOnly start) =>
        db.WeeklyReports.AsNoTracking().Where(r => r.AccountId == accountId && r.WeekStart == start);

    internal Task<WeeklyReport?> ReadAsync(Guid accountId, DateOnly start, CancellationToken ct) =>
        ForWeek(accountId, start).SingleOrDefaultAsync(ct);

    // PostgreSQL serializes competing inserts and rechecks the retry condition under the row lock.
    internal async Task<Guid?> TryClaimAsync(Guid accountId, WeekStatistics statistics, CancellationToken ct)
    {
        var now = clock.GetUtcNow();
        if (statistics.Start.DayOfWeek != DayOfWeek.Monday || statistics.EndExclusive != statistics.Start.AddDays(7)
            || statistics.EndExclusive > CheckInCalendar.DateAt(now.UtcDateTime) || statistics.Habits.Length == 0)
            return null;

        var attempt = Guid.NewGuid();
        var snapshot = JsonSerializer.Serialize(statistics);
        var rows = await db.Database.ExecuteSqlInterpolatedAsync($"""
            INSERT INTO "WeeklyReports" ("AccountId", "WeekStart", "StatisticsJson", "Status", "AttemptId", "UpdatedAt")
            VALUES ({accountId}, {statistics.Start}, {snapshot}::jsonb, 'Generating', {attempt}, {now})
            ON CONFLICT ("AccountId", "WeekStart") DO UPDATE
            SET "Status" = 'Generating', "AttemptId" = EXCLUDED."AttemptId", "UpdatedAt" = EXCLUDED."UpdatedAt",
                "StatisticsJson" = EXCLUDED."StatisticsJson", "Advice" = NULL
            WHERE "WeeklyReports"."Status" = 'Failed'
            """, ct);
        return rows == 1 ? attempt : null;
    }

    internal async Task<bool> FinishAsync(Guid accountId, DateOnly start, Guid attempt, string? advice,
        CancellationToken ct)
    {
        var status = string.IsNullOrWhiteSpace(advice) ? "Failed" : "Completed";
        var now = clock.GetUtcNow();
        return await ForWeek(accountId, start).Where(r => r.AttemptId == attempt && r.Status == "Generating")
            .ExecuteUpdateAsync(update => update.SetProperty(r => r.Status, status)
                .SetProperty(r => r.Advice, status == "Completed" ? advice : null)
                .SetProperty(r => r.UpdatedAt, now), ct) == 1;
    }
}
