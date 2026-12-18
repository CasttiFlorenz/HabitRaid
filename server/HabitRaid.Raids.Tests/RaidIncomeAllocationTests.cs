using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.CheckIns.Domain;
using HabitRaid.Api.Modules.Habits.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;
using Microsoft.EntityFrameworkCore.Infrastructure;
using Microsoft.EntityFrameworkCore.Migrations;
using Npgsql;

internal static class RaidIncomeAllocationTests
{
    internal static async Task RunAsync(DbContextOptions<HabitRaidDbContext> options, bool upgrade)
    {
        await using var db = new HabitRaidDbContext(options);
        var account = await db.Accounts.Where(a => a.Email == "snapshot-0@example.test").Select(a => a.Id).SingleAsync();
        var other = await db.Accounts.Where(a => a.Email == "calendar@example.test").Select(a => a.Id).SingleAsync();
        var runs = await db.RaidRuns.OrderBy(r => r.StartedAt).ToArrayAsync();
        var first = runs[0].Id;
        var second = runs[1].Id;
        var at = runs[0].StartedAt.UtcDateTime.AddMinutes(5);
        var reader = new CheckInService(db, TimeProvider.System);
        var original = await db.DailyCheckIns.SingleAsync(c => c.AccountId == account && c.Status == "Valid");
        if (!(await reader.UsedCheckInIdsAsync(first, default)).SequenceEqual([original.Id]))
            throw new Exception("Original or backfilled debit did not skip the withdrawn credit");

        // Synthetic variable amounts exercise partial spending even though v1 awards one point.
        async Task<Guid> Earn(int points)
        {
            at = at.AddMinutes(1);
            var habit = Guid.NewGuid();
            var checkIn = Guid.NewGuid();
            db.Add(new Habit { Id = habit, AccountId = account, Name = "Income", CreatedAtUtc = at });
            db.Add(new CheckInPlan
            {
                HabitId = habit, Id = Guid.NewGuid(), Version = 1, Method = "Count", WeeklyTargetDays = 2,
                TargetCount = 1, TargetUnit = "page", CreatedAtUtc = at
            });
            var balance = await db.ActionPointAccounts.SingleAsync(a => a.AccountId == account);
            balance.Balance += points;
            db.Add(new DailyCheckIn
            {
                Id = checkIn, AccountId = account, HabitId = habit, RequestId = Guid.NewGuid(), PlanVersion = 1,
                CheckInDate = CheckInCalendar.DateAt(at), SubmittedAtUtc = at, Method = "Count", Unit = "page",
                ActualValue = 1, TargetValue = 1, RuleVersion = 1, PointsAwarded = points,
                WeeklyTargetDays = 2, AchievedDaysAfterSubmit = 1, BalanceAfterSubmit = balance.Balance
            });
            db.Add(new ActionPointLedgerEntry
            {
                Id = Guid.NewGuid(), AccountId = account, CheckInId = checkIn, Amount = points, PostedAtUtc = at,
                Reason = "CheckInCompleted", Direction = "Credit", RuleVersion = 1
            });
            await db.SaveChangesAsync();
            db.ChangeTracker.Clear();
            return checkIn;
        }

        ActionPointLedgerEntry Debit(Guid run, int points, DateTime when) => new()
        {
            Id = Guid.NewGuid(), AccountId = account, RaidActionId = Guid.NewGuid(), RaidRunId = run,
            Direction = "Debit", Reason = "RaidAction", Amount = points, PostedAtUtc = when, RuleVersion = 1
        };

        async Task<Guid> Spend(Guid run, int points)
        {
            at = at.AddMinutes(1);
            var posting = Debit(run, points, at);
            await using var tx = await db.Database.BeginTransactionAsync();
            await db.ActionPointAccounts.Where(a => a.AccountId == account)
                .ExecuteUpdateAsync(s => s.SetProperty(a => a.Balance, a => a.Balance - points));
            db.Add(posting);
            await db.SaveChangesAsync();
            await tx.CommitAsync();
            return posting.RaidActionId!.Value;
        }

        var a = await Earn(1);
        var b = await Earn(1);
        var action = await Spend(first, 1);
        var used = await reader.UsedCheckInIdsAsync(first, default);
        var shares = await reader.ActionIncomeAsync(account, first, action, default);
        if (shares.Length != 1 || shares[0].CheckInId != a || shares[0].Amount != 1 ||
            !used.ToHashSet().SetEquals([original.Id, a]) ||
            (await reader.ActionIncomeAsync(other, first, action, default)).Length != 0 ||
            (await reader.ActionIncomeAsync(account, second, action, default)).Length != 0)
            throw new Exception("Wrong FIFO attribution, run or account");
        if ((await reader.WithdrawAsync(account, a, default)).Error?.ErrorCode != "check_in_already_spent" ||
            (await reader.BalanceAsync(account, default)).Balance != 1 ||
            !await db.DailyCheckIns.AnyAsync(c => c.Id == a && c.Status == "Valid"))
            throw new Exception("Spent credit was reversed against an unrelated balance");

        var c = await Earn(3);
        at = runs[1].StartedAt.UtcDateTime;
        var combined = await Spend(second, 3);
        var split = await reader.ActionIncomeAsync(account, second, combined, default);
        if (split.Length != 2 || split.Single(s => s.CheckInId == b).Amount != 1 ||
            split.Single(s => s.CheckInId == c).Amount != 2)
            throw new Exception("Expected a 1 + 2 allocation");
        if ((await reader.WithdrawAsync(account, c, default)).Error?.ErrorCode != "check_in_already_spent" ||
            (await reader.BalanceAsync(account, default)).Balance != 1 ||
            !await db.DailyCheckIns.AnyAsync(checkIn => checkIn.Id == c && checkIn.Status == "Valid") ||
            await db.ActionPointLedgerEntries.CountAsync(e => e.CheckInId == c) != 1)
            throw new Exception("A partially consumed credit was modified or reported as merely underfunded");

        // A failed oversized posting must not consume the remaining point, even transiently.
        var ready = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        int contenders = 0;
        async Task<bool> TryPosting(ActionPointLedgerEntry posting, bool parallel = false)
        {
            await using var ctx = new HabitRaidDbContext(options);
            if (parallel)
            {
                await ctx.Database.OpenConnectionAsync();
                if (Interlocked.Increment(ref contenders) == 2) ready.SetResult();
                await ready.Task.WaitAsync(TimeSpan.FromSeconds(15));
            }
            await using var tx = await ctx.Database.BeginTransactionAsync();
            ctx.Add(posting);
            try
            {
                // Insert first to exercise the allocation guard independently of the balance constraint.
                await ctx.SaveChangesAsync();
                await ctx.ActionPointAccounts.Where(a => a.AccountId == account)
                    .ExecuteUpdateAsync(s => s.SetProperty(a => a.Balance, a => a.Balance - posting.Amount));
                await tx.CommitAsync();
                return true;
            }
            catch (DbUpdateException e) when (e.InnerException is PostgresException
                { SqlState: "23514", ConstraintName: "CK_RaidIncomeAllocations_Funded" }) { return false; }
        }
        var oversized = Debit(second, 2, at.AddSeconds(1));
        if (await TryPosting(oversized) || await db.RaidIncomeAllocations.AnyAsync(x => x.DebitId == oversized.Id) ||
            await db.ActionPointLedgerEntries.AnyAsync(x => x.Id == oversized.Id))
            throw new Exception("Underfunded debit partially persisted");

        // A valid allocation and debit also disappear when the enclosing transaction aborts.
        await using (var aborted = new HabitRaidDbContext(options))
        await using (var tx = await aborted.Database.BeginTransactionAsync())
        {
            var pending = Debit(second, 1, at.AddSeconds(1));
            aborted.Add(pending);
            await aborted.SaveChangesAsync();
            if (!await aborted.RaidIncomeAllocations.AnyAsync(x => x.DebitId == pending.Id))
                throw new Exception("No allocation visible inside the caller transaction");
            await tx.RollbackAsync();
            if (await db.RaidIncomeAllocations.AnyAsync(x => x.DebitId == pending.Id) ||
                await db.ActionPointLedgerEntries.AnyAsync(x => x.Id == pending.Id))
                throw new Exception("Aborted action left a posting or allocation");
        }

        // Race two connections for the last point. An unrelated account still has income.
        var candidates = new[] { Debit(second, 1, at.AddSeconds(2)), Debit(second, 1, at.AddSeconds(3)) };
        var outcomes = await Task.WhenAll(candidates.Select(d => TryPosting(d, true)));
        if (outcomes.Count(success => success) != 1) throw new Exception("Final point was allocated twice");
        if (await TryPosting(Debit(second, 1, at.AddSeconds(4))) ||
            !await db.ActionPointAccounts.AnyAsync(x => x.AccountId == other && x.Balance > 0))
            throw new Exception("An exhausted account could consume another player's income");
        var creditId = split.Single(s => s.CheckInId == c).CreditId;
        var offsets = await db.RaidIncomeAllocations.Where(x => x.CreditId == creditId)
            .OrderBy(x => x.CreditOffset).Select(x => x.CreditOffset).ToArrayAsync();
        if (!offsets.SequenceEqual([0, 2]) ||
            !(await reader.UsedCheckInIdsAsync(second, default)).SequenceEqual(new[] { b, c }.Order()) ||
            (await reader.BalanceAsync(account, default)).Balance != 0)
            throw new Exception("Wrong slice boundary, duplicate settlement ID or balance");

        async Task Reject(string sql)
        {
            try { await db.Database.ExecuteSqlRawAsync(sql); }
            catch (PostgresException ex) when (ex.SqlState == "23514") { return; }
            throw new Exception("Allowed allocation tampering");
        }
        await Reject("""UPDATE "RaidIncomeAllocations" SET "Amount" = 99""");
        await Reject("""DELETE FROM "RaidIncomeAllocations" """);
        await Reject("""INSERT INTO "RaidIncomeAllocations" SELECT * FROM "RaidIncomeAllocations" LIMIT 1""");
        await Reject("""UPDATE "ActionPointLedgerEntries" SET "Amount" = 9 WHERE "Reason" = 'RaidAction' """);

        if (upgrade)
        {
            db.ChangeTracker.Clear();
            await db.GetService<IMigrator>().MigrateAsync("20261215071929_AddRaidDayTargets");
            var invalid = Debit(second, 1, at.AddMinutes(1));
            // Seed the actual pre-allocation schema, which has no debit balance receipt.
            await db.Database.ExecuteSqlInterpolatedAsync($"""
                INSERT INTO "ActionPointLedgerEntries"
                    ("Id","AccountId","RaidRunId","RaidActionId","Direction","Reason","Amount","RuleVersion","PostedAtUtc")
                VALUES ({invalid.Id},{invalid.AccountId},{invalid.RaidRunId},{invalid.RaidActionId},
                        {invalid.Direction},{invalid.Reason},{invalid.Amount},{invalid.RuleVersion},{invalid.PostedAtUtc})
                """);
            try
            {
                await db.Database.MigrateAsync();
                throw new Exception("Accepted an unfunded legacy action");
            }
            catch (PostgresException ex) when (ex.ConstraintName == "CK_RaidIncomeAllocations_Funded") { }
            if (await db.ActionPointLedgerEntries.Where(x => x.Id == invalid.Id).ExecuteDeleteAsync() != 1)
                throw new Exception("Failed upgrade lost the original ledger");
            await db.Database.MigrateAsync();
            if (await db.ActionPointLedgerEntries.AnyAsync(e => e.RaidBalanceAfter != null))
                throw new Exception("Legacy postings acquired invented balance receipts");
            if (!(await reader.ActionIncomeAsync(account, second, combined, default)).SequenceEqual(split) ||
                !(await reader.UsedCheckInIdsAsync(first, default)).SequenceEqual(used) ||
                (await reader.BalanceAsync(account, default)).Balance != 0)
                throw new Exception("Legacy allocation replay changed the attribution or balance");
            Console.WriteLine("Allocation upgrade: rejected unfunded history and recovered FIFO shares after retry");
        }

        await using var purge = await db.Database.BeginTransactionAsync();
        await db.ActionPointLedgerEntries.Where(x => x.AccountId == account).ExecuteDeleteAsync();
        if (await db.RaidIncomeAllocations.AnyAsync(x => x.AccountId == account))
            throw new Exception("Account cleanup left orphan allocations");
        await purge.RollbackAsync();
        Console.WriteLine("Allocation: A used, B unused; next run B:1 + C:2 then C:1; one of two writers won");
    }
}
