using System.Text.Json;
using HabitRaid.Api.Modules.Agent.Application;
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

    internal Task<Guid[]> CandidatesAsync(DateOnly week, CancellationToken ct)
    {
        var cutoff = CheckInCalendar.StartUtc(week.AddDays(7));
        return db.AgentSettings.AsNoTracking()
            .Where(s => !db.WeeklyReports.Any(r => r.AccountId == s.AccountId && r.WeekStart == week) &&
                db.Habits.Any(h => h.AccountId == s.AccountId && h.CreatedAtUtc < cutoff))
            .OrderBy(s => s.AccountId).Select(s => s.AccountId).ToArrayAsync(ct);
    }

    // Generating with an empty attempt ID is queued. Only a worker can assign a lease.
    internal async Task<bool> EnqueueAsync(Guid accountId, WeekStatistics statistics, Guid? failedAttempt, CancellationToken ct)
    {
        var now = clock.GetUtcNow();
        var empty = statistics.Habits.Length == 0;
        var status = empty ? "Completed" : "Generating";
        var advice = empty ? "[]" : null;
        var snapshot = JsonSerializer.Serialize(statistics);
        return await db.Database.ExecuteSqlInterpolatedAsync($"""
            INSERT INTO "WeeklyReports" ("AccountId", "WeekStart", "StatisticsJson", "Status", "AttemptId", "UpdatedAt", "Advice")
            VALUES ({accountId}, {statistics.Start}, {snapshot}::jsonb, {status}, {Guid.Empty}, {now}, {advice})
            ON CONFLICT ("AccountId", "WeekStart") DO UPDATE
            SET "Status" = 'Generating', "AttemptId" = EXCLUDED."AttemptId", "UpdatedAt" = EXCLUDED."UpdatedAt",
                "Advice" = NULL
            WHERE "WeeklyReports"."Status" = 'Failed' AND "WeeklyReports"."AttemptId" = {failedAttempt}
            """, ct) == 1;
    }

    internal async Task<WeeklyReport?> TakeNextAsync(CancellationToken ct)
    {
        var now = clock.GetUtcNow();
        var expired = now - AgentGenerationTiming.InterruptedAfter;
        var attempt = Guid.NewGuid();
        var claimed = await db.WeeklyReports.FromSqlInterpolated($"""
            WITH next_report AS (
                SELECT "AccountId", "WeekStart"
                FROM "WeeklyReports"
                WHERE "Status" = 'Generating' AND ("AttemptId" = {Guid.Empty} OR "UpdatedAt" <= {expired})
                ORDER BY "UpdatedAt", "AccountId", "WeekStart"
                LIMIT 1 FOR UPDATE SKIP LOCKED
            )
            UPDATE "WeeklyReports" AS report SET "AttemptId" = {attempt}, "UpdatedAt" = {now}
            FROM next_report
            WHERE report."AccountId" = next_report."AccountId" AND report."WeekStart" = next_report."WeekStart"
            RETURNING report.*
            """).AsNoTracking().ToListAsync(ct);
        return claimed.SingleOrDefault();
    }

    internal async Task<bool> FinishAsync(WeeklyReport report, WeeklyHabitAdvice[]? advice,
        CancellationToken ct)
    {
        var status = advice == null ? "Failed" : "Completed";
        var serialized = advice == null ? null : JsonSerializer.Serialize(advice);
        var now = clock.GetUtcNow();
        return await ForWeek(report.AccountId, report.WeekStart)
            .Where(r => r.AttemptId == report.AttemptId && r.Status == "Generating")
            .ExecuteUpdateAsync(update => update.SetProperty(r => r.Status, status)
                .SetProperty(r => r.Advice, serialized)
                .SetProperty(r => r.UpdatedAt, now), ct) == 1;
    }
}
