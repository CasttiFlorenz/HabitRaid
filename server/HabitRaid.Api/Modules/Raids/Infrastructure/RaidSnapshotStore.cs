using HabitRaid.Api.Modules.Squads.Domain;
using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Raids.Infrastructure;

internal sealed class RaidSnapshotStore(HabitRaidDbContext db, TimeProvider clock)
{
    public Task<RaidRun?> FindAsync(Guid runId, CancellationToken ct) =>
        Runs.SingleOrDefaultAsync(run => run.Id == runId, ct);

    public async Task<RaidRun?> StartAsync(Guid squadId, Guid preparationId, int version, CancellationToken ct)
    {
        await using var tx = await db.Database.BeginTransactionAsync(ct);

        // Squad, membership and preparation writers share this PostgreSQL row lock.
        var squad = (await db.Squads.FromSqlInterpolated($"""
            SELECT * FROM "Squads" WHERE "Id" = {squadId} FOR UPDATE
            """).AsNoTracking().ToListAsync(ct)).SingleOrDefault();
        if (squad is null) return null;

        var preparation = await db.RaidPreparations.SingleOrDefaultAsync(
            row => row.Id == preparationId && row.SquadId == squadId, ct);
        if (preparation is null || preparation.CurrentVersion != version) return null;
        if (squad.Status != "Active") return null;
        var run = await StartLockedAsync(squad, preparation, ct);
        if (run != null) await tx.CommitAsync(ct);
        return run;
    }

    // The caller owns the transaction and holds the squad lock through commit.
    internal async Task<RaidRun?> StartLockedAsync(Squad squad, RaidPreparation preparation, CancellationToken ct)
    {
        var preparationId = preparation.Id;
        if (preparation.IsClosed)
            return await Runs.SingleOrDefaultAsync(run => run.RaidPreparationId == preparationId, ct);

        var opening = await BuildAsync(squad, preparationId, preparation.CurrentVersion, preview: false, ct);
        if (opening is null) return null;
        var run = opening.Run;
        var attendance = new RaidAttendance(db, clock);
        if (run.Rules.ChallengeVersion == null)
        {
            foreach (var character in opening.Characters)
                await attendance.FreezeFirstDayAsync(character.AccountId, run.StartedAt, ct);
        }
        db.RaidCharacters.AddRange(opening.Characters);

        preparation.IsClosed = true;
        db.RaidRuns.Add(run);
        await db.SaveChangesAsync(ct);

        return run;
    }

    internal async Task<RaidOpeningPreview?> PreviewAsync(Guid squadId, Guid preparationId, int version,
        Guid viewerId, CancellationToken ct)
    {
        await using var tx = await db.Database.BeginTransactionAsync(System.Data.IsolationLevel.RepeatableRead, ct);
        var squad = await db.Squads.AsNoTracking().SingleOrDefaultAsync(s => s.Id == squadId && s.Status == "Active"
            && db.RaidPreparations.Any(p => p.SquadId == s.Id && p.Id == preparationId
                && p.CurrentVersion == version && !p.IsClosed), ct);
        if (squad is null) return null;
        var preview = await PreviewInSnapshotAsync(squad, preparationId, version, viewerId, ct);
        return preview?.Characters.Any(c => c.AccountId == viewerId) == true ? preview : null;
    }

    // Caller has verified squad and preparation in the same repeatable-read transaction.
    internal async Task<RaidOpeningPreview?> PreviewInSnapshotAsync(Squad squad, Guid preparationId,
        int version, Guid viewerId, CancellationToken ct)
    {
        var opening = await BuildAsync(squad, preparationId, version, preview: true, ct);
        if (opening is null) return null;
        var run = opening.Run;
        var midnight = RaidOpening.NextMidnight(run.StartedAt);
        var missed = run.Rules.ChallengeVersion == null && midnight < run.EndsAt && opening.Characters.Any(c => c.AccountId == viewerId)
            ? await new RaidAttendance(db, clock).PreviewMissedAsync(viewerId, run.StartedAt, ct) : 0;
        return new RaidOpeningPreview(run.Rules.BossMaxHp, run.Rules.BossDefense,
            midnight < run.EndsAt ? midnight : null, missed, run.Rules.DamageAtMidnight(missed, 0).ExpectedDamage,
            opening.Characters, run.EndsAt);
    }

    private sealed record Opening(RaidRun Run, RaidCharacter[] Characters);

