namespace HabitRaid.Api.Modules.CheckIns.Application;

internal enum ReviewStatus { Pending, Approved, Rejected, Expired, Invalidated }
internal enum ReviewVote { Approve, Reject }

// Only rejections can exist on a pending submission. Approval is terminal.
internal sealed record ReviewSnapshot(Guid AuthorId, DateTimeOffset SubmittedAt, ReviewStatus Status,
    IReadOnlySet<Guid> Invited, IReadOnlySet<Guid> Rejected);

internal sealed record ReviewTransition(ReviewStatus Status, bool RecordVote)
{
    internal bool FirstApproval => RecordVote && Status == ReviewStatus.Approved;
}

internal static class ReviewDecisionService
{
    // Eligibility must be resolved for the original squad and memberships, not supplied by the client.
    internal static ReviewTransition Decide(ReviewSnapshot submission, IReadOnlySet<Guid> eligible,
        Guid reviewer, ReviewVote vote, DateTimeOffset now)
    {
        if (submission.Status != ReviewStatus.Pending || now < submission.SubmittedAt)
            return new(submission.Status, false);

        var submittedDay = CheckInCalendar.DateAt(submission.SubmittedAt.UtcDateTime);
        if (CheckInCalendar.DateAt(now.UtcDateTime) >= CheckInRules.WeekOf(submittedDay).EndExclusive)
            return new(ReviewStatus.Expired, false);

        var invited = submission.Invited.Where(id => id != Guid.Empty && id != submission.AuthorId).ToArray();
        bool CanVote(Guid id) => eligible.Contains(id) && !submission.Rejected.Contains(id);
        if (!invited.Any(CanVote))
            return new(ClosedStatus(invited, submission.Rejected), false);
        if (!invited.Contains(reviewer) || !CanVote(reviewer) || !Enum.IsDefined(vote))
            return new(ReviewStatus.Pending, false);

        if (vote == ReviewVote.Approve) return new(ReviewStatus.Approved, true);
        if (invited.Any(id => id != reviewer && CanVote(id))) return new(ReviewStatus.Pending, true);
        return new(ClosedStatus(invited, submission.Rejected, reviewer), true);
    }

    // Leaving a squad is not a negative vote.
    private static ReviewStatus ClosedStatus(Guid[] invited, IReadOnlySet<Guid> rejected, Guid? last = null) =>
        invited.Length > 0 && invited.All(id => id == last || rejected.Contains(id))
            ? ReviewStatus.Rejected : ReviewStatus.Invalidated;
}
