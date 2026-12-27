using HabitRaid.Api.Modules.Squads.Domain;

namespace HabitRaid.Api.Modules.CheckIns.Application;

// Existing clients submit account IDs; native clients can use the protected member roster directly.
internal static class ReviewSubmissionSelection
{
    internal static bool Valid(Guid[]? accounts, Guid[]? memberships, Guid author)
    {
        if ((accounts == null) == (memberships == null)) return false;
        var selected = accounts ?? memberships!;
        return selected.Length > 0 && !selected.Contains(Guid.Empty) &&
            selected.Distinct().Count() == selected.Length && accounts?.Contains(author) != true;
    }

    internal static Guid[]? ResolveMemberships(Guid author, Guid[] selected, IEnumerable<SquadMembership> roster)
    {
        var members = roster.Where(m => selected.Contains(m.Id) && m.EndedAtUtc == null &&
            m.AccountId.HasValue && m.AccountId != author).ToArray();
        var accounts = members.Select(m => m.AccountId!.Value).Distinct().ToArray();
        return accounts.Length == selected.Length ? accounts : null;
    }
}
