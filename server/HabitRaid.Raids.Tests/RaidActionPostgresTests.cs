using System.Diagnostics;
using System.Text.Json;
using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.Habits.Domain;
using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Modules.Squads.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;
using Microsoft.EntityFrameworkCore.Infrastructure;
using Microsoft.EntityFrameworkCore.Migrations;
using Npgsql;

internal static partial class RaidActionPostgresTests
{
    private static readonly DateTimeOffset Start = new(2026, 12, 14, 12, 0, 0, TimeSpan.Zero);

    internal static async Task RunAsync(DbContextOptions<HabitRaidDbContext> options, int port, Guid databaseId, bool upgrade)
    {
        await using var db = new HabitRaidDbContext(options);
        if (upgrade)
            await db.GetService<IMigrator>().MigrateAsync("20261214144026_AddRaidSettlements");
        else
            await db.Database.MigrateAsync();

        var (run, first, second) = await SeedAsync(db, legacy: upgrade);
        await db.Database.MigrateAsync();
        await FundAsync(options, first);
        await FundAsync(options, second);
        var debits = db.ActionPointLedgerEntries.Where(e => e.Direction == "Debit");
        Require(await db.ActionPointLedgerEntries.CountAsync(e => e.Direction == "Credit") == 4,
            "Expected two check-in credits per participant");
        var store = new RaidActionStore(db, new Clock(Start.AddMinutes(1)));
        var initial = await store.FindLatestAsync(run, default);
        Require(initial is { StateVersion: 0, BossHp: 24, Status: "Active", PreparationVersion: 1 }
            && initial.Rules.BossMaxHp == 24 && initial.Participants.Count == 2
            && initial.Participants.All(p => p.Contribution == 0), "Initial frozen run state changed");

        var a = new RaidActionWrite(run, first, Guid.NewGuid(), 0, "Attack", 20, 4, 1, EffectAmount: 4);
        var b = new RaidActionWrite(run, second, a.RequestId, 1, "Attack", 17, 3, 1, EffectAmount: 3);
        var failed = a with { RequestId = Guid.NewGuid() };
        var atDeadline = new RaidActionStore(db, new Clock(Start.AddDays(1)));
        Require(await atDeadline.AppendAsync(a, UnexpectedPosting, default) is null,
            "Action at the exclusive deadline reached posting");
        Require(await store.AppendAsync(a with { TargetAccountId = Guid.NewGuid() }, UnexpectedPosting, default) is null,
            "Target outside this run reached posting");
        Require(await store.AppendAsync(failed, async (ctx, id, write, ct) =>
        {
            await PostAsync(ctx, id, write, ct);
            return null;
        }, default) is null, "Rejected posting was committed");
        Require(await store.FindByRequestAsync(run, first, failed.RequestId, default) is null
            && (await store.FindLatestAsync(run, default)) is { StateVersion: 0, BossHp: 24 }
            && !await debits.AnyAsync() && !await db.RaidIncomeAllocations.AnyAsync()
            && await db.ActionPointAccounts.AllAsync(p => p.Balance == 2), "Rejected posting left a partial write");

        try
        {
            await store.AppendAsync(failed, async (ctx, id, write, ct) =>
            {
                await PostAsync(ctx, id, write, ct);
                return Guid.NewGuid();
            }, default);
            throw new Exception("Accepted an unrelated ledger ID");
        }
        catch (InvalidOperationException error) when (error.Message.Contains("matching point debit"))
        {
            Require(!await db.RaidActions.AnyAsync() && !await debits.AnyAsync() && !await db.RaidIncomeAllocations.AnyAsync()
                && await db.ActionPointAccounts.AllAsync(p => p.Balance == 2)
                && (await store.FindLatestAsync(run, default)) is { StateVersion: 0, BossHp: 24 } rolledBack
                && rolledBack.Participants.All(p => p.Contribution == 0), "An invalid debit left committed state");
        }

        async Task<RaidAction?> AppendAsync(RaidActionWrite write)
        {
            await using var writer = new HabitRaidDbContext(options);
            return await new RaidActionStore(writer, new Clock(Start.AddMinutes(1))).AppendAsync(write, PostAsync, default);
        }

        var competing = a with { AccountId = second };
        var candidates = await Task.WhenAll(AppendAsync(a), AppendAsync(a), AppendAsync(competing));
        Require(candidates.Count(result => result is null) is 1 or 2
            && candidates.OfType<RaidAction>().Select(result => result.Id).Distinct().Count() == 1,
            "Concurrent writes to version zero did not serialize");

        var opening = candidates.OfType<RaidAction>().First();
        var closing = opening.AccountId == first ? b : b with { AccountId = first };
        var final = await AppendAsync(closing) ?? throw new InvalidOperationException("Second player could not act");
        var original = opening.AccountId == first ? a : competing;
        var replay = await store.AppendAsync(original, UnexpectedPosting, default);
        Require(replay?.Id == opening.Id, "Exact replay did not return the original result");
        Require((await atDeadline.AppendAsync(original, UnexpectedPosting, default))?.Id == opening.Id,
            "An already committed result must still be recoverable after the deadline");
        Require(await store.AppendAsync(original with { BossHpAfter = 19 }, UnexpectedPosting, default) is null,
            "A changed request payload was accepted as a replay");
        Require(await store.AppendAsync(a with { RequestId = Guid.NewGuid() }, UnexpectedPosting, default) is null,
            "A stale write reached posting");

        var records = await db.RaidActions.AsNoTracking().OrderBy(row => row.VersionAfter).ToArrayAsync();
        Require(records.Length == 2 && records[0].Id == opening.Id && records[1].Id == final.Id,
            "Replay or concurrent conflict left extra actions");
        foreach (var row in records)
        {
            var ledger = await db.ActionPointLedgerEntries.AsNoTracking().SingleAsync(e => e.Id == row.LedgerEntryId);
            Require(ledger.AccountId == row.AccountId && ledger.RaidRunId == run && ledger.RaidActionId == row.Id
                && ledger.Direction == "Debit" && ledger.Amount == row.PointCost, "Action/debit provenance mismatch");
        }
        Require(await debits.CountAsync() == 2 && await db.RaidIncomeAllocations.CountAsync() == 2
            && await db.ActionPointAccounts.AllAsync(p => p.Balance == 1), "An action charged more than once");

        await RejectAsync("23505", $"""
            UPDATE "RaidActions" SET "AccountId" = {opening.AccountId}, "RequestId" = {opening.RequestId}
            WHERE "Id" = {final.Id}
            """);
        await RejectAsync("23505", $"""
            UPDATE "RaidActions" SET "VersionBefore" = 0, "VersionAfter" = 1 WHERE "Id" = {final.Id}
            """);
        await RejectAsync("23505", $"""
            UPDATE "RaidActions" SET "LedgerEntryId" = {opening.LedgerEntryId} WHERE "Id" = {final.Id}
            """);
        await RejectAsync("23514", $"""
            UPDATE "RaidActions" SET "VersionAfter" = 5 WHERE "Id" = {final.Id}
            """);
        await RejectAsync("23503", $"""
            UPDATE "RaidActions" SET "AccountId" = {Guid.NewGuid()} WHERE "Id" = {final.Id}
            """);

        using var recovery = Process.Start(new ProcessStartInfo("dotnet")
        {
            UseShellExecute = false,
            ArgumentList = { typeof(RaidActionPostgresTests).Assembly.Location, "--recover-actions",
                port.ToString(), databaseId.ToString(), run.ToString() }
        }) ?? throw new InvalidOperationException("Could not start action recovery process");
        await recovery.WaitForExitAsync();
        Require(recovery.ExitCode == 0, "A new process failed to recover the raid action history");
        await PostingServiceTests.DebitsAsync(options, run, first, new Clock(Start.AddMinutes(2)));
        var parallelRun = await SeedAsync(db, "night");
        await RaidNightTests.RunAsync(options, port, databaseId, run, first, parallelRun.Run, upgrade);

        await db.SquadMemberships.Where(m => m.AccountId == first).ExecuteUpdateAsync(set =>
            set.SetProperty(m => m.EndedAtUtc, Start.AddHours(1).UtcDateTime)
               .SetProperty(m => m.EndReason, "AccountDeleted"));
        await db.ActionPointLedgerEntries.Where(e => e.AccountId == first).ExecuteDeleteAsync();
        await db.ActionPointAccounts.Where(e => e.AccountId == first).ExecuteDeleteAsync();
        await db.DailyCheckIns.Where(c => c.AccountId == first).ExecuteDeleteAsync();
        var habits = db.Habits.Where(h => h.AccountId == first);
        await db.CheckInPlans.Where(p => habits.Select(h => h.Id).Contains(p.HabitId)).ExecuteDeleteAsync();
        await habits.ExecuteDeleteAsync();
        await db.Accounts.Where(e => e.Id == first).ExecuteDeleteAsync();
        await CheckRecoveryAsync(options, run);
        Require(!await db.Accounts.AnyAsync(e => e.Id == first) &&
            !await db.ActionPointLedgerEntries.AnyAsync(e => e.AccountId == first), "Personal records were retained");
        await CheckWithdrawalAsync(options, db);
        await CheckSettlementIncomeAsync(options, db);
        await CheckSettlementRecoveryAsync(options, db, port, databaseId);
        Console.WriteLine($"Raid actions {(upgrade ? "legacy upgrade" : "empty database")}: two debits, version 0→1→2, HP 24→20→17, replay and rollback verified");

        async Task RejectAsync(string state, FormattableString sql)
        {
            try { await db.Database.ExecuteSqlInterpolatedAsync(sql); }
            catch (PostgresException error) when (error.SqlState == state) { return; }
            throw new InvalidOperationException($"Expected PostgreSQL error {state}");
        }
    }

