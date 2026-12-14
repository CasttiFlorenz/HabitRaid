using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;
using Microsoft.EntityFrameworkCore.Infrastructure;
using Microsoft.EntityFrameworkCore.Migrations;
using Npgsql;

if (args is ["--balance"])
{
    RaidBalanceSimulation.Run();
    return;
}

RaidPreparationRulesTests.Run();
if (args is ["--unit"]) return;
var port = int.Parse(args.Single());
foreach (var upgrade in new[] { false, true })
{
    var options = new DbContextOptionsBuilder<HabitRaidDbContext>()
        .UseNpgsql($"Host=127.0.0.1;Port={port};Username=postgres;Password=disposable;Database=raid_test_{Guid.NewGuid():N}")
        .Options;
    await using var db = new HabitRaidDbContext(options);
    if (upgrade)
    {
        await db.GetService<IMigrator>().MigrateAsync("20261214105008_AddSquadJoinRequests");
        await db.Database.ExecuteSqlRawAsync("""
            INSERT INTO "Accounts" ("Id","Email","PasswordHash")
            VALUES (gen_random_uuid(),'legacy@example.test','fixture');
            """);
    }

    await db.Database.MigrateAsync();
    await db.Database.MigrateAsync();
    if (upgrade && !await db.Accounts.AnyAsync(a => a.Email == "legacy@example.test"))
        throw new Exception("Lost legacy account");

    await RaidSnapshotPostgresTests.RunAsync(options, db, upgrade);

    var catalog = new RaidCatalog(db);
    var first = (await catalog.ListAvailableAsync(default)).Single();
    await RaidIncomeTests.RunAsync(options, first);
    if (first.Template.Name != "Habits守护者" || first.Rules is not
        { Version: 1, MinimumPlayers: 2, MinimumLevel: 1, DurationMinutes: 1440, AttackCost: 1,
          DefenseCost: 1, SupportCost: 1, RescueCost: 1, VictoryExperience: 10, VictoryItemId: "leaf" }
        || first.Boss is not { MaxHp: 12, Defense: 1, DamagePerMiss: 2, NightDamageCap: 20 }
        || await db.RaidBossRules.CountAsync() != 1 || await db.RaidRuleVersions.CountAsync() != 1)
        throw new Exception("Unexpected seed configuration");

    async Task Reject(string sql, string state)
    {
        try { await db.Database.ExecuteSqlRawAsync(sql); }
        catch (PostgresException error) when (error.SqlState == state) { return; }
        throw new Exception($"Expected PostgreSQL error {state}");
    }

    const string publish = """
        INSERT INTO "RaidRuleVersions"
        ("Id","RaidTemplateId","RaidBossRuleId","Version","DurationMinutes","MinimumPlayers","MinimumLevel",
         "AttackCost","DefenseCost","SupportCost","RescueCost","VictoryExperience","VictoryItemId")
        SELECT gen_random_uuid(),"RaidTemplateId","RaidBossRuleId",2,720,2,1,1,1,1,1,15,'leaf'
        FROM "RaidRuleVersions" WHERE "Version" = 1
        """;
    await Reject(publish.Replace("720", "0"), "23514");
    await Reject(publish.Replace(",\"RaidBossRuleId\",2", ",gen_random_uuid(),2"), "23503");
    await db.Database.ExecuteSqlRawAsync(publish);
    await Reject(publish, "23505");
    await Reject("""UPDATE "RaidBossRules" SET "MaxHp" = 50""", "23514");
    await Reject("""DELETE FROM "RaidRuleVersions" WHERE "Version" = 1""", "23514");
    var latest = (await catalog.ListAvailableAsync(default)).Single();
    if (latest.Rules.Version != 2 || latest.Rules.DurationMinutes != 720)
        throw new Exception("Latest version not selected");
    await db.Database.ExecuteSqlRawAsync("""UPDATE "RaidTemplates" SET "Enabled" = false""");
    var prior = await catalog.FindAsync(first.Template.Id, 1, default);
    if ((await catalog.ListAvailableAsync(default)).Count != 0 || prior?.Rules.DurationMinutes != 1440)
        throw new Exception("Disabled template selection or history failed");
    Console.WriteLine($"{(upgrade ? "Upgrade" : "Empty")}: seed, constraints and version history passed");
}
