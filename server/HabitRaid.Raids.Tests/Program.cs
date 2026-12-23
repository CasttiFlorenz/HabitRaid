using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;
using Microsoft.EntityFrameworkCore.Infrastructure;
using Microsoft.EntityFrameworkCore.Migrations;
using Npgsql;

if (args is ["--offline-midnight", var offlineConnection, var offlineReport])
{
    await OfflineMidnightTests.RunAsync(offlineConnection, offlineReport);
    return;
}

if (args is ["--night-acceptance", var nightConnection, var nightReport])
{
    await NightAcceptanceTests.RunAsync(nightConnection, nightReport);
    return;
}

if (args is ["--opening-acceptance", var openingConnection, var openingReport])
{
    await OpeningAcceptanceTests.RunAsync(openingConnection, openingReport);
    return;
}

if (args is ["--spend-withdrawal", var connection, var reportPath])
{
    await RaidActionPostgresTests.SpendWithdrawalRegressionAsync(connection, reportPath);
    return;
}

if (args is ["--profile-grant", var dbPort, var profileRecipient, var reward, var points])
{
    // Only the loopback database created by the disposable Compose acceptance project.
    var options = new DbContextOptionsBuilder<HabitRaidDbContext>()
        .UseNpgsql($"Host=127.0.0.1;Port={int.Parse(dbPort)};Username=habitraid;Password=data-model-test-only;Database=habitraid")
        .Options;
    await using var db = new HabitRaidDbContext(options);
    var id = Guid.Parse(profileRecipient);
    if (!await db.Accounts.AnyAsync(a => a.Id == id && a.Email.EndsWith("@example.test")))
        throw new InvalidOperationException("Expected an isolated test account.");
    await using var tx = await db.Database.BeginTransactionAsync();
    var change = await new HabitRaid.Api.Modules.Rewards.Application.ExperienceService(db, TimeProvider.System)
        .PostAsync(id, Guid.Parse(reward), long.Parse(points), 1, default);
    await tx.CommitAsync();
    Console.WriteLine(change.Added ? "posted" : "replayed");
    return;
}

if (args is ["--balance"])
{
    RaidBalanceSimulation.Run();
    return;
}

static DbContextOptions<HabitRaidDbContext> TestDatabase(int port, Guid id) =>
    new DbContextOptionsBuilder<HabitRaidDbContext>()
        .UseNpgsql($"Host=127.0.0.1;Port={port};Username=postgres;Password=disposable;Database=raid_test_{id:N}")
        .Options;

if (args is ["--ready", var readyPort])
{
    foreach (var upgrade in new[] { false, true })
        await ReadyIssuePostgresTests.RunAsync(TestDatabase(int.Parse(readyPort), Guid.NewGuid()), upgrade);
    return;
}

if (args is ["--recover", var testPort, var databaseId, var runId])
{
    await RaidPostingTests.CheckRecoveryAsync(
        TestDatabase(int.Parse(testPort), Guid.Parse(databaseId)), Guid.Parse(runId), SettlementPhase.Pending);
    Console.WriteLine($"Recovered pending settlement {runId} in process {Environment.ProcessId}");
    return;
}

if (args is ["--recover-actions", var actionPort, var actionDatabase, var actionRun])
{
    await RaidActionPostgresTests.CheckRecoveryAsync(
        TestDatabase(int.Parse(actionPort), Guid.Parse(actionDatabase)), Guid.Parse(actionRun));
    Console.WriteLine($"Recovered raid actions for {actionRun} in process {Environment.ProcessId}");
    return;
}

if (args is ["--recover-nights", var nightPort, var nightDb, var nightRun, var viewer])
{
    await RaidNightTests.RecoverAsync(TestDatabase(int.Parse(nightPort), Guid.Parse(nightDb)),
        Guid.Parse(nightRun), Guid.Parse(viewer));
    return;
}

if (args is ["--recover-notifications", var notificationPort, var dbId, var notificationId, var recipient])
{
    await SettlementOutputTests.RecoverAsync(TestDatabase(int.Parse(notificationPort), Guid.Parse(dbId)),
        Guid.Parse(notificationId), Guid.Parse(recipient));
    return;
}

if (args is ["--recover-settlement", var settlementPort, var settlementDb, var settlementRun])
{
    await using var db = new HabitRaidDbContext(TestDatabase(int.Parse(settlementPort), Guid.Parse(settlementDb)));
    var completed = RaidActionPostgresTests.NewSettlementService(db, TimeProvider.System)
        .ProcessAsync(Guid.Parse(settlementRun), default);
    Console.WriteLine($"Settlement worker {Environment.ProcessId}: {(await completed ? "completed" : "already claimed")}");
    return;
}

