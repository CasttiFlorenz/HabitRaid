using System.Text.Json.Serialization;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Raids.Application;

[JsonUnmappedMemberHandling(JsonUnmappedMemberHandling.Disallow)]
internal sealed record StartRaid(Guid PreparationId, int Version)
{
    internal bool Valid => PreparationId != Guid.Empty && Version > 0;
}

internal sealed record StartingParticipant(Guid MembershipId, int Contribution, int MaxHp, int CurrentHp);
internal sealed record RaidStarted(Guid RunId, Guid PreparationId, int Version, int BossHp, int BossMaxHp,
    StartingParticipant[] Participants);

internal sealed partial class RaidPreparationService
{
    public async Task<RaidPreparationResult<RaidStarted>> StartAsync(
        Guid squadId, Guid actorId, StartRaid input, CancellationToken ct)
    {
        await using var tx = await db.Database.BeginTransactionAsync(ct);
        var roster = await LockRosterAsync(squadId, ct);
        var actor = roster.SingleOrDefault(m => m.AccountId == actorId);
        if (actor is null) return new(null, "squad_not_found");
        if (actor.Role != "Leader") return new(null, "leader_required");
        if (!input.Valid) return new(null, "invalid_raid_start");

        var preparation = await db.RaidPreparations.SingleOrDefaultAsync(
            p => p.SquadId == squadId && p.Id == input.PreparationId, ct);
        if (preparation is null || preparation.CurrentVersion != input.Version)
            return new(null, "raid_preparation_stale");
        if (!preparation.IsClosed)
        {
            if (await RaidRosterLock.BlocksAsync(db, squadId, null, ct)) return new(null, "raid_roster_locked");
            var members = LiveMembers(await LoadMembersAsync(preparation, ct), roster);
            if (members.Any(m => m.Participating is null)) return new(null, "raid_requirements_not_met");
        }

        var squad = await db.Squads.AsNoTracking().SingleAsync(s => s.Id == squadId, ct);
        var run = await new RaidSnapshotStore(db, clock, policy).StartLockedAsync(squad, preparation, ct);
        if (run is null) return new(null, preparation.IsClosed ? "raid_preparation_stale" : "raid_requirements_not_met");

        // Replays return the opening receipt even if combat has since changed HP or contribution.
        var health = await db.RaidCharacters.AsNoTracking().Where(c => c.RaidRunId == run.Id)
            .ToDictionaryAsync(c => c.AccountId, c => c.MaxHp, ct);
        var participants = run.Participants.OrderBy(p => p.MembershipId).Select(p =>
            new StartingParticipant(p.MembershipId, 0, health[p.AccountId], health[p.AccountId])).ToArray();
        await tx.CommitAsync(ct);
        return new(new(run.Id, run.RaidPreparationId, run.PreparationVersion,
            run.Rules.BossMaxHp, run.Rules.BossMaxHp, participants));
    }
}