    private static async Task CheckWithdrawalAsync(DbContextOptions<HabitRaidDbContext> options, HabitRaidDbContext db)
    {
        var (run, owner, _) = await SeedAsync(db, "withdrawal");
        await FundAsync(options, owner);
        var ids = await db.DailyCheckIns.Where(c => c.AccountId == owner).OrderBy(c => c.CheckInDate)
            .Select(c => c.Id).ToArrayAsync();
        var entries = db.ActionPointLedgerEntries.Where(e => e.AccountId == owner);
        var balance = db.ActionPointAccounts.Where(a => a.AccountId == owner);
        var first = db.DailyCheckIns.Where(c => c.Id == ids[0]);
        var last = db.DailyCheckIns.Where(c => c.Id == ids[1]);
        var clock = new Clock(Start.AddMinutes(2));

        async Task<CheckInResult<WithdrawCheckInResponse>> Withdraw(Guid id)
        {
            await using var connection = new HabitRaidDbContext(options);
            return await new CheckInService(connection, clock).WithdrawAsync(owner, id, default);
        }

        var cached = await first.SingleAsync();
        await first.ExecuteUpdateAsync(update => update.SetProperty(c => c.SettledAtUtc, clock.GetUtcNow().UtcDateTime));
        var rejected = await new CheckInService(db, clock).WithdrawAsync(owner, ids[0], default);
        Require(cached.SettledAtUtc is null && rejected.Error?.ErrorCode == "check_in_already_settled" &&
            await first.AnyAsync(c => c.Status == "Valid" && c.SettledAtUtc != null) &&
            await balance.AnyAsync(a => a.Balance == 2) && await entries.CountAsync() == 2,
            "Withdrawal changed a settled check-in, its balance or ledger");
        await first.ExecuteUpdateAsync(update => update.SetProperty(c => c.SettledAtUtc, (DateTime?)null));

        // Isolate the low-balance rule on an otherwise unspent credit.
        await balance.ExecuteUpdateAsync(update => update.SetProperty(a => a.Balance, 0));
        Require((await Withdraw(ids[0])).Error?.ErrorCode == "insufficient_action_point_balance" &&
            await first.AnyAsync(c => c.Status == "Valid") && await balance.AnyAsync(a => a.Balance == 0) &&
            await entries.CountAsync() == 2, "Underfunded withdrawal left partial changes");
        await balance.ExecuteUpdateAsync(update => update.SetProperty(a => a.Balance, 2));
        var initial = await Withdraw(ids[0]);
        Require(initial.Value is { Status: "Withdrawn", PointsReversed: 1, ActionPointBalance: 1 } &&
            (await Withdraw(ids[0])).Value == initial.Value && await entries.CountAsync() == 3,
            "Unspent income was not withdrawn exactly once");

        using var gate = new Barrier(2);
        var action = Guid.NewGuid();
        var withdrawal = Task.Run(async () =>
        {
            Require(gate.SignalAndWait(TimeSpan.FromSeconds(10)), "Withdrawal race did not start");
            return await Withdraw(ids[1]);
        });
        var spending = Task.Run(async () =>
        {
            await using var connection = new HabitRaidDbContext(options);
            await using var transaction = await connection.Database.BeginTransactionAsync();
            Require(gate.SignalAndWait(TimeSpan.FromSeconds(10)), "Debit race did not start");
            var result = await new CheckInService(connection, clock).DebitRaidAsync(owner, run, action, 1, default);
            await transaction.CommitAsync();
            return result;
        });
        await Task.WhenAll(withdrawal, spending);

        var debitWon = spending.Result.Status == RaidDebitStatus.Posted;
        Require(await balance.AnyAsync(a => a.Balance == 0) && await entries.CountAsync() == 4 &&
            (debitWon
                ? withdrawal.Result.Error?.ErrorCode == "check_in_already_spent" &&
                    await last.AnyAsync(c => c.Status == "Valid") &&
                    (await new CheckInService(db, clock).ActionIncomeAsync(owner, run, action, default)).Single().CheckInId == ids[1]
                : spending.Result.Status == RaidDebitStatus.InsufficientBalance &&
                    withdrawal.Result.Value is { Status: "Withdrawn", PointsReversed: 1, ActionPointBalance: 0 } &&
                    await last.AnyAsync(c => c.Status == "Withdrawn") && !await entries.AnyAsync(e => e.RaidActionId == action)),
            "Last point was lost or debited by both withdrawal and action");
        Console.WriteLine($"Withdrawal: replay, settled and underfunded unchanged, last point won by {(debitWon ? "action" : "withdrawal")}");
    }

