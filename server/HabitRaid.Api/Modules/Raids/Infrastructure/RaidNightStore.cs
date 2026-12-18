using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Raids.Infrastructure;

internal sealed record NightReportRow(string DisplayName, int Damage, int HpBefore, int HpAfter);

internal sealed class RaidNightStore(HabitRaidDbContext db)
{
    // Caller locks the run, applies combat effects and saves the event in the same transaction.
    internal void Stage(RaidRun run, DateOnly date, DateTimeOffset recordedAtUtc, IReadOnlyList<RaidNightResult> results)
    {
        var midnight = CheckInCalendar.StartUtc(date.AddDays(1));
        if (midnight <= run.StartedAt || midnight >= run.EndsAt || recordedAtUtc < midnight)
            throw new ArgumentException("Expected a completed Beijing day ending during the run.", nameof(date));
        if (run.Participants.Count == 0 || results.Count != run.Participants.Count ||
            !run.Participants.Select(p => p.AccountId).ToHashSet().SetEquals(results.Select(r => r.AccountId)) ||
            results.Any(r => r.RaidRunId != run.Id || r.BusinessDate != date || r.RuleVersion != run.Rules.RuleVersion))
            throw new ArgumentException("Expected one result per participant for the frozen run and day.", nameof(results));

        db.RaidNights.Add(new RaidNight
        {
            RaidRunId = run.Id, BusinessDate = date, RecordedAtUtc = recordedAtUtc.ToUniversalTime(), Results = [.. results]
        });
        if (run.Status == "Active" && results.All(r => r.HpAfter == 0))
        {
            new RaidSettlementStore(db).Stage(run, RaidEndReason.Wipe, midnight,
                results.ToDictionary(r => r.AccountId, r => r.HpAfter));
            db.Entry(run).Property(r => r.Status).IsModified = true;
        }
    }

    internal Task<RaidNight?> FindAsync(Guid runId, DateOnly date, CancellationToken ct) =>
        db.RaidNights.AsNoTracking().Include(n => n.Results.OrderBy(r => r.AccountId))
            .SingleOrDefaultAsync(n => n.RaidRunId == runId && n.BusinessDate == date, ct);

    internal Task<RaidNightResult?> MineAsync(Guid runId, DateOnly date, Guid viewerId, CancellationToken ct) =>
        db.RaidNightResults.AsNoTracking().SingleOrDefaultAsync(r =>
            r.RaidRunId == runId && r.BusinessDate == date && r.AccountId == viewerId, ct);

    internal Task<NightReportRow[]> TeamAsync(Guid runId, DateOnly date, Guid viewerId, CancellationToken ct) =>
        (from r in db.RaidNightResults.AsNoTracking()
         join c in db.RaidCharacters on new { r.RaidRunId, r.AccountId } equals new { c.RaidRunId, c.AccountId }
         where r.RaidRunId == runId && r.BusinessDate == date &&
               db.Set<RaidRunParticipant>().Any(p => p.RaidRunId == runId && p.AccountId == viewerId)
         orderby r.AccountId
         select new NightReportRow(c.DisplayName, r.HpBefore - r.HpAfter, r.HpBefore, r.HpAfter)).ToArrayAsync(ct);
}
