using System.Data;
using System.Text.Json.Serialization;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Raids.Application;

[JsonUnmappedMemberHandling(JsonUnmappedMemberHandling.Disallow)]
internal sealed record CancelRaidPreparation(Guid PreparationId, int Version);
internal sealed record RaidCancelled(Guid PreparationId, int Version);
internal sealed record RaidLobby(string Phase, Guid? PreparationId, int? Version, Guid? RunId,
    bool CanCreate, bool CanConfigure, bool CanChoose, bool CanStart, bool CanCancel);

internal sealed partial class RaidPreparationService
{
    public async Task<RaidPreparationResult<RaidLobby>> LobbyAsync(Guid squadId, Guid actorId, CancellationToken ct)
    {
        await AdvanceChallengeAsync(squadId, actorId, null, ct);
        await using var tx = await db.Database.BeginTransactionAsync(IsolationLevel.RepeatableRead, ct);
        return await LobbyInSnapshotAsync(squadId, actorId, ct);
    }

    // Catch up before taking the read snapshot, using the same lock as the deadline worker.
    private async Task AdvanceChallengeAsync(Guid squadId, Guid actorId, Guid? requested, CancellationToken ct)
    {
        var now = clock.GetUtcNow();
        var today = CheckIns.Application.CheckInCalendar.DateAt(now.UtcDateTime);
        var midnight = new DateTimeOffset(CheckIns.Application.CheckInCalendar.StartUtc(today));
        var yesterday = today.AddDays(-1);
        var due = await RaidRosterLock.Unfinished(db, squadId)
            .Where(r => r.Status == "Active" && (!requested.HasValue || r.Id == requested) &&
                r.Participants.Any(p => p.AccountId == actorId) &&
                (r.EndsAt <= now || (r.StartedAt < midnight &&
                    !db.RaidNights.Any(n => n.RaidRunId == r.Id && n.BusinessDate == yesterday))))
            .ToListAsync(ct);
        foreach (var run in due.Where(r => r.Rules.ChallengeVersion != null))
            await new RaidNightService(db, clock, publisher).ResolveThroughAsync(run.Id, DateOnly.MaxValue, ct);
    }

    internal static RaidLobby RunLobby(string phase, Guid? runId, bool leader) =>
        new(phase, null, null, runId, leader && phase is "none" or "completed", false, false, false, false);

    private async Task<RaidPreparationResult<RaidLobby>> LobbyInSnapshotAsync(
        Guid squadId, Guid actorId, CancellationToken ct)
    {
        var actor = await db.SquadMemberships.AsNoTracking().SingleOrDefaultAsync(m => m.SquadId == squadId &&
            m.AccountId == actorId && m.EndedAtUtc == null &&
            db.Squads.Any(s => s.Id == m.SquadId && s.Status == "Active"), ct);
        if (actor is null) return new(null, "squad_not_found");
        var leader = actor.Role == "Leader";
        var current = await RaidRosterLock.Unfinished(db, squadId).OrderByDescending(r => r.StartedAt)
            .ThenBy(r => r.Id).Select(r => new { r.Id, r.Status,
                Joined = r.Participants.Any(p => p.MembershipId == actor.Id && p.AccountId == actorId) })
            .FirstOrDefaultAsync(ct);
        if (current != null)
            return new(RunLobby(current.Status == "Active" ? "active" : "settling",
                current.Joined ? current.Id : null, leader));

        if (await db.RaidPreparations.AnyAsync(p => p.SquadId == squadId && !p.IsClosed, ct))
        {
            var result = await ReadinessInSnapshotAsync(squadId, actorId, ct);
            if (result.Value is not { } ready) return new(null, result.Error);
            var prep = ready.Preparation;
            var visible = leader || prep.Members.Any(m => m.MembershipId == actor.Id);
            return new(new("preparing", visible ? prep.PreparationId : null, visible ? prep.Version : null,
                null, false, ready.CanConfigure, ready.CanChoose, ready.CanStart, leader));
        }

        var last = await (from run in db.RaidRuns
            join prep in db.RaidPreparations on run.RaidPreparationId equals prep.Id
            join settlement in db.RaidSettlements on run.Id equals settlement.RaidRunId
            where prep.SquadId == squadId && settlement.CompletedAtUtc != null
            orderby run.StartedAt descending, run.Id
            select new { run.Id, settlement.ExperiencePercent, Joined = run.Participants.Any(p =>
                p.MembershipId == actor.Id && p.AccountId == actorId) }).FirstOrDefaultAsync(ct);
        if (last?.ExperiencePercent != null) return new(RunLobby("none", null, leader));
        return new(RunLobby(last == null ? "none" : "completed", last?.Joined == true ? last.Id : null, leader));
    }

    public async Task<RaidPreparationResult<RaidCancelled>> CancelAsync(
        Guid squadId, Guid actorId, CancelRaidPreparation input, CancellationToken ct)
    {
        await using var tx = await db.Database.BeginTransactionAsync(ct);
        var actor = (await LockRosterAsync(squadId, ct)).SingleOrDefault(m => m.AccountId == actorId);
        if (actor is null) return new(null, "squad_not_found");
        if (actor.Role != "Leader") return new(null, "leader_required");
        if (input.PreparationId == Guid.Empty || input.Version <= 0) return new(null, "invalid_raid_cancel");
        if (await RaidRosterLock.BlocksAsync(db, squadId, null, ct)) return new(null, "raid_roster_locked");
        var prep = await CurrentAsync(squadId, ct);
        if (prep is null || !MatchesCurrent(prep, input.PreparationId, input.Version))
            return new(null, "raid_preparation_stale");
        prep.IsClosed = true;
        await db.SaveChangesAsync(ct);
        await tx.CommitAsync(ct);
        return new(new(prep.Id, prep.CurrentVersion));
    }
}
