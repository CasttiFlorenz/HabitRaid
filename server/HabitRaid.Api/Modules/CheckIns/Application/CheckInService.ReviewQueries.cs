using System.Text.Json.Serialization;
using HabitRaid.Api.Modules.CheckIns.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.CheckIns.Application;

internal sealed record ReviewView(Guid Id, Guid HabitId, Guid AuthorId, Guid SquadId, DateOnly WeekStart,
    DateTimeOffset SubmittedAt, DateTimeOffset? ApprovedAt, string? Note, Guid[] ImageIds, bool CanDecide,
    [property: JsonConverter(typeof(JsonStringEnumConverter<ReviewStatus>))] ReviewStatus Status, string HabitName, string AuthorName);

internal sealed partial class CheckInService
{
    internal Task<ReviewView[]> ReviewInboxAsync(Guid viewer, CancellationToken ct)
    {
        var now = UtcNow();
        var today = CheckInCalendar.DateAt(now);
        return ReviewViews(new ReviewAccess(db).PendingFor(viewer, today, now), viewer, today).ToArrayAsync(ct);
    }

    internal async Task<CheckInResult<ReviewView[]>> ReviewArchiveAsync(Guid viewer, DateOnly? weekStart, CancellationToken ct)
    {
        var today = CheckInCalendar.DateAt(UtcNow());
        var start = weekStart ?? CheckInRules.WeekOf(today).Start;
        if (start.DayOfWeek != DayOfWeek.Monday)
            return CheckInResult<ReviewView[]>.Reject(400, "invalid_review_week");

        var submissions = db.ReviewSubmissions.AsNoTracking()
            .Where(s => s.AccountId == viewer && s.WeekStart == start);
        return CheckInResult<ReviewView[]>.Ok(await ReviewViews(submissions, viewer, today).ToArrayAsync(ct));
    }

    internal async Task<CheckInResult<ReviewView>> ReviewDetailsAsync(Guid viewer, Guid id, CancellationToken ct)
    {
        var now = UtcNow();
        var today = CheckInCalendar.DateAt(now);
        var visible = new ReviewAccess(db).ReadableBy(viewer, today, now).Where(s => s.Id == id);
        var result = await ReviewViews(visible, viewer, today).SingleOrDefaultAsync(ct);
        return result == null ? CheckInResult<ReviewView>.Reject(404, "review_not_found")
            : CheckInResult<ReviewView>.Ok(result);
    }

    private IQueryable<ReviewView> ReviewViews(IQueryable<ReviewSubmission> submissions, Guid viewer, DateOnly today)
    {
        var awaiting = new ReviewAccess(db).AwaitingVote();
        return submissions.OrderByDescending(s => s.SubmittedAt).ThenBy(s => s.Id)
            .Select(s => new ReviewView(s.Id, s.HabitId, s.AccountId, s.AccountId == viewer ? s.SquadId :
                db.SquadMemberships.Where(m => s.Reviewers.Any(i => i.ReviewerId == viewer && i.MembershipId == m.Id))
                    .Select(m => m.SquadId).FirstOrDefault(), s.WeekStart, s.SubmittedAt,
                s.ApprovedAt, s.Note, db.EvidenceImages.Where(i => i.SubmissionId == s.Id)
                    .OrderBy(i => i.Position).Select(i => i.Id).ToArray(),
                s.AccountId != viewer && s.Status == ReviewStatus.Pending,
                s.Status != ReviewStatus.Pending ? s.Status :
                    today >= s.EndExclusive ? ReviewStatus.Expired :
                    awaiting.Any(a => a.Id == s.Id) ? ReviewStatus.Pending : ReviewStatus.Invalidated,
                db.Habits.Where(h => h.Id == s.HabitId).Select(h => h.Name).FirstOrDefault() ?? "图文习惯",
                db.Accounts.Where(a => a.Id == s.AccountId).Select(a => a.Nickname).FirstOrDefault() ?? "队友"));
    }
}
