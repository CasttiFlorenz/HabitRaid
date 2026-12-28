using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Modules.Squads.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Raids.Application;

internal sealed partial class RaidPreparationService(HabitRaidDbContext db, RaidCatalog catalog, TimeProvider clock, IRaidEvents? publisher = null, RaidLaunchPolicy? policy = null)
{
    private async Task<RaidChallenge[]> ChallengesAsync(CancellationToken ct) =>
        (await db.RaidChallenges.AsNoTracking().OrderByDescending(x => x.Version).ToArrayAsync(ct))
            .DistinctBy(x => x.Difficulty).OrderBy(x => x.NightDamage).ToArray();

    private async Task<RaidPreparationView> DescribeAsync(RaidPreparationView view, CancellationToken ct)
    {
        if (view.Objective != RaidChallenge.Objective) return view;
        var frozen = await db.RaidRuns.AsNoTracking().Where(x => x.RaidPreparationId == view.PreparationId &&
            x.PreparationVersion == view.Version).SingleOrDefaultAsync(ct);
        var rules = frozen?.Rules;
        var challenge = rules?.ChallengeVersion is int version
            ? new RaidChallenge(version, rules.Difficulty, rules.NightDamage!.Value, rules.ExperiencePercent!.Value,
                rules.InspirationPercent!.Value, rules.MaxStacks!.Value)
            : (await ChallengesAsync(ct)).Single(x => x.Difficulty == view.Difficulty);
        return view with { Challenge = challenge };
    }

    public async Task<RaidPreparationResult<RaidOption[]>> OptionsAsync(Guid squadId, Guid actorId, CancellationToken ct)
    {
        await using var tx = await db.Database.BeginTransactionAsync(ct);
        var roster = await LockRosterAsync(squadId, ct);
        if (!roster.Any(m => m.AccountId == actorId)) return new(null, "squad_not_found");
        var levels = await LoadLevelsAsync(roster, ct);
        var definitions = await catalog.ListAvailableAsync(ct);
        var challenges = await ChallengesAsync(ct);
        return new(definitions.Where(d => RaidBalance.Find(d) is not null)
            .Select(d => ToOption(d, levels, challenges, policy)).ToArray());
    }

    public async Task<RaidPreparationResult<RaidPreparationView>> GetAsync(Guid squadId, Guid actorId, CancellationToken ct)
    {
        await using var tx = await db.Database.BeginTransactionAsync(ct);
        var roster = await LockRosterAsync(squadId, ct);
        if (!roster.Any(m => m.AccountId == actorId)) return new(null, "squad_not_found");
        var preparation = await CurrentAsync(squadId, ct);
        if (preparation is null) return new(null, "raid_preparation_not_found");
        var version = await LoadVersionAsync(preparation, ct);
        var rule = await db.RaidRuleVersions.SingleAsync(r => r.Id == version.RaidRuleVersionId, ct);
        return new(await DescribeAsync(ToView(preparation, version, rule, LiveMembers(await LoadMembersAsync(preparation, ct), roster)), ct));
    }

    public async Task<RaidPreparationResult<RaidPreparationView>> SaveAsync(Guid squadId, Guid actorId,
        SaveRaidPreparation input, CancellationToken ct)
    {
        await using var tx = await db.Database.BeginTransactionAsync(ct);
        var roster = await LockRosterAsync(squadId, ct);
        var actor = roster.SingleOrDefault(m => m.AccountId == actorId);
        if (actor is null) return new(null, "squad_not_found");
        if (actor.Role != "Leader") return new(null, "leader_required");
        if (await RaidRosterLock.BlocksAsync(db, squadId, null, ct)) return new(null, "raid_roster_locked");
        if (input.TemplateId == Guid.Empty || input.TemplateVersion <= 0 || input.ExpectedVersion is <= 0)
            return new(null, "invalid_raid_configuration");
        var preparation = await CurrentAsync(squadId, ct);
        if (!MatchesCurrent(preparation, input.PreparationId, input.ExpectedVersion)) return new(null, "raid_preparation_stale");

        var definition = await FindSelectableAsync(input.TemplateId, input.TemplateVersion, ct);
        if (definition is null) return new(null, "raid_template_unavailable");
        if (!ValidConfiguration(ToOption(definition, [], await ChallengesAsync(ct), policy), input)) return new(null, "invalid_raid_configuration");

        var selected = input.ParticipantMembershipIds is null
            ? []
            : roster.Where(m => input.ParticipantMembershipIds.Contains(m.Id)).ToArray();
        if (input.ParticipantMembershipIds is null || selected.Length != input.ParticipantMembershipIds.Length)
            return new(null, "invalid_participant_scope");
        var levels = await LoadLevelsAsync(selected, ct);
        if (selected.Length < definition.Rules.MinimumPlayers || levels.Any(level => level < definition.Rules.MinimumLevel))
            return new(null, "raid_requirements_not_met");

        if (preparation is null)
        {
            preparation = new RaidPreparation { Id = Guid.NewGuid(), SquadId = squadId, CurrentVersion = 1 };
            db.RaidPreparations.Add(preparation);
        }
        else
        {
            preparation.CurrentVersion++;
        }
        var version = new RaidPreparationVersion
        {
            RaidPreparationId = preparation.Id, Version = preparation.CurrentVersion,
            PreviousVersion = input.ExpectedVersion, RaidRuleVersionId = definition.Rules.Id,
            Objective = input.Objective!, DurationMinutes = input.DurationMinutes, Difficulty = input.Difficulty!,
            CreatedAt = clock.GetUtcNow()
        };
        var members = selected.Select(member => new RaidPreparationMember
        {
            RaidPreparationId = preparation.Id, Version = version.Version,
            AccountId = member.AccountId!.Value, MembershipId = member.Id
        }).ToArray();
        db.RaidPreparationVersions.Add(version);
        db.RaidPreparationMembers.AddRange(members);
        await db.SaveChangesAsync(ct);
        await tx.CommitAsync(ct);
        return new(await DescribeAsync(ToView(preparation, version, definition.Rules, members), ct));
    }

