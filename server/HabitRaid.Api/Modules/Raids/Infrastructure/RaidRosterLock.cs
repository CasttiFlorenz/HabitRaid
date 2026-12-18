using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Raids.Infrastructure;

internal static class RaidRosterLock
{
    internal static IQueryable<RaidRun> Unfinished(HabitRaidDbContext db, Guid squadId) =>
        from run in db.RaidRuns.AsNoTracking()
        join prep in db.RaidPreparations on run.RaidPreparationId equals prep.Id
        where prep.SquadId == squadId && (run.Status == "Active" ||
            db.RaidSettlements.Any(s => s.RaidRunId == run.Id && s.CompletedAtUtc == null))
        select run;

    // Call after locking the squad. A null membership means a squad-wide operation.
    internal static Task<bool> BlocksAsync(HabitRaidDbContext db, Guid squadId, Guid? membershipId, CancellationToken ct)
    {
        var runs = Unfinished(db, squadId);
        return membershipId is Guid id
            ? runs.AnyAsync(run => run.Participants.Any(p => p.MembershipId == id), ct)
            : runs.AnyAsync(ct);
    }
}
