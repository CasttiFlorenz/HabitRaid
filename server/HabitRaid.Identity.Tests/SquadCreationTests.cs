using HabitRaid.Api.Modules.Squads.Application;

namespace HabitRaid.Identity.Tests;

internal static class SquadCreationTests
{
    public static void Run()
    {
        var valid = new CreateSquadRequest("  📚读  ", "", "private", 2, Guid.NewGuid());
        Check.That(valid.IsValid(), "squad validation accepts trimmed Unicode name and empty description");
        Check.That((valid with { Visibility = "public", MemberLimit = 50 }).IsValid(), "squad upper capacity");
        Check.That(!(valid with { Name = "📚" }).IsValid(), "squad name uses Unicode character counts");
        Check.That(!(valid with { Name = new string('x', 31) }).IsValid(), "squad rejects oversized name");
        Check.That(!(valid with { Description = null }).IsValid(), "squad requires description");
        Check.That(!(valid with { Description = new string('x', 301) }).IsValid(), "squad rejects oversized description");
        Check.That(!(valid with { Visibility = "unknown" }).IsValid(), "squad rejects invalid visibility");
        Check.That(!(valid with { MemberLimit = 1 }).IsValid(), "squad rejects capacity below two");
        Check.That(!(valid with { MemberLimit = 51 }).IsValid(), "squad rejects capacity above fifty");
        Check.That(!(valid with { RequestId = Guid.Empty }).IsValid(), "squad requires a nonempty request ID");
    }
}
