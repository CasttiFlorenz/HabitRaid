using System.Diagnostics;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;
using Microsoft.EntityFrameworkCore.Infrastructure;
using Microsoft.EntityFrameworkCore.Migrations;
using Npgsql;

internal static class RaidNightTests
{
    private static readonly DateOnly Day = new(2026, 12, 14);
    private static readonly DateTimeOffset Midnight = new(2026, 12, 14, 16, 0, 0, TimeSpan.Zero);

    internal static async Task RunAsync(DbContextOptions<HabitRaidDbContext> options, int port, Guid database,
        Guid first, Guid viewer, Guid second, bool upgrade)
    {
        await using var db = new HabitRaidDbContext(options);
        var runs = await db.RaidRuns.AsNoTracking().Include(r => r.Participants).ToArrayAsync();
        var debits = await db.ActionPointLedgerEntries.CountAsync();
        var actions = await db.RaidActions.CountAsync();
        foreach (var run in runs)
        foreach (var member in run.Participants)
        {
            if (!await db.RaidCharacters.AnyAsync(c => c.RaidRunId == run.Id && c.AccountId == member.AccountId))
                db.Add(new RaidCharacter
                {
                    RaidRunId = run.Id, AccountId = member.AccountId, DisplayName = "Adventurer", GrowthVersion = 1,
                    Level = 1, MaxHp = 16, CurrentHp = 16, Attack = 6, Defense = 4, Alive = true, RescueLimit = 1
                });
        }
        await db.SaveChangesAsync();
        db.ChangeTracker.Clear();
        if (upgrade)
        {
            await db.GetService<IMigrator>().MigrateAsync("20261215072311_AddSettlementRewardsAndNotifications");
            await db.Database.MigrateAsync();
            if (await db.RaidNights.AnyAsync() || await db.RaidNightResults.AnyAsync() ||
                await db.RaidCharacters.CountAsync() != 4 || await db.RaidActions.CountAsync() != actions)
                throw new Exception("Night migration changed prior combat history");
        }

        var store = new RaidNightStore(db);
        var original = runs.Single(r => r.Id == first);
        var parallel = runs.Single(r => r.Id == second);
        RaidNightResult[] Results(RaidRun run) => run.Participants.Select(p => new RaidNightResult
        {
            RaidRunId = run.Id, AccountId = p.AccountId, BusinessDate = Day, RuleVersion = run.Rules.RuleVersion,
            Missed = p.AccountId == viewer ? 3 : 0, WeeklyExempt = 2,
            RawDamage = p.AccountId == viewer ? 6 : 0, Mitigated = p.AccountId == viewer ? 4 : 0,
            HpBefore = 16, HpAfter = p.AccountId == viewer ? 14 : 16
        }).ToArray();

        try { await store.StageAsync(original, Day, Midnight, Results(original)[..1]); throw new Exception("Incomplete night"); }
        catch (ArgumentException) { }
        try { await store.StageAsync(original, Day, Midnight.AddSeconds(-1), Results(original)); throw new Exception("Early night"); }
        catch (ArgumentException) { }
        await using (var tx = await db.Database.BeginTransactionAsync())
        {
            var defender = original.Participants.Single(p => p.AccountId != viewer);
            var previous = defender.Contribution;
            db.RaidActions.Add(new RaidAction
            {
                Id = Guid.NewGuid(), RaidRunId = first, AccountId = defender.AccountId, TargetAccountId = viewer,
                Kind = "defense", EffectAmount = 6, PointCost = 1, RequestId = Guid.NewGuid(),
                LedgerEntryId = Guid.NewGuid(), VersionBefore = 500, VersionAfter = 501, CreatedAt = Midnight.AddMinutes(-1)
            });
            await db.SaveChangesAsync();
            if (await RaidShields.ForDay(db, first, Day.AddDays(1)).AnyAsync())
                throw new Exception("Shield carried over past Beijing midnight");
            await store.StageAsync(original, Day, Midnight, Results(original));
            await db.SaveChangesAsync();
            if (!await db.Set<RaidRunParticipant>().AnyAsync(p => p.RaidRunId == first &&
                p.AccountId == defender.AccountId && p.Contribution == previous + 4))
                throw new Exception("Shield credit must match actual mitigation");
            await tx.RollbackAsync();
            defender.Contribution = previous;
        }
        db.ChangeTracker.Clear();
        if (await db.RaidNights.AnyAsync() || await db.RaidNightResults.AnyAsync())
            throw new Exception("Rolled back night persisted");

        await store.StageAsync(original, Day, Midnight, Results(original));
        await store.StageAsync(parallel, Day, Midnight.AddMinutes(5), Results(parallel));
        await db.SaveChangesAsync();
        if (await db.RaidNights.CountAsync() != 2 || await db.RaidNightResults.CountAsync() != 4 ||
            await db.ActionPointLedgerEntries.CountAsync() != debits || await db.RaidActions.CountAsync() != actions ||
            (await store.FindAsync(second, Day, default)) is not { Results.Count: 2 } other ||
            other.Results.Any(r => r.RawDamage != 0) || await store.FindAsync(first, Day.AddDays(-1), default) != null ||
            await store.MineAsync(second, Day, viewer, default) != null ||
            (await store.TeamAsync(second, Day, viewer, default)).Length != 0)
            throw new Exception("Night history crossed dates, rosters or posting boundaries");

        async Task Reject(string state, string sql)
        {
            try { await db.Database.ExecuteSqlRawAsync(sql); }
            catch (PostgresException ex) when (ex.SqlState == state) { return; }
            throw new Exception($"Expected PostgreSQL {state}");
        }
        await Reject("23505", """INSERT INTO "RaidNights" SELECT * FROM "RaidNights" LIMIT 1""");
        await Reject("23505", """INSERT INTO "RaidNightResults" SELECT * FROM "RaidNightResults" LIMIT 1""");
        await Reject("23503", """UPDATE "RaidNightResults" SET "AccountId" = gen_random_uuid()""");
        await Reject("23503", """UPDATE "RaidNightResults" SET "BusinessDate" = "BusinessDate" + 1""");
        await Reject("23514", """UPDATE "RaidNightResults" SET "WeeklyExempt" = -1""");
        await Reject("23514", """UPDATE "RaidNightResults" SET "HpAfter" = 15 WHERE "Missed" = 0""");
        using var recovery = Process.Start(new ProcessStartInfo("dotnet")
        {
            UseShellExecute = false,
            ArgumentList = { typeof(RaidNightTests).Assembly.Location, "--recover-nights",
                port.ToString(), database.ToString(), first.ToString(), viewer.ToString() }
        }) ?? throw new InvalidOperationException("Could not launch night reader");
        await recovery.WaitForExitAsync();
        if (recovery.ExitCode != 0) throw new Exception("Night recovery failed");
    }

    internal static async Task RecoverAsync(DbContextOptions<HabitRaidDbContext> options, Guid run, Guid viewer)
    {
        await using var db = new HabitRaidDbContext(options);
        var store = new RaidNightStore(db);
        var night = await store.FindAsync(run, Day, default);
        var mine = await store.MineAsync(run, Day, viewer, default);
        var team = await store.TeamAsync(run, Day, viewer, default);
        if (night is not { Results.Count: 2 } || night.RecordedAtUtc != Midnight ||
            mine is not { Missed: 3, WeeklyExempt: 2, RuleVersion: 1, RawDamage: 6, Mitigated: 4, HpBefore: 16, HpAfter: 14 } ||
            !team.Select(t => t.Damage).Order().SequenceEqual([0, 2]))
            throw new Exception("Personal details or public damage changed after restart");
        Console.WriteLine($"Night reader {Environment.ProcessId}: two runs, four results, HP 16→14 and 16→16");
    }
}