    internal static async Task CheckRecoveryAsync(DbContextOptions<HabitRaidDbContext> options, Guid run)
    {
        await using var db = new HabitRaidDbContext(options);
        var store = new RaidActionStore(db, TimeProvider.System);
        var latest = await store.FindLatestAsync(run, default);
        var history = await db.RaidActions.AsNoTracking().Where(row => row.RaidRunId == run)
            .OrderBy(row => row.VersionAfter).ToArrayAsync();
        Require(latest is { StateVersion: 2, BossHp: 17 } && history.Length == 2
            && history[0] is { VersionBefore: 0, VersionAfter: 1, BossHpBefore: 24, BossHpAfter: 20,
                ContributionBefore: 0, ContributionAfter: 4, EffectAmount: 4 }
            && history[1] is { VersionBefore: 1, VersionAfter: 2, BossHpBefore: 20, BossHpAfter: 17,
                ContributionBefore: 0, ContributionAfter: 3, EffectAmount: 3 }
            && history[0].AccountId != history[1].AccountId && latest.Participants.Count == 2,
            "Recovery lost the ordered HP or contribution history");
        foreach (var row in history)
        {
            var restored = await store.FindByRequestAsync(run, row.AccountId, row.RequestId, default);
            Require(restored is not null && restored.Id == row.Id && restored.LedgerEntryId == row.LedgerEntryId
                && latest!.Participants.Single(p => p.AccountId == row.AccountId).Contribution == row.ContributionAfter,
                "Recovery lost request identity, debit identity or personal contribution");
        }
    }

