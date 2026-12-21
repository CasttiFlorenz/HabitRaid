using System.Security.Cryptography;
using HabitRaid.Api.Modules.Identity.Infrastructure;
using HabitRaid.Api.Modules.Squads.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.AspNetCore.DataProtection;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Squads.Application;

internal sealed record CreateInvitationRequest(Guid RequestId);
internal sealed record JoinInvitationRequest(string? Code, Guid RequestId);
internal sealed record JoinedSquad(Guid SquadId, Guid MembershipId);
internal sealed record InvitationView(Guid Id, Guid SquadId, string? Code, DateTime? CreatedAtUtc,
    DateTime ExpiresAtUtc, DateTime? RevokedAtUtc, string Status);
internal sealed record InvitationPreview(Guid InvitationId, Guid SquadId, string Name, string Description,
    int MemberLimit, int MemberCount, DateTime ExpiresAtUtc, string? LeaderNickname);
internal sealed record InvitationResult<T>(T? Value, int Status = 200, string? ErrorCode = null) where T : class;

internal sealed class SquadInvitations(HabitRaidDbContext db, TimeProvider clock, IDataProtectionProvider protection)
{
    private readonly InvitationRules rules = new(clock);

    internal async Task<InvitationResult<JoinedSquad>> JoinAsync(Guid actor, JoinInvitationRequest input,
        CancellationToken ct)
    {
        if (input.RequestId == Guid.Empty) return Error<JoinedSquad>(400, "invalid_request_id");
        var code = input.Code?.Trim();
        if (!InvitationRules.ValidCode(code)) return Error<JoinedSquad>(404, "invitation_not_found");
        var hash = InvitationRules.Hash(code!);

        await using var tx = await db.Database.BeginTransactionAsync(ct);
        // Serialize an account's request IDs, including requests targeting different squads.
        if (await AccountLock.AcquireAsync(db, actor, ct) is null)
            return Error<JoinedSquad>(404, "account_not_found");

        var requests = db.Set<SquadJoinRequest>();
        var previous = await (
            from request in requests.AsNoTracking()
            join member in db.SquadMemberships.AsNoTracking() on request.MembershipId equals member.Id
            where request.AccountId == actor && request.RequestId == input.RequestId
            select new { request.CodeHash, member.SquadId, MembershipId = member.Id }
        ).SingleOrDefaultAsync(ct);
        if (previous is not null)
            return previous.CodeHash == hash
                ? new(new(previous.SquadId, previous.MembershipId))
                : Error<JoinedSquad>(409, "squad_request_conflict");

        var squadId = await db.SquadInvitations.AsNoTracking().Where(i => i.CodeHash == hash)
            .Select(i => (Guid?)i.SquadId).SingleOrDefaultAsync(ct);
        if (squadId is null) return Error<JoinedSquad>(404, "invitation_not_found");

        var squad = await LockSquadAsync(squadId.Value, ct);
        if (squad is null) return Error<JoinedSquad>(404, "invitation_not_found");

        var invite = await db.SquadInvitations.AsNoTracking()
            .SingleOrDefaultAsync(i => i.SquadId == squad.Id && i.CodeHash == hash, ct);
        if (invite is null) return Error<JoinedSquad>(404, "invitation_not_found");

        var members = db.SquadMemberships.Where(m => m.SquadId == squad.Id && m.EndedAtUtc == null);
        var count = await members.CountAsync(ct);
        var joined = await members.AnyAsync(m => m.AccountId == actor, ct);
        if (rules.PreviewError(invite, squad, count, joined) is { } error)
            return Error<JoinedSquad>(error is "squad_full" or "already_squad_member" ? 409 : 410, error);

        var membershipId = Guid.NewGuid();
        db.SquadMemberships.Add(new()
        {
            Id = membershipId, SquadId = squad.Id, AccountId = actor, Role = "Member", JoinedAtUtc = UtcNow()
        });
        requests.Add(new()
        {
            AccountId = actor, RequestId = input.RequestId, MembershipId = membershipId, CodeHash = hash
        });
        await db.SaveChangesAsync(ct);
        await tx.CommitAsync(ct);
        return new(new(squad.Id, membershipId), 201);
    }

