using System.Text.Json;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.CheckIns.Application;

internal sealed record RaidTarget(Guid HabitId, int PlanVersion, int WeeklyTargetDays);
internal sealed record RaidAttendanceItem(RaidTarget Target, int AchievedDays, bool CheckedToday, bool Exempt)
{
    internal bool Missed => !CheckedToday && !Exempt;
}

internal sealed class RaidAttendance(HabitRaidDbContext db, TimeProvider clock)
{
    // Only the authenticated owner may receive the underlying habit IDs.
    internal async Task<RaidAttendanceItem[]> DetailsAsync(Guid viewerId, Guid accountId,
        DateTimeOffset startedAt, DateOnly date, CancellationToken ct)
    {
        if (viewerId != accountId) throw new UnauthorizedAccessException();
        return await EvaluateAsync(accountId, startedAt, date, ct);
    }

    internal async Task<int> CountMissedAsync(Guid accountId, DateTimeOffset startedAt,
        DateOnly date, CancellationToken ct) =>
        (await EvaluateAsync(accountId, startedAt, date, ct)).Count(x => x.Missed);

    internal async Task<int> PreviewMissedAsync(Guid accountId, DateTimeOffset asOf, CancellationToken ct)
    {
        var now = asOf.UtcDateTime;
        var date = CheckInCalendar.DateAt(now);
        var targets = await ReadTargetsAsync(accountId, now, ct);
        return (await EvaluateTargetsAsync(accountId, targets, date, now, ct)).Count(x => x.Missed);
    }

    // Read frozen responsibilities when available, otherwise reconstruct the day boundary without writing.
    internal async Task<RaidAttendanceItem[]> RiskDetailsAsync(Guid accountId, DateTimeOffset startedAt,
        DateOnly date, DateTimeOffset asOf, CancellationToken ct)
    {
        var start = startedAt.UtcDateTime;
        var now = asOf.UtcDateTime;
        if (start > now || date < CheckInCalendar.DateAt(start) || date > CheckInCalendar.DateAt(now))
            throw new ArgumentOutOfRangeException(nameof(date));
        var json = await db.RaidDayTargets.AsNoTracking()
            .Where(x => x.AccountId == accountId && x.StartedAtUtc == start && x.BusinessDate == date)
            .Select(x => x.Targets).SingleOrDefaultAsync(ct);
        var midnight = CheckInCalendar.StartUtc(date);
        var targets = json is null
            ? await ReadTargetsAsync(accountId, start > midnight ? start : midnight, ct)
            : JsonSerializer.Deserialize<RaidTarget[]>(json) ?? throw new InvalidDataException("Missing raid targets");
        return await EvaluateTargetsAsync(accountId, targets, date, now, ct);
    }

    private async Task<RaidAttendanceItem[]> EvaluateAsync(Guid accountId, DateTimeOffset startedAt,
        DateOnly date, CancellationToken ct)
    {
        var now = clock.GetUtcNow().UtcDateTime;
        var targets = await ReadOrFreezeAsync(accountId, startedAt, date, ct);
        return await EvaluateTargetsAsync(accountId, targets, date, now, ct);
    }

    private async Task<RaidAttendanceItem[]> EvaluateTargetsAsync(Guid accountId, RaidTarget[] targets,
        DateOnly date, DateTime now, CancellationToken ct)
    {
        if (targets.Length == 0) return [];

        var monday = CheckInRules.WeekOf(date).Start;
        var cutoff = CheckInCalendar.StartUtc(date.AddDays(1));
        // A later withdrawal changes the live status, but cannot rewrite a completed night.
        var days = await db.DailyCheckIns.AsNoTracking()
            .Where(c => c.AccountId == accountId && c.CheckInDate >= monday && c.CheckInDate <= date
                && c.SubmittedAtUtc < cutoff && c.SubmittedAtUtc <= now
                && (c.Status == "Valid" || db.ActionPointLedgerEntries.Any(e =>
                    e.AccountId == accountId && e.CheckInId == c.Id && e.Reason == "CheckInWithdrawn"
                    && (e.PostedAtUtc >= cutoff || e.PostedAtUtc > now))))
            .Select(c => new { c.HabitId, c.CheckInDate }).Distinct().ToArrayAsync(ct);
        var byHabit = days.ToLookup(x => x.HabitId, x => x.CheckInDate);
        return targets.Select(target =>
        {
            var dates = byHabit[target.HabitId];
            var achieved = dates.Count();
            var today = dates.Contains(date);
            return new RaidAttendanceItem(target, achieved, today, !today && achieved >= target.WeeklyTargetDays);
        }).ToArray();
    }

    // Freeze even an empty list. The first day starts at launch, later days at Beijing midnight.
    internal async Task FreezeFirstDayAsync(Guid accountId, DateTimeOffset startedAt, CancellationToken ct) =>
        await ReadOrFreezeAsync(accountId, startedAt, CheckInCalendar.DateAt(startedAt.UtcDateTime), ct);

    private async Task<RaidTarget[]> ReadOrFreezeAsync(Guid accountId, DateTimeOffset startedAt,
        DateOnly date, CancellationToken ct)
    {
        var start = startedAt.UtcDateTime;
        var now = clock.GetUtcNow().UtcDateTime;
        if (start > now || date < CheckInCalendar.DateAt(start) || date > CheckInCalendar.DateAt(now))
            throw new ArgumentOutOfRangeException(nameof(date));
        var stored = db.RaidDayTargets.AsNoTracking().Where(x => x.AccountId == accountId &&
            x.StartedAtUtc == start && x.BusinessDate == date).Select(x => x.Targets);
        var json = await stored.SingleOrDefaultAsync(ct);
        if (json is null)
        {
            var midnight = CheckInCalendar.StartUtc(date);
            var boundary = start > midnight ? start : midnight;
            var targets = await ReadTargetsAsync(accountId, boundary, ct);
            var inserted = await db.Database.ExecuteSqlInterpolatedAsync($"""
                INSERT INTO "RaidDayTargets" ("AccountId", "StartedAtUtc", "BusinessDate", "Targets")
                VALUES ({accountId}, {start}, {date}, CAST({JsonSerializer.Serialize(targets)} AS jsonb))
                ON CONFLICT DO NOTHING
                """, ct);
            if (inserted == 1) return targets;
            json = await stored.SingleAsync(ct);
        }
        return JsonSerializer.Deserialize<RaidTarget[]>(json) ?? throw new InvalidDataException("Missing raid targets");
    }

    private async Task<RaidTarget[]> ReadTargetsAsync(Guid accountId, DateTime boundary, CancellationToken ct)
    {
        var revisions = await db.HabitTargetRevisions.AsNoTracking()
            .Where(x => x.AccountId == accountId && x.EffectiveAtUtc <= boundary)
            .GroupBy(x => x.HabitId)
            .Select(g => g.OrderByDescending(x => x.EffectiveAtUtc).ThenByDescending(x => x.Id).First())
            .ToArrayAsync(ct);
        return revisions.Where(r => r.WeeklyTargetDays.HasValue).OrderBy(r => r.HabitId)
            .Select(r => new RaidTarget(r.HabitId, r.PlanVersion!.Value, r.WeeklyTargetDays!.Value)).ToArray();
    }
}
