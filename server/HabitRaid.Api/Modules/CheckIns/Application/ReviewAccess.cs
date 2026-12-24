using HabitRaid.Api.Modules.CheckIns.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.CheckIns.Application;

internal sealed class ReviewAccess(HabitRaidDbContext db)
{
    internal IQueryable<ReviewSubmission> PendingFor(Guid viewer, DateOnly today, DateTimeOffset now) =>
        db.ReviewSubmissions.AsNoTracking().Where(s =>
            s.Status == ReviewStatus.Pending && s.AccountId != viewer &&
            s.WeekStart <= today && today < s.EndExclusive && s.SubmittedAt <= now &&
            db.SquadMemberships.Any(m => m.SquadId == s.SquadId && m.Id == s.MembershipId &&
                m.AccountId == s.AccountId && m.EndedAtUtc == null) &&
            s.Reviewers.Any(i => i.ReviewerId == viewer && i.Vote == null &&
                db.SquadMemberships.Any(m => m.SquadId == s.SquadId && m.Id == i.MembershipId &&
                    m.AccountId == viewer && m.EndedAtUtc == null)));

    internal IQueryable<ReviewSubmission> ReadableBy(Guid viewer, DateOnly today, DateTimeOffset now)
    {
        var pending = PendingFor(viewer, today, now);
        return db.ReviewSubmissions.AsNoTracking()
            .Where(s => s.AccountId == viewer || pending.Any(p => p.Id == s.Id));
    }
}
