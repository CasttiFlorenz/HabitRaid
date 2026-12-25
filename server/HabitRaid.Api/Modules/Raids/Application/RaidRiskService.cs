using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Raids.Application;

internal sealed record RaidPersonalRisk(DateTimeOffset NextMidnight, DateOnly BusinessDate,
    RaidNightDamage Damage, RaidAttendanceItem[] Habits);

internal sealed class RaidRiskService(HabitRaidDbContext db, TimeProvider clock)
{
    // The shield belongs to this participant and this night; the battle state supplies it.
    // Each query reads a fresh snapshot, allowing new check-ins or weekly exemptions to change the result.
    internal Task<RaidPersonalRisk?> MineAsync(Guid runId, Guid viewerId, int shield, CancellationToken ct) =>
        ReadAsync(runId, viewerId, null, shield, ct);

    internal Task<RaidPersonalRisk?> EvaluateDateAsync(Guid runId, Guid viewerId,
        DateOnly date, int shield, CancellationToken ct) =>
        ReadAsync(runId, viewerId, date, shield, ct);

    private async Task<RaidPersonalRisk?> ReadAsync(Guid runId, Guid viewerId,
        DateOnly? requestedDate, int shield, CancellationToken ct)
    {
        // Queries may also be called by battle/settlement code already holding a transaction.
        await using var tx = db.Database.CurrentTransaction is null
            ? await db.Database.BeginTransactionAsync(System.Data.IsolationLevel.RepeatableRead, ct) : null;
        var run = await db.RaidRuns.AsNoTracking().SingleOrDefaultAsync(r =>
            r.Id == runId && r.Participants.Any(p => p.AccountId == viewerId), ct);
        if (run is null) return null;
        var now = clock.GetUtcNow();
        if (now < run.StartedAt || requestedDate is null && (run.Status != "Active" || now >= run.EndsAt)) return null;
        var date = requestedDate ?? CheckInCalendar.DateAt(now.UtcDateTime);
        if (date > CheckInCalendar.DateAt(now.UtcDateTime) || date < CheckInCalendar.DateAt(run.StartedAt.UtcDateTime))
            return null;
        var midnight = new DateTimeOffset(CheckInCalendar.StartUtc(date.AddDays(1)));
        if (midnight >= run.EndsAt || requestedDate.HasValue && now < midnight)
            return null;

        if (run.Rules.ChallengeVersion != null)
            return new(midnight, date, run.Rules.DamageAtMidnight(0, shield), []);
        var habits = await new RaidAttendance(db, clock).RiskDetailsAsync(viewerId, run.StartedAt, date, now, ct);
        var damage = run.Rules.DamageAtMidnight(habits.Count(h => h.Missed), shield);
        return new(midnight, date, damage, habits);
    }
}
