using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.Squads.Domain;

internal static class ReviewSubmissionSelectionTests
{
    internal static void Run()
    {
        var author = Guid.NewGuid(); var teammate = Guid.NewGuid();
        var me = new SquadMembership { Id = Guid.NewGuid(), Role = "Member", AccountId = author };
        var other = new SquadMembership { Id = Guid.NewGuid(), Role = "Member", AccountId = teammate };
        var roster = new[] { me, other };
        void Check(bool value, string label) { if (!value) throw new Exception(label); }
        Check(ReviewSubmissionSelection.Valid([teammate], null, author), "Legacy reviewer IDs remain supported");
        Check(ReviewSubmissionSelection.Valid(null, [other.Id], author), "Native membership IDs are accepted");
        Check(!ReviewSubmissionSelection.Valid([teammate], [other.Id], author), "Mixed identifier kinds are rejected");
        Check(!ReviewSubmissionSelection.Valid(null, null, author), "Missing reviewer selection is rejected");
        Check(!ReviewSubmissionSelection.Valid(null, [], author), "Empty reviewer selection is rejected");
        Check(!ReviewSubmissionSelection.Valid(null, [other.Id, other.Id], author), "Duplicate memberships are rejected");
        Check(!ReviewSubmissionSelection.Valid(null, [Guid.Empty], author), "Empty membership ID is rejected");
        Check(!ReviewSubmissionSelection.Valid([author], null, author), "Legacy self review is rejected");
        Check(ReviewSubmissionSelection.ResolveMemberships(author, [other.Id], roster)!.SequenceEqual([teammate]),
            "Membership resolves to the selected teammate's account");
        var shared = new SquadMembership { Id = Guid.NewGuid(), SquadId = Guid.NewGuid(), Role = "Member", AccountId = teammate };
        Check(ReviewSubmissionSelection.ResolveMemberships(author, [other.Id, shared.Id], [other, shared]) == null,
            "A teammate cannot cast a vote for each shared squad");
        Check(ReviewSubmissionSelection.ResolveMemberships(author, [me.Id], roster) == null, "Cannot select self membership");
        Check(ReviewSubmissionSelection.ResolveMemberships(author, [Guid.NewGuid()], roster) == null, "Cannot select foreign membership");
        var former = new SquadMembership { Id = Guid.NewGuid(), Role = "Member", AccountId = teammate, EndedAtUtc = DateTime.UtcNow };
        Check(ReviewSubmissionSelection.ResolveMemberships(author, [former.Id], [former]) == null, "Cannot select former teammate");
        var deleted = new SquadMembership { Id = Guid.NewGuid(), Role = "Member", AccountId = null };
        Check(ReviewSubmissionSelection.ResolveMemberships(author, [deleted.Id], [deleted]) == null, "Cannot select purged account");
        Console.WriteLine("Review membership selection and legacy compatibility tests passed.");
    }
}