    internal async Task<InvitationResult<InvitationView>> CreateAsync(Guid actor, Guid squadId,
        CreateInvitationRequest input, CancellationToken ct)
    {
        if (input.RequestId == Guid.Empty) return Error<InvitationView>(400, "invalid_request_id");
        await using var tx = await db.Database.BeginTransactionAsync(ct);
        var (squad, role) = await LockAsync(actor, squadId, ct);
        if (LeaderError(squad, role) is { } denied) return denied;
        var previous = await db.SquadInvitations.AsNoTracking().SingleOrDefaultAsync(
            i => i.SquadId == squadId && i.RequestId == input.RequestId, ct);
        if (previous is not null) return Read(previous);
        var now = UtcNow();
        // Rotate while holding the same squad lock used by disbanding and future joining.
        await db.SquadInvitations.Where(i => i.SquadId == squadId && i.RevokedAtUtc == null)
            .ExecuteUpdateAsync(s => s.SetProperty(i => i.RevokedAtUtc, now), ct);
        var id = Guid.NewGuid();
        var code = InvitationRules.GenerateCode();
        var invite = new SquadInvitation
        {
            Id = id, SquadId = squadId, CodeHash = InvitationRules.Hash(code),
            ProtectedCode = Protector(id).Protect(code), CreatedAtUtc = now, CreatedByAccountId = actor,
            RequestId = input.RequestId, ExpiresAtUtc = now + InvitationRules.Lifetime
        };
        db.SquadInvitations.Add(invite);
        await db.SaveChangesAsync(ct);
        await tx.CommitAsync(ct);
        return new(View(invite, code), 201);
    }

    internal async Task<InvitationResult<InvitationView>> CurrentAsync(Guid actor, Guid squadId, CancellationToken ct)
    {
        await using var tx = await db.Database.BeginTransactionAsync(ct);
        var (squad, role) = await LockAsync(actor, squadId, ct);
        if (LeaderError(squad, role) is { } denied) return denied;
        var invite = await db.SquadInvitations.AsNoTracking().Where(i => i.SquadId == squadId)
            .OrderByDescending(i => i.CreatedAtUtc.HasValue).ThenByDescending(i => i.CreatedAtUtc)
            .ThenByDescending(i => i.Id).FirstOrDefaultAsync(ct);
        var response = invite is null ? Error<InvitationView>(404, "invitation_not_found") : Read(invite);
        await tx.CommitAsync(ct);
        return response;
    }

    internal async Task<InvitationResult<InvitationView>> RevokeAsync(Guid actor, Guid squadId, Guid inviteId, CancellationToken ct)
    {
        await using var tx = await db.Database.BeginTransactionAsync(ct);
        var (squad, role) = await LockAsync(actor, squadId, ct);
        if (LeaderError(squad, role) is { } denied) return denied;
        var invite = await db.SquadInvitations.SingleOrDefaultAsync(i => i.SquadId == squadId && i.Id == inviteId, ct);
        if (invite is null) return Error<InvitationView>(404, "invitation_not_found");
        invite.RevokedAtUtc ??= UtcNow();
        await db.SaveChangesAsync(ct);
        var response = new InvitationResult<InvitationView>(View(invite, null));
        await tx.CommitAsync(ct);
        return response;
    }