    public async Task<RaidPreparationResult<RaidParticipationView>> ParticipateAsync(Guid squadId, Guid actorId,
        ChooseRaidParticipation input, CancellationToken ct)
    {
        await using var tx = await db.Database.BeginTransactionAsync(ct);
        var roster = await LockRosterAsync(squadId, ct);
        var actor = roster.SingleOrDefault(m => m.AccountId == actorId);
        if (actor is null) return new(null, "squad_not_found");
        if (input.PreparationId == Guid.Empty || input.Version <= 0 || input.Participating is not { } participating)
            return new(null, "invalid_raid_participation");
        var preparation = await CurrentAsync(squadId, ct);
        if (preparation is null || preparation.Id != input.PreparationId || preparation.CurrentVersion != input.Version)
            return new(null, "raid_reconfirmation_required");
        var members = LiveMembers(await LoadMembersAsync(preparation, ct), roster);
        var member = members.SingleOrDefault(m => m.MembershipId == actor.Id);
        if (member is null) return new(null, "raid_participant_required");

        if (participating)
        {
            var version = await LoadVersionAsync(preparation, ct);
            var rule = await db.RaidRuleVersions.SingleAsync(r => r.Id == version.RaidRuleVersionId, ct);
            if (await FindSelectableAsync(rule.RaidTemplateId, rule.Version, ct) is null)
                return new(null, "raid_template_unavailable");
        }

        if (member.Participating != participating)
        {
            member.Participating = participating;
            member.ConfirmedAt = clock.GetUtcNow();
            await db.SaveChangesAsync(ct);
        }
        await tx.CommitAsync(ct);
        return new(new(preparation.Id, input.Version, actor.Id, participating, CountReady(members)));
    }

    // Squad mutations use this same row lock, keeping roster and preparation writes ordered.
    private async Task<SquadMembership[]> LockRosterAsync(Guid squadId, CancellationToken ct)
    {
        var squads = await db.Squads.FromSqlInterpolated($"""
            SELECT * FROM "Squads" WHERE "Id" = {squadId} AND "Status" = 'Active' FOR UPDATE
            """).AsNoTracking().ToListAsync(ct);
        if (squads.Count == 0) return [];
        return await db.SquadMemberships.AsNoTracking()
            .Where(m => m.SquadId == squadId && m.AccountId != null && m.EndedAtUtc == null)
            .OrderBy(m => m.Id).ToArrayAsync(ct);
    }

    private async Task<RaidDefinition?> FindSelectableAsync(Guid templateId, int version, CancellationToken ct)
    {
        // Synchronize selection with template disable and rule-version publication.
        await db.RaidTemplates.FromSqlInterpolated($"""
            SELECT * FROM "RaidTemplates" WHERE "Id" = {templateId} FOR UPDATE
            """).AsNoTracking().ToListAsync(ct);
        return (await catalog.ListAvailableAsync(ct))
            .SingleOrDefault(x => x.Template.Id == templateId && x.Rules.Version == version &&
                RaidBalance.Find(x) is not null);
    }

    private async Task<int[]> LoadLevelsAsync(SquadMembership[] roster, CancellationToken ct)
    {
        var ids = roster.Select(m => m.AccountId!.Value).ToArray();
        var levels = await db.UserProgresses.AsNoTracking().Where(p => ids.Contains(p.AccountId))
            .ToDictionaryAsync(p => p.AccountId, p => p.Level, ct);
        return ids.Select(id => levels.GetValueOrDefault(id, 1)).ToArray();
    }

    private Task<RaidPreparation?> CurrentAsync(Guid squadId, CancellationToken ct) =>
        db.RaidPreparations.SingleOrDefaultAsync(p => p.SquadId == squadId && !p.IsClosed, ct);

    private Task<RaidPreparationVersion> LoadVersionAsync(RaidPreparation preparation, CancellationToken ct) =>
        db.RaidPreparationVersions.SingleAsync(v => v.RaidPreparationId == preparation.Id &&
            v.Version == preparation.CurrentVersion, ct);

    private Task<RaidPreparationMember[]> LoadMembersAsync(RaidPreparation preparation, CancellationToken ct) =>
        db.RaidPreparationMembers.Where(m => m.RaidPreparationId == preparation.Id &&
            m.Version == preparation.CurrentVersion).OrderBy(m => m.MembershipId).ToArrayAsync(ct);
}
