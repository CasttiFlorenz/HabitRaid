using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Modules.Squads.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Squads.Application;

internal sealed record SquadSettings(string? Name, string? Description, string? Visibility, int MemberLimit,
    int ExpectedVersion)
{
    public bool IsValid() => ExpectedVersion > 0 && ValidFields(Name, Description, Visibility, MemberLimit);

    internal static bool ValidFields(string? nameInput, string? description, string? visibility, int memberLimit) =>
        nameInput?.Trim() is { Length: > 0 } name && !name.Contains('\0') &&
        name.EnumerateRunes().Count() is >= 2 and <= 30 &&
        description is not null && !description.Contains('\0') && description.EnumerateRunes().Count() <= 300 &&
        visibility is "public" or "private" && memberLimit is >= 2 and <= 50;
}

internal sealed record DisbandRequest(bool Confirmed, int ExpectedVersion);
internal sealed record SquadChange(SquadView? View, string? Error);
internal sealed record MembershipRequest(Guid MembershipId);

internal enum MembershipAction
{
    Leave,
    Remove,
    TransferLeadership
}

internal sealed class SquadManagement(HabitRaidDbContext db, SquadQueries queries, TimeProvider clock)
{
    public async Task<SquadChange> UpdateAsync(Guid accountId, Guid squadId, int expectedVersion,
        SquadSettings? settings, CancellationToken ct)
    {
        await using var tx = await db.Database.BeginTransactionAsync(ct);
        var squad = await LockSquadAsync(squadId, ct);
        if (squad is null) return new(null, "squad_not_found");

        var current = db.SquadMemberships.Where(m => m.SquadId == squadId && m.EndedAtUtc == null);
        var role = await current.Where(m => m.AccountId == accountId).Select(m => m.Role).SingleOrDefaultAsync(ct);
        if (role is null) return new(null, "squad_not_found");
        if (role != "Leader") return new(null, "leader_required");
        if (squad.Status != "Active" || squad.Version != expectedVersion)
            return new(null, "squad_version_conflict");

        if (settings is not null)
        {
            if (settings.MemberLimit < await current.CountAsync(ct)) return new(null, "below_member_count");
            squad.Name = settings.Name!.Trim();
            squad.Description = settings.Description!.Trim();
            squad.Visibility = settings.Visibility!;
            squad.MemberLimit = settings.MemberLimit;
            squad.Version++;
        }
        else
        {
            if (await RaidRosterLock.BlocksAsync(db, squadId, null, ct)) return new(null, "raid_roster_locked");
            await DisbandLockedAsync(db, squad, clock.GetUtcNow().UtcDateTime, ct);
        }
        await db.SaveChangesAsync(ct);
        var result = await queries.FindAsync(accountId, squadId, ct);
        await tx.CommitAsync(ct);
        return new(result, null);
    }

    public async Task<string?> ChangeMembershipAsync(Guid accountId, Guid squadId, Guid membershipId,
        MembershipAction action, CancellationToken ct)
    {
        if (membershipId == Guid.Empty) return "invalid_membership_id";
        await using var tx = await db.Database.BeginTransactionAsync(ct);
        var squad = await LockSquadAsync(squadId, ct);
        if (squad?.Status != "Active") return "squad_not_found";

        var current = db.SquadMemberships.Where(m => m.SquadId == squadId && m.EndedAtUtc == null);
        var actor = await current.SingleOrDefaultAsync(m => m.AccountId == accountId, ct);
        if (actor is null) return "squad_not_found";

        if (action == MembershipAction.Leave)
        {
            if (actor.Id != membershipId) return "membership_not_found";
            if (actor.Role == "Leader") return "leader_must_transfer";
            if (await RaidRosterLock.BlocksAsync(db, squadId, actor.Id, ct)) return "raid_roster_locked";
            EndMembership(actor, "Left");
        }
        else
        {
            if (actor.Role != "Leader") return "leader_required";
            var target = await current.SingleOrDefaultAsync(m => m.Id == membershipId, ct);
            if (target is null) return "membership_not_found";
            if (target.Role != "Member") return "target_must_be_member";
            if (action == MembershipAction.Remove)
            {
                if (await RaidRosterLock.BlocksAsync(db, squadId, target.Id, ct)) return "raid_roster_locked";
                EndMembership(target, "Removed");
            }
            else
            {
                // The unique leader index is immediate. The roster constraint checks at commit.
                actor.Role = "Member";
                await db.SaveChangesAsync(ct);
                target.Role = "Leader";
                squad.Version++;
            }
        }

        await db.SaveChangesAsync(ct);
        await tx.CommitAsync(ct);
        return null;
    }

    private async Task<Squad?> LockSquadAsync(Guid squadId, CancellationToken ct) =>
        (await db.Squads.FromSqlInterpolated($"""
            SELECT * FROM "Squads" WHERE "Id" = {squadId} FOR UPDATE
            """).ToListAsync(ct)).SingleOrDefault();

    private void EndMembership(SquadMembership member, string reason)
    {
        var now = clock.GetUtcNow().UtcDateTime;
        member.EndedAtUtc = now < member.JoinedAtUtc ? member.JoinedAtUtc : now;
        member.EndReason = reason;
    }

    private static async Task DisbandLockedAsync(HabitRaidDbContext db, Squad squad, DateTime now, CancellationToken ct)
    {
        squad.Status = "Disbanded";
        squad.DisbandedAtUtc = now;
        squad.Version++;
        await db.SquadInvitations.Where(i => i.SquadId == squad.Id && i.RevokedAtUtc == null)
            .ExecuteUpdateAsync(set => set.SetProperty(i => i.RevokedAtUtc, now), ct);
        await db.SquadMemberships.Where(m => m.SquadId == squad.Id && m.EndedAtUtc == null)
            .ExecuteUpdateAsync(set => set.SetProperty(m => m.EndedAtUtc, now)
                .SetProperty(m => m.EndReason, "Disbanded"), ct);
    }

    // Called inside the existing #117 account purge transaction. Never leave a live orphan squad.
    internal static async Task LeaveOnPurgeAsync(HabitRaidDbContext db, Guid accountId, DateTime now,
        CancellationToken ct)
    {
        var squads = await db.Squads.FromSqlInterpolated($"""
            SELECT s.* FROM "Squads" s WHERE s."Status" = 'Active' AND EXISTS (
                SELECT FROM "SquadMemberships" m WHERE m."SquadId" = s."Id"
                    AND m."AccountId" = {accountId} AND m."EndedAtUtc" IS NULL)
            ORDER BY s."Id" FOR UPDATE
            """).ToListAsync(ct);
        foreach (var squad in squads)
        {
            var active = db.SquadMemberships.Where(m => m.SquadId == squad.Id && m.EndedAtUtc == null);
            var leaving = await active.AsNoTracking().SingleOrDefaultAsync(m => m.AccountId == accountId, ct);
            if (leaving is null) continue;
            await active.Where(m => m.Id == leaving.Id).ExecuteUpdateAsync(set =>
                set.SetProperty(m => m.EndedAtUtc, now).SetProperty(m => m.EndReason, "AccountDeleted"), ct);
            if (leaving.Role != "Leader") continue;
            var successor = await active.OrderBy(m => m.JoinedAtUtc).ThenBy(m => m.Id).FirstOrDefaultAsync(ct);
            if (successor is null)
                await DisbandLockedAsync(db, squad, now, ct);
            else
            {
                successor.Role = "Leader";
                squad.Version++;
            }
        }
        await db.SaveChangesAsync(ct);
    }
}