    private async Task<Opening?> BuildAsync(Squad squad, Guid preparationId, int version,
        bool preview, CancellationToken ct)
    {
        var configuration = await db.RaidPreparationVersions.AsNoTracking()
            .SingleAsync(row => row.RaidPreparationId == preparationId && row.Version == version, ct);
        var rule = await db.RaidRuleVersions.AsNoTracking()
            .SingleAsync(row => row.Id == configuration.RaidRuleVersionId, ct);
        var template = preview
            ? await db.RaidTemplates.AsNoTracking().SingleAsync(t => t.Id == rule.RaidTemplateId, ct)
            : (await db.RaidTemplates.FromSqlInterpolated($"""
                SELECT * FROM "RaidTemplates" WHERE "Id" = {rule.RaidTemplateId} FOR UPDATE
                """).AsNoTracking().ToListAsync(ct)).Single();
        if (!template.Enabled || await db.RaidRuleVersions.AnyAsync(
            row => row.RaidTemplateId == template.Id && row.Version > rule.Version, ct)) return null;

        var participants = await (
            from member in db.RaidPreparationMembers.AsNoTracking()
            join membership in db.SquadMemberships.AsNoTracking() on member.MembershipId equals membership.Id
            where member.RaidPreparationId == preparationId && member.Version == version && member.Participating == true
                && membership.SquadId == squad.Id && membership.EndedAtUtc == null
                && membership.AccountId == member.AccountId
            orderby member.AccountId
            select new RaidRunParticipant { MembershipId = member.MembershipId, AccountId = member.AccountId })
            .ToListAsync(ct);
        if (participants.Count < rule.MinimumPlayers) return null;

        var accounts = participants.Select(member => member.AccountId).ToArray();
        var levels = await db.UserProgresses.AsNoTracking().Where(row => accounts.Contains(row.AccountId))
            .ToDictionaryAsync(row => row.AccountId, row => row.Level, ct);
        if (accounts.Any(account => levels.GetValueOrDefault(account, 1) < rule.MinimumLevel)) return null;

        var boss = await db.RaidBossRules.AsNoTracking().Include(b => b.Difficulties)
            .SingleAsync(row => row.Id == rule.RaidBossRuleId, ct);
        var balance = RaidBalance.Find(new RaidDefinition { Template = template, Rules = rule, Boss = boss });
        if (balance is null || !balance.Difficulties.Contains(configuration.Difficulty)) return null;
        var (bossMaxHp, bossDefense) = balance.BossStats(configuration.Difficulty, participants.Count);
        RaidChallenge? challenge = null;
        if (configuration.Objective == RaidChallenge.Objective)
        {
            challenge = await db.RaidChallenges.AsNoTracking().Where(c => c.Difficulty == configuration.Difficulty)
                .OrderByDescending(c => c.Version).FirstOrDefaultAsync(ct);
            if (challenge == null) return null;
            bossMaxHp = 0;
        }
        var startedAt = clock.GetUtcNow();
        var run = new RaidRun
        {
            Id = preview ? Guid.Empty : Guid.NewGuid(), RaidPreparationId = preparationId, PreparationVersion = version,
            StartedAt = startedAt, EndsAt = startedAt.AddMinutes(configuration.DurationMinutes), BossHp = bossMaxHp,
            Rules = new RaidRunRules(squad.Id, squad.Name, template.Id, template.Code, template.Name,
                rule.Id, rule.Version, configuration.Objective, configuration.Difficulty, configuration.DurationMinutes,
                rule.MinimumPlayers, rule.MinimumLevel, bossMaxHp, bossDefense, boss.DamagePerMiss, boss.NightDamageCap,
                rule.AttackCost, rule.DefenseCost, rule.SupportCost, rule.RescueCost,
                challenge == null ? balance.VictoryExperience(configuration.Difficulty) : 0, rule.VictoryItemId)
            {
                ChallengeVersion = challenge?.Version, NightDamage = challenge?.NightDamage,
                ExperiencePercent = challenge?.ExperiencePercent, InspirationPercent = challenge?.InspirationPercent,
                MaxStacks = challenge?.MaxStacks
            },
            Participants = participants
        };

        var growth = await db.PlayerGrowthProfiles.AsNoTracking()
            .SingleAsync(x => x.Version == boss.BalanceVersion, ct);
        var names = await db.Accounts.AsNoTracking().Where(a => accounts.Contains(a.Id))
            .ToDictionaryAsync(a => a.Id, a => a.Nickname, ct);
        var characters = accounts.Select(id => RaidOpening.Character(run.Id, id, names[id],
            levels.GetValueOrDefault(id, 1), growth, rule.MinimumLevel)).ToArray();
        return new Opening(run, characters);
    }

    private IQueryable<RaidRun> Runs => db.RaidRuns.AsNoTracking().Include(run => run.Participants);
}
