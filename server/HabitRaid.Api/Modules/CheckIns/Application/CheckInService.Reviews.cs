using System.Globalization;
using System.Text.Json.Serialization;
using HabitRaid.Api.Modules.CheckIns.Domain;
using HabitRaid.Api.Modules.Habits.Domain;
using HabitRaid.Api.Modules.Squads.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.CheckIns.Application;

[JsonUnmappedMemberHandling(JsonUnmappedMemberHandling.Disallow)]
internal sealed record SubmitReview(Guid RequestId, Guid SquadId, Guid[]? ImageIds, Guid[]? ReviewerIds, string? Note, Guid[]? ReviewerMembershipIds = null);
[JsonUnmappedMemberHandling(JsonUnmappedMemberHandling.Disallow)]
internal sealed record DecideReview(string? Decision);
internal sealed record ReviewReceipt(Guid Id, string Status, int PointsAwarded);

internal sealed partial class CheckInService
{
    private async Task<SquadMembership[]> ReviewRosterAsync(Guid squad, CancellationToken ct) =>
        await db.SquadMemberships.FromSqlInterpolated($"""
            SELECT * FROM "SquadMemberships" WHERE "SquadId"={squad} AND "EndedAtUtc" IS NULL
            ORDER BY "Id" FOR SHARE
            """).AsNoTracking().ToArrayAsync(ct);

    internal async Task<CheckInResult<ReviewReceipt>> SubmitReviewAsync(Guid author, Guid habitId,
        SubmitReview input, EvidenceImageStore images, CancellationToken ct)
    {
        if (input.RequestId == Guid.Empty || input.SquadId == Guid.Empty ||
            input.ImageIds is not { Length: >= 1 and <= 5 } files || files.Distinct().Count() != files.Length ||
            !ReviewSubmissionSelection.Valid(input.ReviewerIds, input.ReviewerMembershipIds, author) ||
            (input.Note != null && (input.Note.Contains('\0') || new StringInfo(input.Note).LengthInTextElements > 200)))
            return CheckInResult<ReviewReceipt>.Reject(400, "invalid_review_submission");

        var voters = input.ReviewerIds ?? [];
        await using var tx = await db.Database.BeginTransactionAsync(ct);
        var habit = await LockHabitAsync(author, habitId, ct);
        if (habit == null) return CheckInResult<ReviewReceipt>.Reject(404, "habit_not_found");
        var prior = await db.ReviewSubmissions.AsNoTracking().Include(s => s.Reviewers)
            .SingleOrDefaultAsync(s => s.AccountId == author && s.RequestId == input.RequestId, ct);
        if (prior != null)
        {
            var bound = await db.EvidenceImages.Where(i => i.SubmissionId == prior.Id)
                .OrderBy(i => i.Position).Select(i => i.Id).ToArrayAsync(ct);
            if (prior.HabitId != habitId || prior.SquadId != input.SquadId || prior.Note != input.Note ||
                !bound.SequenceEqual(files) || !(input.ReviewerMembershipIds is { } membershipIds
                    ? prior.Reviewers.Select(i => i.MembershipId).ToHashSet().SetEquals(membershipIds)
                    : prior.Reviewers.Select(i => i.ReviewerId).ToHashSet().SetEquals(voters)))
                return CheckInResult<ReviewReceipt>.Reject(409, "review_request_conflict");
            var status = prior.Status;
            if (status == ReviewStatus.Pending)
            {
                var previousQuery = db.ReviewSubmissions.AsNoTracking().Where(s => s.Id == prior.Id);
                var view = await ReviewViews(previousQuery, author, CheckInCalendar.DateAt(UtcNow())).SingleAsync(ct);
                status = view.Status;
            }
            return CheckInResult<ReviewReceipt>.Ok(new(prior.Id, status.ToString(), 0));
        }
        var roster = await ReviewRosterAsync(input.SquadId, ct);
        if (input.ReviewerMembershipIds is { } selected)
        {
            var resolved = ReviewSubmissionSelection.ResolveMemberships(author, selected, roster);
            if (resolved == null) return CheckInResult<ReviewReceipt>.Reject(403, "invalid_review_roster");
            voters = resolved;
        }
        var me = roster.SingleOrDefault(m => m.AccountId == author);
        if (me == null || voters.Any(id => !roster.Any(m => m.AccountId == id)))
            return CheckInResult<ReviewReceipt>.Reject(403, "invalid_review_roster");
        var now = UtcNow();
        var plan = await CurrentPlanAsync(habitId, now, ct);
        if (habit.Status != "Active" || plan?.Method != CheckInPlan.ReviewMethod)
            return CheckInResult<ReviewReceipt>.Reject(409, "review_plan_required");
        var week = CheckInRules.WeekOf(CheckInCalendar.DateAt(now));
        var submission = new ReviewSubmission
        {
            Id = Guid.NewGuid(), HabitId = habitId, AccountId = author, RequestId = input.RequestId,
            MembershipId = me.Id, SquadId = input.SquadId, PlanVersion = plan.Version,
            WeekStart = week.Start, EndExclusive = week.EndExclusive, SubmittedAt = now, Note = input.Note,
            Reviewers = voters.Select(id => new ReviewInvitation
                { ReviewerId = id, MembershipId = roster.Single(m => m.AccountId == id).Id }).ToList()
        };
        db.ReviewSubmissions.Add(submission);
        await db.SaveChangesAsync(ct);
        if (!await images.BindAsync(author, submission.Id, files, ct))
            return CheckInResult<ReviewReceipt>.Reject(400, "invalid_review_image");
        await tx.CommitAsync(ct);
        return CheckInResult<ReviewReceipt>.Ok(new(submission.Id, "Pending", 0), 201);
    }