    private static async Task<Guid?> PostAsync(HabitRaidDbContext db, Guid action, RaidActionWrite write, CancellationToken ct)
    {
        var service = new CheckInService(db, new Clock(Start.AddMinutes(1)));
        return (await service.DebitRaidAsync(write.AccountId, write.RaidRunId, action, write.PointCost, ct)).LedgerEntryId;
    }

    private static Task<Guid?> UnexpectedPosting(HabitRaidDbContext db, Guid action, RaidActionWrite write, CancellationToken ct) =>
        throw new InvalidOperationException("Replay or stale write invoked posting");

    // #171 requires each action debit to draw from real check-in income.
    private static async Task FundAsync(DbContextOptions<HabitRaidDbContext> options, Guid account)
    {
        var habit = Guid.NewGuid();
        var created = Start.AddDays(-2).UtcDateTime;
        await using var db = new HabitRaidDbContext(options);
        db.Add(new Habit { Id = habit, AccountId = account, Name = "Read", CreatedAtUtc = created });
        db.Add(new CheckInPlan
        {
            Id = Guid.NewGuid(), HabitId = habit, Version = 1, Method = "Count", WeeklyTargetDays = 2,
            TargetCount = 1, TargetUnit = "page", CreatedAtUtc = created
        });
        await db.SaveChangesAsync();
        foreach (var day in new[] { -1, 0 })
        {
            var service = new CheckInService(db, new Clock(Start.AddDays(day)));
            var result = await service.SubmitAsync(account, habit, new(Guid.NewGuid(), 1, 1, "page", null), default);
            Require(result.Status == 201 && result.Value?.PointsAwarded == 1, "Missing check-in income");
            db.ChangeTracker.Clear();
        }
    }

