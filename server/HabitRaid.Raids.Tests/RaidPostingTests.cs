using System.Diagnostics;
using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.CheckIns.Domain;
using HabitRaid.Api.Modules.Habits.Domain;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Modules.Rewards.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;
using Npgsql;

internal static class RaidPostingTests
{
    private sealed class Clock(DateTimeOffset instant) : TimeProvider
    {
        public override DateTimeOffset GetUtcNow() => instant;
    }

    internal static async Task CheckRecoveryAsync(
        DbContextOptions<HabitRaidDbContext> options, Guid runId, SettlementPhase phase)
    {
        await using var reader = new HabitRaidDbContext(options);
        var store = new RaidSettlementStore(reader);
        var pending = await store.UnfinishedAsync(default);
        var saved = await store.FindAsync(runId, default);
        var account = await reader.Accounts.Where(a => a.Email == "snapshot-0@example.test").Select(a => a.Id).SingleAsync();
        if (!pending.SequenceEqual([runId]) || saved?.Phase != phase || saved.CompletedAtUtc != null ||
            saved.Reason != RaidEndReason.Timeout || saved.Contributions.Count != 2 ||
            saved.Contributions.Single(c => c.AccountId == account).Contribution != 7 ||
            saved.Contributions.Single(c => c.AccountId != account).Contribution != 0)
            throw new Exception("Lost pending work or frozen contributions after reconnect");
    }

