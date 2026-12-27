using HabitRaid.Api.Modules.CheckIns.Application;

namespace HabitRaid.Api.Modules.CheckIns.Domain;

internal sealed class ReviewSubmission
{
    public Guid Id { get; init; }
    public Guid HabitId { get; init; }
    public int PlanVersion { get; init; }
    public Guid AccountId { get; init; }
    public Guid RequestId { get; init; }
    public Guid SquadId { get; init; }
    public Guid MembershipId { get; init; }
    public DateOnly WeekStart { get; init; }
    public DateOnly EndExclusive { get; init; }
    public DateTimeOffset SubmittedAt { get; init; }
    public string? Note { get; init; }
    public ReviewStatus Status { get; set; }
    public DateTimeOffset? ApprovedAt { get; set; }
    public List<ReviewInvitation> Reviewers { get; init; } = [];
}

internal sealed class ReviewInvitation
{
    public Guid SubmissionId { get; init; }
    public Guid ReviewerId { get; init; }
    // Legacy single-squad invitations use the submission's original membership.
    public Guid? AuthorMembershipId { get; init; }
    public Guid MembershipId { get; init; }
    public ReviewVote? Vote { get; set; }
    public DateTimeOffset? DecidedAt { get; set; }
}

internal sealed class EvidenceImage
{
    public Guid Id { get; init; }
    public Guid AccountId { get; init; }
    public required string ContentType { get; init; }
    public required byte[] Content { get; init; }
    public DateTimeOffset ExpiresAt { get; init; }
    public Guid? SubmissionId { get; set; }
    public int? Position { get; set; }
}