    private static async Task<(Guid Run, Guid First, Guid Second)> SeedAsync(HabitRaidDbContext db,
        string prefix = "actions", bool legacy = false)
    {
        var definition = (await new RaidCatalog(db).ListAvailableAsync(default)).Single();
        var rule = definition.Rules;
        var squad = new Squad { Id = Guid.NewGuid(), Name = "Action squad", Description = "",
            MemberLimit = 5, CreatedAtUtc = Start.UtcDateTime };
        var preparation = new RaidPreparation { Id = Guid.NewGuid(), SquadId = squad.Id, CurrentVersion = 1, IsClosed = true };
        await using var legacyRoster = legacy ? await db.Database.BeginTransactionAsync() : null;
        if (legacy)
            await db.Database.ExecuteSqlInterpolatedAsync($"""
                INSERT INTO "Squads" ("Id","Name","Description","Visibility","MemberLimit","Status","Version","CreatedAtUtc")
                VALUES ({squad.Id},{squad.Name},'','public',5,'Active',1,{squad.CreatedAtUtc})
                """);
        else
            db.Add(squad);
        db.AddRange(preparation, new RaidPreparationVersion
        {
            RaidPreparationId = preparation.Id, Version = 1, RaidRuleVersionId = rule.Id, CreatedAt = Start,
            Objective = "defeat-boss", Difficulty = "hard", DurationMinutes = 1440
        });
        var owners = Enumerable.Range(0, 2).Select(index => new Account
        {
            Id = Guid.NewGuid(), Email = $"{prefix}-{index}@example.test", PasswordHash = "fixture"
        }).ToArray();
        db.AddRange(owners);
        var roster = owners.Select((owner, i) => new SquadMembership
        {
            Id = Guid.NewGuid(), SquadId = squad.Id, AccountId = owner.Id,
            Role = i == 1 ? "Leader" : "Member", JoinedAtUtc = Start.UtcDateTime
        }).ToArray();
        db.AddRange(roster);
        await db.SaveChangesAsync();
        if (legacyRoster != null) await legacyRoster.CommitAsync();

        var run = Guid.NewGuid();
        var rules = JsonSerializer.Serialize(new RaidRunRules(squad.Id, squad.Name, definition.Template.Id,
            definition.Template.Code, definition.Template.Name, rule.Id, rule.Version, "defeat-boss", "hard", 1440,
            rule.MinimumPlayers, rule.MinimumLevel, 24, 2, definition.Boss.DamagePerMiss, definition.Boss.NightDamageCap,
            rule.AttackCost, rule.DefenseCost, rule.SupportCost, rule.RescueCost, rule.VictoryExperience, rule.VictoryItemId));
        // Use only #170 columns so this fixture runs before the action migration as well as on an empty migrated schema.
        await db.Database.ExecuteSqlInterpolatedAsync($"""
            INSERT INTO "RaidRuns" ("Id","RaidPreparationId","PreparationVersion","StartedAt","EndsAt","BossHp","Status","Rules")
            VALUES ({run},{preparation.Id},1,{Start},{Start.AddDays(1)},24,'Active',CAST({rules} AS jsonb))
            """);
        foreach (var member in roster)
            await db.Database.ExecuteSqlInterpolatedAsync($"""
                INSERT INTO "RaidRunParticipants" ("RaidRunId","AccountId","MembershipId","Contribution")
                VALUES ({run},{member.AccountId},{member.Id},0)
                """);
        return (run, owners[0].Id, owners[1].Id);
    }

    private static void Require(bool condition, string message)
    {
        if (!condition) throw new InvalidOperationException(message);
    }

    private sealed class Clock(DateTimeOffset instant) : TimeProvider
    {
        public override DateTimeOffset GetUtcNow() => instant;
    }
}
