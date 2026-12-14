using System.Security.Cryptography;
using System.Text;
using HabitRaid.Api.Modules.Squads.Domain;
using Microsoft.AspNetCore.WebUtilities;

namespace HabitRaid.Api.Modules.Squads.Application;

internal sealed class InvitationRules(TimeProvider clock)
{
    internal static readonly TimeSpan Lifetime = TimeSpan.FromHours(24);
    internal static string GenerateCode() => "hr_" + WebEncoders.Base64UrlEncode(RandomNumberGenerator.GetBytes(32));
    internal static bool ValidCode(string? code) => code is { Length: 46 } && code.StartsWith("hr_", StringComparison.Ordinal)
        && code.AsSpan(3).IndexOfAnyExcept("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".AsSpan()) < 0;
    internal static string Hash(string code) => Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(code)));

    internal string Status(SquadInvitation invite)
    {
        if (invite.RevokedAtUtc is not null) return "revoked";
        if (invite.ExpiresAtUtc <= clock.GetUtcNow().UtcDateTime) return "expired";
        if (invite.ProtectedCode is null || invite.CreatedAtUtc is not { } created || created > clock.GetUtcNow().UtcDateTime)
            return "unavailable";
        return "active";
    }

    internal string? PreviewError(SquadInvitation invite, Squad squad, int members, bool alreadyMember) => Status(invite) switch
    {
        "revoked" => "invitation_revoked",
        "expired" => "invitation_expired",
        "unavailable" => "invitation_unavailable",
        _ when squad.Status != "Active" => "invitation_unavailable",
        _ when alreadyMember => "already_squad_member",
        _ when members >= squad.MemberLimit => "squad_full",
        _ => null
    };
}
