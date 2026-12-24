using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Raids.Infrastructure;

internal sealed record NightReportRow(string DisplayName, int Damage, int HpBefore, int HpAfter);

internal sealed class RaidNightStore(HabitRaidDbContext db)
{
    // Caller locks the run, applies combat effects and saves the event in the same transaction.
    internal async Task StageAsync(RaidRun run, DateOnly date, DateTimeOffset recordedAtUtc, IReadOnlyList<RaidNightResult> results, CancellationToken ct = default)
    {
        var midnight = CheckInCalendar.StartUtc(date.AddDays(1));
        if (midnight <= run.StartedAt || midnight > run.EndsAt || recordedAtUtc < midnight)
            throw new ArgumentException("Expected a completed Beijing day ending during the run.", nameof(date));
        if (run.Participants.Count == 0 || results.Count != run.Participants.Count ||
            !run.Participants.Select(p => p.AccountId).ToHashSet().SetEquals(results.Select(r => r.AccountId)) ||
            results.Any(r => r.RaidRunId != run.Id || r.BusinessDate != date || r.RuleVersion != run.Rules.RuleVersion))
            throw new ArgumentException("Expected one result per participant for the frozen run and day.", nameof(results));

        var shields = await RaidShields.ForDay(db, run.Id, date).ToListAsync(ct);
        var credits = RaidShields.Credits(shields, results).ToArray();
        var participants = run.Participants.ToDictionary(p => p.AccountId);
        foreach (var (action, target, amount) in credits)
        {
            var participant = participants[action.AccountId];
            var entry = db.Entry(participant);
            if (entry.State == EntityState.Detached) db.Attach(participant);
            participant.Contribution = checked(participant.Contribution + amount);
            if (run.Rules.ChallengeVersion != null)
                db.RaidNightShieldCredits.Add(new()
                {
                    ActionId = action.Id, RaidRunId = run.Id, BusinessDate = date,
                    TargetAccountId = target, Amount = amount
                });
        }
        db.RaidNights.Add(new RaidNight
        {
            RaidRunId = run.Id, BusinessDate = date, StateVersion = run.StateVersion,
            RecordedAtUtc = recordedAtUtc.ToUniversalTime(), Results = [.. results]
        });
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