LevelProgressTests.Run();
PostingServiceTests.Rules();
RaidPreparationRulesTests.Run();
RaidOpeningRulesTests.Run();
RaidRiskTests.Rules();
RaidRewardRulesTests.Run();
if (args is ["--unit"]) return;
var port = int.Parse(args.Single());
await RaidRiskTests.RunAsync(TestDatabase(port, Guid.NewGuid()));
await RaidRiskTests.RunAsync(TestDatabase(port, Guid.NewGuid()), raceDeadline: true);
await RaidOpeningTests.RunAsync(TestDatabase(port, Guid.NewGuid()));
foreach (var upgrade in new[] { false, true })
{
    var actionDatabaseId = Guid.NewGuid();
    await RaidActionPostgresTests.RunAsync(TestDatabase(port, actionDatabaseId), port, actionDatabaseId, upgrade);

    var databaseIdForTest = Guid.NewGuid();
    var options = TestDatabase(port, databaseIdForTest);
    await using var db = new HabitRaidDbContext(options);
    if (upgrade)
    {
        await db.GetService<IMigrator>().MigrateAsync("20261214105008_AddSquadJoinRequests");
        await db.Database.ExecuteSqlRawAsync("""
            INSERT INTO "Accounts" ("Id","Email","PasswordHash")
            VALUES (gen_random_uuid(),'legacy@example.test','fixture');
            """);
        await CheckInUpgradeTests.RunAsync(db);
    }

    await db.Database.MigrateAsync();
    await db.Database.MigrateAsync();
    if (upgrade && !await db.Accounts.AnyAsync(a => a.Email == "legacy@example.test"))
        throw new Exception("Lost legacy account");

    await BeijingCalendarTests.RunAsync(options);
    await RaidSnapshotPostgresTests.RunAsync(options, db, upgrade);

    var catalog = new RaidCatalog(db);
    var first = (await catalog.ListAvailableAsync(default)).Single();
    await RaidIncomeTests.RunAsync(options, first);
    await RaidPostingTests.RunAsync(options, port, databaseIdForTest);
    if (first.Template.Name != "Habits守护者" || first.Rules is not
        { Version: 1, MinimumPlayers: 2, MinimumLevel: 1, DurationMinutes: 1440, AttackCost: 1,
          DefenseCost: 1, SupportCost: 1, RescueCost: 1, VictoryExperience: 10, VictoryItemId: "leaf" }
        || first.Boss is not { MaxHp: 12, Defense: 1, DamagePerMiss: 2, NightDamageCap: 20 }
        || RaidBalance.Get(first).AssetKey != "habits-guardian" || first.Boss.Difficulties.Count != 2
        || await db.RaidBossRules.CountAsync() != 1 || await db.RaidRuleVersions.CountAsync() != 1)
        throw new Exception("Unexpected seed configuration");

    async Task Reject(string sql, string state)
    {
        try { await db.Database.ExecuteSqlRawAsync(sql); }
        catch (PostgresException error) when (error.SqlState == state) { return; }
        throw new Exception($"Expected PostgreSQL error {state}");
    }

    await Reject("""
        INSERT INTO "RaidTemplates" VALUES (gen_random_uuid(), 'another-boss', 'Another', true)
        """, "23514");
    await Reject("""UPDATE "RaidBossDifficulties" SET "BaseHpBonus" = 99""", "23514");
    var frozen = await db.RaidRuns.AsNoTracking().SingleAsync();
    var newBoss = new RaidBossRule
    {
        Id = Guid.NewGuid(), AssetKey = "habits-guardian-v2", BalanceVersion = 1, NightFormula = "capped-linear-v1",
        MaxHp = 15, Defense = 1, DamagePerMiss = 3, NightDamageCap = 22,
        Difficulties = [
            new() { Code = "normal", BaseHpBonus = 5, HpPerExtraPlayer = 10 },
            new() { Code = "hard", BaseHpBonus = 15, HpPerExtraPlayer = 12, DefenseBonus = 2 }
        ]
    };
    db.Add(newBoss);
    await db.SaveChangesAsync();
    const string publish = """
        INSERT INTO "RaidRuleVersions"
        ("Id","RaidTemplateId","RaidBossRuleId","Version","DurationMinutes","MinimumPlayers","MinimumLevel",
         "AttackCost","DefenseCost","SupportCost","RescueCost","VictoryExperience","VictoryItemId")
        SELECT gen_random_uuid(),"RaidTemplateId","RaidBossRuleId",2,720,2,1,1,1,1,1,15,'leaf'
        FROM "RaidRuleVersions" WHERE "Version" = 1
        """;
    await Reject(publish.Replace("720", "0"), "23514");
    await Reject(publish.Replace(",\"RaidBossRuleId\",2", ",gen_random_uuid(),2"), "23503");
    db.Add(new RaidRuleVersion
    {
        Id = Guid.NewGuid(), RaidTemplateId = first.Template.Id, RaidBossRuleId = newBoss.Id,
        Version = 2, DurationMinutes = 720, MinimumPlayers = 2, MinimumLevel = 1,
        AttackCost = 1, DefenseCost = 1, SupportCost = 1, RescueCost = 1,
        VictoryExperience = 15, VictoryItemId = "leaf"
    });
    await db.SaveChangesAsync();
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
    var restored = await db.RaidRuns.AsNoTracking().SingleAsync();
    var v2 = RaidBalance.Get(latest);
    var v1 = RaidBalance.Get(prior);
    if (v2.AssetKey != "habits-guardian-v2" || v2.BossStats("hard", 2) != (30, 3) || v2.NightDamage(3) != 9 ||
        v1.BossStats("hard", 2) != (24, 2) || v1.NightDamage(3) != 6 || frozen.Rules != restored.Rules ||
        restored.Rules.RaidRuleVersionId != prior.Rules.Id || restored.Rules.BossMaxHp != 24)
        throw new Exception("Published v2 overwrote a v1 configuration or run");
    await RaidAttendanceTests.RunAsync(options);
    await RaidCharacterTests.RunAsync(options, upgrade);
    await RaidIncomeAllocationTests.RunAsync(options, upgrade);
    await SettlementOutputTests.RunAsync(options, upgrade, port, databaseIdForTest);
    await PostingServiceTests.ExperienceAsync(options);
    Console.WriteLine($"{(upgrade ? "Upgrade" : "Empty")}: one template, v2 hard HP 30, v1 and frozen run HP 24");
}
