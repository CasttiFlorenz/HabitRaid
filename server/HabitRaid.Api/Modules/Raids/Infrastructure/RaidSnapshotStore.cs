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
        if (preparation.IsClosed)
            return await Runs.SingleOrDefaultAsync(run => run.RaidPreparationId == preparationId, ct);
        if (squad.Status != "Active") return null;

        var configuration = await db.RaidPreparationVersions.AsNoTracking()
            .SingleAsync(row => row.RaidPreparationId == preparationId && row.Version == version, ct);
        var rule = await db.RaidRuleVersions.AsNoTracking()
            .SingleAsync(row => row.Id == configuration.RaidRuleVersionId, ct);
        var template = (await db.RaidTemplates.FromSqlInterpolated($"""
            SELECT * FROM "RaidTemplates" WHERE "Id" = {rule.RaidTemplateId} FOR UPDATE
            """).AsNoTracking().ToListAsync(ct)).Single();
        if (!template.Enabled || await db.RaidRuleVersions.AnyAsync(
            row => row.RaidTemplateId == template.Id && row.Version > rule.Version, ct)) return null;

        var participants = await (
            from member in db.RaidPreparationMembers.AsNoTracking()
            join membership in db.SquadMemberships.AsNoTracking() on member.MembershipId equals membership.Id
            where member.RaidPreparationId == preparationId && member.Version == version && member.Participating == true
                && membership.SquadId == squadId && membership.EndedAtUtc == null
                && membership.AccountId == member.AccountId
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
        var startedAt = clock.GetUtcNow();
        var run = new RaidRun
        {
            Id = Guid.NewGuid(), RaidPreparationId = preparationId, PreparationVersion = version,
            StartedAt = startedAt, EndsAt = startedAt.AddMinutes(configuration.DurationMinutes), BossHp = bossMaxHp,
            Rules = new RaidRunRules(squad.Id, squad.Name, template.Id, template.Code, template.Name,
                rule.Id, rule.Version, configuration.Objective, configuration.Difficulty, configuration.DurationMinutes,
                rule.MinimumPlayers, rule.MinimumLevel, bossMaxHp, bossDefense, boss.DamagePerMiss, boss.NightDamageCap,
                rule.AttackCost, rule.DefenseCost, rule.SupportCost, rule.RescueCost, rule.VictoryExperience, rule.VictoryItemId),
            Participants = participants
        };

        var growth = await db.PlayerGrowthProfiles.AsNoTracking()
            .SingleAsync(x => x.Version == boss.BalanceVersion, ct);
        var names = await db.Accounts.AsNoTracking().Where(a => accounts.Contains(a.Id))
            .ToDictionaryAsync(a => a.Id, a => a.Nickname, ct);
        var attendance = new RaidAttendance(db, clock);
        foreach (var accountId in accounts)
        {
            await attendance.FreezeFirstDayAsync(accountId, startedAt, ct);
            var level = levels.GetValueOrDefault(accountId, 1);
            var stats = growth.Stats(level, rule.MinimumLevel);
            var nickname = names[accountId]?.Trim();
            db.RaidCharacters.Add(new RaidCharacter
            {
                RaidRunId = run.Id, AccountId = accountId, Level = level, GrowthVersion = growth.Version,
                DisplayName = string.IsNullOrEmpty(nickname) ? "冒险者" : nickname,
                MaxHp = stats.MaxHp, CurrentHp = stats.MaxHp, Attack = stats.Attack, Defense = stats.Defense,
                Alive = true, RescueLimit = growth.RescuesPerPlayer
            });
        }

        preparation.IsClosed = true;
        db.RaidRuns.Add(run);
        await db.SaveChangesAsync(ct);
        await tx.CommitAsync(ct);
        return run;
    }

    private IQueryable<RaidRun> Runs => db.RaidRuns.AsNoTracking().Include(run => run.Participants);
}
