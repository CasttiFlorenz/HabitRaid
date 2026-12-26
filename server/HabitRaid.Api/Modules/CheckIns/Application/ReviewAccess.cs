using HabitRaid.Api.Modules.CheckIns.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.CheckIns.Application;

internal sealed class ReviewAccess(HabitRaidDbContext db)
{
    // A null reviewer asks whether any original invitee can still act.
    internal IQueryable<ReviewSubmission> AwaitingVote(Guid? reviewer = null) =>
        db.ReviewSubmissions.AsNoTracking().Where(s =>
            s.Status == ReviewStatus.Pending &&
            db.SquadMemberships.Any(m => m.SquadId == s.SquadId && m.Id == s.MembershipId &&
                m.AccountId == s.AccountId && m.EndedAtUtc == null) &&
            s.Reviewers.Any(i => (reviewer == null || i.ReviewerId == reviewer) && i.Vote == null &&
                db.SquadMemberships.Any(m => m.SquadId == s.SquadId && m.Id == i.MembershipId &&
                    m.AccountId == i.ReviewerId && m.EndedAtUtc == null)));

    internal IQueryable<ReviewSubmission> PendingFor(Guid viewer, DateOnly today, DateTimeOffset now) =>
        AwaitingVote(viewer).Where(s => s.AccountId != viewer && s.WeekStart <= today &&
            today < s.EndExclusive && s.SubmittedAt <= now);

    internal IQueryable<ReviewSubmission> ReadableBy(Guid viewer, DateOnly today, DateTimeOffset now)
    {
        var pending = PendingFor(viewer, today, now);
        return db.ReviewSubmissions.AsNoTracking()
            .Where(s => s.AccountId == viewer || pending.Any(p => p.Id == s.Id));
    }
}
