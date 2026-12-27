using System.Data;
using System.Security.Cryptography;
using HabitRaid.Api.Modules.Rewards.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Squads.Application;

internal sealed record SquadPermissions(bool CanViewMembers, bool CanEdit, bool CanDisband);
internal sealed record SquadView(Guid Id, string Name, string Description, int MemberLimit,
    int MemberCount, string Status, int Version, string? MyRole, SquadPermissions Permissions);
internal sealed record MemberView(Guid MembershipId, string Role, string? Nickname, string? Avatar, bool IsMe,
    ShowcaseItem? AvatarFrame, string? ReviewerRef);
internal sealed record SquadPage<T>(List<T> Items, int Page, int PageSize, bool HasMore);

internal sealed class SquadQueries(HabitRaidDbContext db)
{
    private IQueryable<SquadView> Visible(Guid accountId, bool mineOnly, Guid? squadId = null) =>
        from squad in db.Squads.AsNoTracking()
        where squadId == null || squad.Id == squadId
        let active = squad.Status == "Active"
        let role = db.SquadMemberships.Where(m => m.SquadId == squad.Id && m.AccountId == accountId &&
            (active ? m.EndedAtUtc == null : m.EndReason == "Disbanded")).Select(m => m.Role).FirstOrDefault()
        where role != null && (!mineOnly || active)
        orderby squad.CreatedAtUtc descending, squad.Id
        select new SquadView(squad.Id, squad.Name, squad.Description, squad.MemberLimit,
            db.SquadMemberships.Count(m => m.SquadId == squad.Id &&
                (active ? m.EndedAtUtc == null : m.EndReason == "Disbanded")),
            squad.Status, squad.Version, role,
            new SquadPermissions(role != null, active && role == "Leader", active && role == "Leader"));

    public Task<SquadPage<SquadView>> MineAsync(Guid accountId, int page, int size, CancellationToken ct) =>
        PageAsync(Visible(accountId, true), page, size, ct);

    public Task<SquadView?> FindAsync(Guid accountId, Guid squadId, CancellationToken ct) =>
        Visible(accountId, false, squadId).SingleOrDefaultAsync(ct);

    public async Task<SquadPage<MemberView>?> MembersAsync(Guid accountId, Guid squadId, int page, int size,
        CancellationToken ct)
    {
        // A removal or dissolution between the permission query and projection must not expand access.
        await using var tx = await db.Database.BeginTransactionAsync(IsolationLevel.RepeatableRead, ct);
        var squad = await FindAsync(accountId, squadId, ct);
        if (squad?.Permissions.CanViewMembers != true) return null;
        var active = squad.Status == "Active";
        var roster =
            from member in db.SquadMemberships.AsNoTracking()
            where member.SquadId == squadId && (active ? member.EndedAtUtc == null : member.EndReason == "Disbanded")
            join account in db.Accounts on member.AccountId equals account.Id into users
            from account in users.DefaultIfEmpty()
            join progress in db.UserProgresses on member.AccountId equals progress.AccountId into progressRows
            from progress in progressRows.DefaultIfEmpty()
            orderby member.Role == "Leader" descending, member.JoinedAtUtc, member.Id
            select new MemberView(member.Id, member.Role, active ? account.Nickname : null,
                active ? account.Avatar : null, member.AccountId == accountId,
                active ? ProfileItems.Frame(progress.EquippedFrameId) : null,
                active ? ReviewerReference(accountId, member.AccountId) : null);
        var result = await PageAsync(roster, page, size, ct);
        await tx.CommitAsync(ct);
        return result;
    }

    // A viewer can match a teammate across rosters without receiving an account ID or a global handle.
    private static string? ReviewerReference(Guid viewer, Guid? teammate) =>
        teammate is not { } id || id == viewer ? null :
            Convert.ToHexString(SHA256.HashData([.. viewer.ToByteArray(), .. id.ToByteArray()]));

    private static async Task<SquadPage<T>> PageAsync<T>(IQueryable<T> query, int page, int size, CancellationToken ct)
    {
        var items = await query.Skip((page - 1) * size).Take(size + 1).ToListAsync(ct);
        var more = items.Count > size;
        if (more) items.RemoveAt(size);
        return new(items, page, size, more);
    }
}