    internal async Task<CheckInResult<ReviewReceipt>> DecideAsync(Guid actor, Guid id, DecideReview input, CancellationToken ct)
    {
        if (input.Decision is not ("approve" or "reject"))
            return CheckInResult<ReviewReceipt>.Reject(400, "invalid_review_decision");
        var missing = CheckInResult<ReviewReceipt>.Reject(404, "review_not_found");
        await using var tx = await db.Database.BeginTransactionAsync(ct);
        var key = await db.ReviewSubmissions.Where(s => s.Id == id && s.Reviewers.Any(i => i.ReviewerId == actor))
            .Select(s => new { s.AccountId, s.HabitId }).SingleOrDefaultAsync(ct);
        if (key == null || key.AccountId == actor) return missing;
        var habit = await LockHabitAsync(key.AccountId, key.HabitId, ct);
        if (habit == null) return missing;
        var row = await db.ReviewSubmissions.FromSqlInterpolated($"""
            SELECT * FROM "ReviewSubmissions" WHERE "Id"={id} FOR UPDATE
            """).SingleOrDefaultAsync(ct);
        if (row == null) return missing;
        await db.Entry(row).Collection(s => s.Reviewers).LoadAsync(ct);
        var roster = await ReviewRosterAsync(row.SquadId, ct);
        var eligible = row.Reviewers.Where(i => roster.Any(m => m.Id == i.MembershipId && m.AccountId == i.ReviewerId))
            .Select(i => i.ReviewerId).ToHashSet();
        if (!roster.Any(m => m.Id == row.MembershipId && m.AccountId == row.AccountId)) eligible.Clear();
        var now = UtcNow();
        var vote = input.Decision == "approve" ? ReviewVote.Approve : ReviewVote.Reject;
        var snapshot = new ReviewSnapshot(row.AccountId, row.SubmittedAt, row.Status,
            row.Reviewers.Select(i => i.ReviewerId).ToHashSet(),
            row.Reviewers.Where(i => i.Vote == ReviewVote.Reject).Select(i => i.ReviewerId).ToHashSet());
        var result = ReviewDecisionService.Decide(snapshot, eligible, actor, vote, now);
        row.Status = result.Status;
        if (result.RecordVote)
        {
            var invitation = row.Reviewers.Single(i => i.ReviewerId == actor);
            invitation.Vote = vote;
            invitation.DecidedAt = now;
        }
        var points = 0;
        if (result.FirstApproval)
        {
            row.ApprovedAt = now;
            points = await PostApprovalAsync(row, habit.Name, now, ct);
        }
        await db.SaveChangesAsync(ct);
        await tx.CommitAsync(ct);
        if (!eligible.Contains(actor) || CheckInCalendar.DateAt(now) >= row.EndExclusive) return missing;
        return CheckInResult<ReviewReceipt>.Ok(new(id, row.Status.ToString(), points));
    }

    private async Task<int> PostApprovalAsync(ReviewSubmission row, string name, DateTime now, CancellationToken ct)
    {
        var date = CheckInCalendar.DateAt(now);
        var valid = db.DailyCheckIns.Where(x => x.HabitId == row.HabitId && x.Status == "Valid");
        var points = await valid.AnyAsync(x => x.CheckInDate == date, ct) ? 0 : 1;
        var target = await db.CheckInPlans.Where(p => p.HabitId == row.HabitId && p.Version == row.PlanVersion)
            .Select(p => p.WeeklyTargetCount!.Value).SingleAsync(ct);
        var count = await valid.CountAsync(x => x.Method == CheckInPlan.ReviewMethod &&
            x.CheckInDate >= row.WeekStart && x.CheckInDate < row.EndExclusive, ct) + 1;
        var balance = await CreditAsync(row.AccountId, points, ct);
        var record = new DailyCheckIn
        {
            Id = row.Id, RequestId = Guid.NewGuid(), AccountId = row.AccountId, HabitId = row.HabitId,
            HabitName = name, PlanVersion = row.PlanVersion, CheckInDate = date, SubmittedAtUtc = now,
            Method = CheckInPlan.ReviewMethod, ActualValue = 1, TargetValue = 1, Unit = CheckInPlan.CountUnit,
            WeeklyTargetDays = target, AchievedDaysAfterSubmit = count, PointsAwarded = points,
            BalanceAfterSubmit = balance, RuleVersion = CheckInRules.RuleVersion
        };
        db.DailyCheckIns.Add(record);
        if (points > 0) AddCredit(record, now);
        return points;
    }
}