    internal async Task<InvitationResult<InvitationPreview>> PreviewAsync(Guid actor, string? rawCode, CancellationToken ct)
    {
        var code = rawCode?.Trim();
        if (!InvitationRules.ValidCode(code)) return Error<InvitationPreview>(404, "invitation_not_found");
        var hash = InvitationRules.Hash(code!);
        var squadId = await db.SquadInvitations.AsNoTracking().Where(i => i.CodeHash == hash)
            .Select(i => (Guid?)i.SquadId).SingleOrDefaultAsync(ct);
        if (squadId is null) return Error<InvitationPreview>(404, "invitation_not_found");
        await using var tx = await db.Database.BeginTransactionAsync(ct);
        var (squad, _) = await LockAsync(actor, squadId.Value, ct);
        if (squad is null) return Error<InvitationPreview>(404, "invitation_not_found");
        // Re-read after locking: a prior lookup is not proof that the code is still usable.
        var invite = await db.SquadInvitations.AsNoTracking().SingleOrDefaultAsync(i => i.CodeHash == hash, ct);
        if (invite is null) return Error<InvitationPreview>(404, "invitation_not_found");
        var members = db.SquadMemberships.Where(m => m.SquadId == squad.Id && m.EndedAtUtc == null);
        var count = await members.CountAsync(ct);
        var joined = await members.AnyAsync(m => m.AccountId == actor, ct);
        if (rules.PreviewError(invite, squad, count, joined) is { } error)
            return Error<InvitationPreview>(error is "squad_full" or "already_squad_member" ? 409 : 410, error);
        var leaderNickname = await (from member in members
            join account in db.Accounts on member.AccountId equals account.Id
            where member.Role == "Leader"
            select account.Nickname).SingleOrDefaultAsync(ct);
        var result = new InvitationPreview(invite.Id, squad.Id, squad.Name, squad.Description,
            squad.MemberLimit, count, invite.ExpiresAtUtc, leaderNickname);
        await tx.CommitAsync(ct);
        return new(result);
    }

    private async Task<(Squad? Squad, string? Role)> LockAsync(Guid actor, Guid squadId, CancellationToken ct)
    {
        // Match account purge's account -> squad lock order before inserting issuer references.
        var account = await db.Database.SqlQuery<Guid>($"""
            SELECT "Id" AS "Value" FROM "Accounts" WHERE "Id" = {actor} FOR KEY SHARE
            """).SingleOrDefaultAsync(ct);
        if (account == Guid.Empty) return (null, null);
        var squad = await LockSquadAsync(squadId, ct);
        var role = await db.SquadMemberships.AsNoTracking().Where(m => m.SquadId == squadId &&
            m.AccountId == actor && m.EndedAtUtc == null).Select(m => m.Role).SingleOrDefaultAsync(ct);
        return (squad, role);
    }

    private async Task<Squad?> LockSquadAsync(Guid squadId, CancellationToken ct) =>
        (await db.Squads.FromSqlInterpolated($"""
            SELECT * FROM "Squads" WHERE "Id" = {squadId} FOR UPDATE
            """).ToArrayAsync(ct)).SingleOrDefault();

    private static InvitationResult<InvitationView>? LeaderError(Squad? squad, string? role) =>
        squad is null || role is null ? Error<InvitationView>(404, "squad_not_found") :
        role != "Leader" ? Error<InvitationView>(403, "leader_required") :
        squad.Status != "Active" ? Error<InvitationView>(409, "squad_inactive") : null;

    private DateTime UtcNow()
    {
        var now = clock.GetUtcNow().UtcDateTime;
        return now.AddTicks(-(now.Ticks % TimeSpan.TicksPerMicrosecond));
    }
    private IDataProtector Protector(Guid id) => protection.CreateProtector("HabitRaid.SquadInvitation.v1", id.ToString("D"));
    private InvitationView View(SquadInvitation i, string? code) =>
        new(i.Id, i.SquadId, code, i.CreatedAtUtc, i.ExpiresAtUtc, i.RevokedAtUtc, rules.Status(i));
    private InvitationResult<InvitationView> Read(SquadInvitation i)
    {
        if (i.ProtectedCode is null) return new(View(i, null));
        try
        {
            var code = Protector(i.Id).Unprotect(i.ProtectedCode);
            if (InvitationRules.Hash(code) != i.CodeHash) return Error<InvitationView>(409, "invitation_code_unavailable");
            return new(View(i, code));
        }
        catch (CryptographicException) { return Error<InvitationView>(409, "invitation_code_unavailable"); }
    }
    private static InvitationResult<T> Error<T>(int status, string code) where T : class => new(null, status, code);
}
