using HabitRaid.Api.Modules.Squads.Application;
using HabitRaid.Api.Modules.Squads.Domain;

namespace HabitRaid.Identity.Tests;

internal static class SquadInvitationTests
{
    internal static void Run()
    {
        var start = new DateTimeOffset(2026, 12, 14, 0, 0, 0, TimeSpan.Zero);
        var clock = new ManualClock(start);
        var rules = new InvitationRules(clock);
        var squad = new Squad { Name = "Readers", Description = "Evening reading", Visibility = "private", MemberLimit = 2 };
        var code = InvitationRules.GenerateCode();
        var second = InvitationRules.GenerateCode();
        Check.That(code != second && InvitationRules.ValidCode(code), "Random code format and uniqueness");
        Check.That(InvitationRules.Hash(code).Length == 64 && InvitationRules.Hash(code) != InvitationRules.Hash(second), "Code hashes");
        foreach (var invalid in new[] { null, "", "hr_short", new string('a', 46), "hr_" + new string('!', 43) })
            Check.That(!InvitationRules.ValidCode(invalid), "Reject malformed code");
        var invite = new SquadInvitation { CodeHash = InvitationRules.Hash(code), ProtectedCode = "encrypted",
            CreatedAtUtc = start.UtcDateTime, ExpiresAtUtc = start.UtcDateTime + InvitationRules.Lifetime };
        Check.That(rules.Status(invite) == "active" && rules.PreviewError(invite, squad, 1, false) is null, "Initially usable");
        clock.Now = start - TimeSpan.FromTicks(1);
        Check.That(rules.Status(invite) == "unavailable", "Invitation is not usable before issuance");
        clock.Now = start + InvitationRules.Lifetime - TimeSpan.FromTicks(1);
        Check.That(rules.Status(invite) == "active", "One tick before expiry");
        clock.Now = start + InvitationRules.Lifetime;
        Check.That(rules.PreviewError(invite, squad, 1, false) == "invitation_expired", "Exact expiry boundary");
        clock.Now += TimeSpan.FromHours(1);
        Check.That(rules.Status(invite) == "expired", "After expiry");
        clock.Now = start;
        Check.That(rules.PreviewError(invite, squad, 2, false) == "squad_full", "Capacity check");
        Check.That(rules.PreviewError(invite, squad, 1, true) == "already_squad_member", "Existing membership");
        squad.Status = "Disbanded";
        Check.That(rules.PreviewError(invite, squad, 1, false) == "invitation_unavailable", "Inactive squad");
        squad.Status = "Active";
        invite.RevokedAtUtc = start.UtcDateTime;
        Check.That(rules.PreviewError(invite, squad, 1, false) == "invitation_revoked", "Revocation");
        var legacy = new SquadInvitation { CodeHash = "legacy", ExpiresAtUtc = start.UtcDateTime.AddDays(1) };
        Check.That(rules.Status(legacy) == "unavailable", "Hash-only legacy invitation cannot be recovered");
        Console.WriteLine("Invitation randomness, validation, controlled-clock expiry and eligibility tests passed.");
    }

    private sealed class ManualClock(DateTimeOffset now) : TimeProvider
    {
        public DateTimeOffset Now { get; set; } = now;
        public override DateTimeOffset GetUtcNow() => Now;
    }
}
