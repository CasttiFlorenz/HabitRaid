using HabitRaid.Api.Modules.CheckIns.Application;
using static HabitRaid.Api.Modules.CheckIns.Application.ReviewStatus;
using static HabitRaid.Api.Modules.CheckIns.Application.ReviewVote;

internal static class ReviewDecisionTests
{
    internal static void Run()
    {
        var author = Guid.NewGuid();
        var b = Guid.NewGuid();
        var c = Guid.NewGuid();
        var stranger = Guid.NewGuid();
        var cutoff = new DateTimeOffset(2026, 12, 20, 16, 0, 0, TimeSpan.Zero);
        var now = cutoff.AddTicks(-1);
        var start = new ReviewSnapshot(author, cutoff.AddDays(-6), Pending,
            new HashSet<Guid> { b, c }, new HashSet<Guid>());
        var both = new HashSet<Guid> { b, c, author, stranger };
        var refused = start with { Rejected = new HashSet<Guid> { b } };

        void Expect(string name, ReviewSnapshot snapshot, HashSet<Guid> eligible, Guid actor, ReviewVote vote,
            ReviewStatus status, bool record = false, bool first = false, DateTimeOffset? at = null)
        {
            var result = ReviewDecisionService.Decide(snapshot, eligible, actor, vote, at ?? now);
            if (result.Status != status || result.RecordVote != record || result.FirstApproval != first)
                throw new Exception($"{name}: {result}");
        }

        Expect("B rejects", start, both, b, Reject, Pending, true);
        Expect("C approves after B rejects", refused, both, c, Approve, Approved, true, true);
        Expect("all reject", refused, both, c, Reject, Rejected, true);
        Expect("B approves", start, both, b, Approve, Approved, true, true);
        Expect("B changes vote", refused, both, b, Approve, Pending);
        Expect("B repeats", refused, both, b, Reject, Pending);
        Expect("self", start with { Invited = new HashSet<Guid> { author, b } }, both, author, Approve, Pending);
        Expect("not assigned", start, both, stranger, Approve, Pending);
        Expect("left squad", start, new() { c }, b, Approve, Pending);
        Expect("all left", start, new() { stranger }, stranger, Approve, Invalidated);
        Expect("only undecided left", refused, new() { b }, c, Approve, Invalidated);
        Expect("last eligible rejects after departure", start, new() { b }, b, Reject, Invalidated, true);
        Expect("sole reviewer rejects", start with { Invited = new HashSet<Guid> { b } }, both, b, Reject, Rejected, true);
        Expect("Shanghai Monday", start, both, b, Approve, Expired, at: cutoff);
        Expect("after cutoff", refused, both, c, Reject, Expired, at: cutoff.AddTicks(1));
        Expect("invalid choice", start, both, b, (ReviewVote)42, Pending);
        foreach (var state in new[] { Approved, Rejected, Invalidated, Expired })
        {
            var closed = start with { Status = state };
            Expect("C cannot change final decision", closed, both, c, Reject, state);
            Expect("no repeat credit", closed, both, c, Approve, state);
            Expect("preserve history", closed, both, c, Approve, state, at: cutoff);
        }
        if (start.Rejected.Count != 0 || !refused.Rejected.SetEquals([b]))
            throw new Exception("Decision mutated prior votes");
        Console.WriteLine("Peer review transitions and Shanghai week boundary passed.");
    }
}
