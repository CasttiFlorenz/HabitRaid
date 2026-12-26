using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;
using Microsoft.EntityFrameworkCore.Infrastructure;
using Microsoft.EntityFrameworkCore.Migrations;
using Npgsql;

internal static class RaidCharacterTests
{
    internal static async Task RunAsync(DbContextOptions<HabitRaidDbContext> options, bool upgrade)
    {
        await using var db = new HabitRaidDbContext(options);
        var run = await db.RaidRuns.AsNoTracking().Include(x => x.Participants).SingleAsync();
        var account = await db.Accounts.Where(a => a.Email == "snapshot-0@example.test").Select(a => a.Id).SingleAsync();
        var store = new RaidCharacterStore(db);
        var viewer = Guid.NewGuid();
        var team = await store.TeamAsync(run.Id, account, default);
        if (team.Length != 2 || team.Any(c => c is not { Level: 1, CurrentHp: 16, MaxHp: 16,
                Attack: 6, Defense: 4, Alive: true, GrowthVersion: 1, RescueLimit: 1, RescuesUsed: 0 }) ||
            (await store.TeamAsync(run.Id, viewer, default)).Length != 0 ||
            await store.MineAsync(run.Id, viewer, default) != null ||
            await db.RaidDayTargets.AnyAsync(t => t.AccountId == account && t.StartedAtUtc == run.StartedAt.UtcDateTime))
            throw new Exception("Roster, unexpected frozen attendance, level snapshot or viewer isolation failed");
        var growth = await db.PlayerGrowthProfiles.SingleAsync();
        if (growth != RaidBalance.InitialGrowth || growth.Stats(4, 1) != (22, 9, 5))
            throw new Exception("Persisted growth differs from balance input");

        async Task Reject(string sql, string expected)
        {
            try { await db.Database.ExecuteSqlRawAsync(sql); }
            catch (PostgresException ex) when (ex.SqlState == expected) { return; }
            throw new Exception($"Expected {expected} for {sql}");
        }
        await Reject("""INSERT INTO "RaidCharacters" SELECT * FROM "RaidCharacters" LIMIT 1""", "23505");
        await Reject("""UPDATE "RaidCharacters" SET "CurrentHp" = "MaxHp" + 1""", "23514");
        await Reject("""UPDATE "RaidCharacters" SET "CurrentHp" = 0""", "23514");
        await Reject("""UPDATE "RaidCharacters" SET "Alive" = false""", "23514");
        await Reject("""UPDATE "RaidCharacters" SET "RescuesUsed" = 2""", "23514");
        await Reject("""UPDATE "RaidCharacters" SET "AccountId" = gen_random_uuid()""", "23503");
        await Reject("""UPDATE "PlayerGrowthProfiles" SET "BaseHp" = 88""", "23514");

        var prep = await db.RaidPreparations.SingleAsync(p => !p.IsClosed);
        var another = Guid.NewGuid();
        db.Add(new RaidPreparationVersion
        {
            RaidPreparationId = prep.Id, Version = 1, RaidRuleVersionId = run.Rules.RaidRuleVersionId,
            CreatedAt = run.EndsAt, Objective = run.Rules.Objective, Difficulty = "normal", DurationMinutes = 1440
        });
        db.Add(new RaidRun
        {
            Id = another, RaidPreparationId = prep.Id, PreparationVersion = 1, StartedAt = run.EndsAt,
            EndsAt = run.EndsAt.AddDays(1), Rules = run.Rules, BossHp = run.BossHp,
            Participants = [new() { AccountId = account,
                MembershipId = run.Participants.Single(p => p.AccountId == account).MembershipId }]
        });
        db.Add(new RaidCharacter
        {
            AccountId = account, RaidRunId = another, DisplayName = "Second", Level = 2, GrowthVersion = 1,
            MaxHp = 18, Attack = 7, Defense = 4, RescueLimit = 1, CurrentHp = 0, Alive = false
        });
        await db.SaveChangesAsync();
        if (await store.MineAsync(another, account, default) is not { CurrentHp: 0, Alive: false } ||
            await store.MineAsync(run.Id, account, default) is not { CurrentHp: 16, Alive: true })
            throw new Exception("HP crossed runs");
        Console.WriteLine("Characters: two runs isolated; outsider, duplicate, HP, rescue and growth constraints passed");

        if (!upgrade) return;
        // Only the disposable upgrade fixture is downgraded, after all other assertions.
        db.ChangeTracker.Clear();
        await db.GetService<IMigrator>().MigrateAsync("20261214144026_AddRaidSettlements");
        await db.Database.MigrateAsync();
        if (await db.RaidCharacters.CountAsync() != 3 ||
            await store.MineAsync(run.Id, account, default) is not { Level: 2, CurrentHp: 18 } ||
            !await db.HabitTargetRevisions.AnyAsync(r => r.WeeklyTargetDays == 2))
            throw new Exception("Upgrade failed to initialize the old rosters or active plans");
        Console.WriteLine("Upgrade: restored three participant profiles across two legacy runs and active targets");
    }
}