    internal static async Task RunAsync(DbContextOptions<HabitRaidDbContext> options, int port, Guid databaseId)
    {
        await using var db = new HabitRaidDbContext(options);
        var run = await db.RaidRuns.AsNoTracking().Include(r => r.Participants).SingleAsync();
        var account = await db.Accounts.Where(a => a.Email == "snapshot-0@example.test").Select(a => a.Id).SingleAsync();
        var other = await db.Accounts.Where(a => a.Email == "calendar@example.test").Select(a => a.Id).SingleAsync();

        async Task Reject(string code, Action<HabitRaidDbContext> stage)
        {
            await using var invalid = new HabitRaidDbContext(options);
            stage(invalid);
            try { await invalid.SaveChangesAsync(); }
            catch (DbUpdateException error) when (error.InnerException is PostgresException pg && pg.SqlState == code)
            {
                return;
            }
            throw new Exception($"Expected database error {code}");
        }

        var curve = await db.ReadThresholdsAsync(1, default);
        if (!curve.Select(t => t.MinimumExperience).SequenceEqual([0L, 10L, 30L, 60L, 100L]) ||
            !curve.Select(t => t.Level).SequenceEqual([1, 2, 3, 4, 5]))
            throw new Exception("Expected a single ordered v1 curve after two migrations");
        var source = Guid.NewGuid();
        ExperienceEntry Grant(Guid owner) => new()
        {
            AccountId = owner, SourceId = source, Amount = 10, RuleVersion = 1, PostedAtUtc = run.EndsAt
        };
        foreach (var owner in new[] { account, other })
            db.AddRange(new UserProgress { AccountId = owner, Level = 2, Experience = 10 }, Grant(owner));
        await db.SaveChangesAsync();
        await Reject("23505", ctx => ctx.Add(Grant(account)));
        await Reject("23503", ctx => ctx.Add(new ExperienceEntry
        {
            AccountId = account, SourceId = Guid.NewGuid(), Amount = 10, RuleVersion = 99, PostedAtUtc = run.EndsAt
        }));
        if (await db.ExperienceEntries.CountAsync(e => e.SourceId == source && e.Amount == 10 && e.RuleVersion == 1) != 2)
            throw new Exception("A shared reward source must be unique per account");
        Console.WriteLine("Experience: one curve, two accounts share a source, duplicate 23505, missing version 23503");

        var habit = Guid.NewGuid();
        db.Add(new Habit { Id = habit, AccountId = account, Name = "Read", CreatedAtUtc = run.StartedAt.UtcDateTime });
        db.Add(new CheckInPlan
        {
            Id = Guid.NewGuid(), HabitId = habit, Version = 1, Method = "Count", TargetCount = 1,
            TargetUnit = "page", WeeklyTargetDays = 2, CreatedAtUtc = run.StartedAt.UtcDateTime
        });
        await db.SaveChangesAsync();
        var service = new CheckInService(db, new Clock(run.StartedAt.AddMinutes(1)));
        Task<CheckInResult<CheckInResponse>> Earn() =>
            service.SubmitAsync(account, habit, new(Guid.NewGuid(), 1, 1, "page", null), default);
        var original = (await Earn()).Value!;
        await service.WithdrawAsync(account, original.Id, default);
        var credit = (await Earn()).Value!;
        var action = Guid.NewGuid();
        ActionPointLedgerEntry Spend(Guid owner, Guid? actionId, Guid? checkIn = null, string direction = "Debit") => new()
        {
            Id = Guid.NewGuid(), AccountId = owner, RaidRunId = run.Id, RaidActionId = actionId, CheckInId = checkIn,
            Amount = 1, RuleVersion = 1, Reason = "RaidAction", Direction = direction,
            PostedAtUtc = run.StartedAt.AddMinutes(2).UtcDateTime
        };
        await Reject("23514", ctx => ctx.Add(new ActionPointLedgerEntry
        {
            Id = Guid.NewGuid(), AccountId = account, Amount = 1, RuleVersion = 1, Reason = "RaidAction",
            Direction = "Debit", PostedAtUtc = run.StartedAt.UtcDateTime
        }));
        await Reject("23514", ctx => ctx.Add(Spend(account, null)));
        await Reject("23514", ctx => ctx.Add(Spend(account, Guid.Empty)));
        await Reject("23514", ctx => ctx.Add(Spend(account, action, credit.Id)));
        await Reject("23514", ctx => ctx.Add(Spend(account, action, direction: "Credit")));
        await Reject("23503", ctx => ctx.Add(Spend(other, action)));
        await using (var tx = await db.Database.BeginTransactionAsync())
        {
            await db.ActionPointAccounts.Where(a => a.AccountId == account).ExecuteUpdateAsync(
                set => set.SetProperty(a => a.Balance, a => a.Balance - 1));
            db.Add(Spend(account, action));
            await db.SaveChangesAsync();
            await tx.CommitAsync();
        }
        await Reject("23505", ctx => ctx.Add(Spend(account, action)));
        var rows = (await service.LedgerAsync(account, 1, 10, default)).Value!.Items;
        if (rows.Length != 4 || rows.Count(e => e.Reason == "CheckInCompleted") != 2 ||
            rows.Single(e => e.Reason == "CheckInWithdrawn").CheckInId != original.Id ||
            rows.Single(e => e.RaidActionId == action) is not { CheckInId: null, Reason: "RaidAction" } spend ||
            spend.RaidRunId != run.Id || rows.Sum(e => e.Direction == "Credit" ? e.Amount : -e.Amount) != 0 ||
            (await service.BalanceAsync(account, default)).Balance != 0)
            throw new Exception("Posting provenance or balance mismatch");
        Console.WriteLine("Ledger: +1 -1 +1 -1 = 0, invalid sources 23514, outsider 23503, duplicate action 23505");

        await db.Set<RaidRunParticipant>().Where(p => p.RaidRunId == run.Id && p.AccountId == account)
            .ExecuteUpdateAsync(set => set.SetProperty(p => p.Contribution, 7));
        await db.RaidRuns.Where(r => r.Id == run.Id).ExecuteUpdateAsync(set => set.SetProperty(r => r.Status, "Ended"));
        var ended = (await new RaidSnapshotStore(db, TimeProvider.System).FindAsync(run.Id, default))!;
        var result = new RaidSettlementStore(db).Stage(ended, RaidEndReason.Timeout, run.EndsAt);
        await db.SaveChangesAsync();
        await Reject("23505", ctx => new RaidSettlementStore(ctx).Stage(ended, RaidEndReason.Timeout, run.EndsAt));
        await Reject("23514", ctx =>
        {
            var bad = ctx.RaidSettlements.Single();
            bad.Phase = SettlementPhase.Completed;
        });
        await db.Set<RaidRunParticipant>().Where(p => p.RaidRunId == run.Id)
            .ExecuteUpdateAsync(set => set.SetProperty(p => p.Contribution, 0));
        // Use a fresh process with no shared EF state or connection pool for the pending result.
        using var recovery = Process.Start(new ProcessStartInfo("dotnet")
        {
            UseShellExecute = false,
            ArgumentList = { typeof(RaidPostingTests).Assembly.Location, "--recover",
                port.ToString(), databaseId.ToString(), run.Id.ToString() }
        }) ?? throw new Exception("Could not start settlement recovery process");
        await recovery.WaitForExitAsync();
        if (recovery.ExitCode != 0) throw new Exception("New process failed to recover settlement");
        foreach (var phase in new[] { SettlementPhase.Processing, SettlementPhase.Failed })
        {
            result.Phase = phase;
            await db.SaveChangesAsync();
            await CheckRecoveryAsync(options, run.Id, phase);
        }
        result.Phase = SettlementPhase.Completed;
        result.CompletedAtUtc = run.EndsAt.AddMinutes(1);
        await db.SaveChangesAsync();
        if ((await new RaidSettlementStore(db).UnfinishedAsync(default)).Length != 0)
            throw new Exception("Completed settlement was scheduled again");
        Console.WriteLine("Settlement: duplicate 23505, recovered Pending/Processing/Failed with contributions [7,0], Completed excluded");
    }
}
