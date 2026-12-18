using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.CheckIns.Domain;
using HabitRaid.Api.Modules.Identity.Application;
using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Modules.Rewards.Application;
using HabitRaid.Api.Modules.Rewards.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

internal static class PostingServiceTests
{
    internal static void Rules()
    {
        var owner = Guid.NewGuid();
        var run = Guid.NewGuid();
        var prior = new ActionPointLedgerEntry
        {
            Id = Guid.NewGuid(), AccountId = owner, RaidRunId = run, Amount = 1, Direction = "Debit", Reason = "RaidAction"
        };
        if (RaidDebit.Decide(1, owner, run, 1, null) is not { Charged: 1, Balance: 0 } ||
            RaidDebit.Decide(0, owner, run, 1, prior) != new RaidDebit(RaidDebitStatus.Replay, 0, 0, prior.Id) ||
            RaidDebit.Decide(9, Guid.NewGuid(), run, 1, prior) is not { Status: RaidDebitStatus.Conflict, LedgerEntryId: null } ||
            RaidDebit.Decide(9, owner, Guid.NewGuid(), 1, prior).Status != RaidDebitStatus.Conflict ||
            RaidDebit.Decide(9, owner, run, 2, prior).Status != RaidDebitStatus.Conflict ||
            RaidDebit.Decide(1, owner, run, 2, null) is not { Status: RaidDebitStatus.InsufficientBalance, Balance: 1 })
            throw new Exception("Invalid debit decision");
        LevelThreshold[] curve = [
            new() { RuleVersion = 1, Level = 1 }, new() { RuleVersion = 1, Level = 2, MinimumExperience = 10 }
        ];
        if (ExperienceChange.Calculate(9, 1, 1, curve) != new ExperienceChange(true, 9, 10, 1, 2) ||
            ExperienceChange.Calculate(47, 6, 10, curve) != new ExperienceChange(true, 47, 57, 6, 6))
            throw new Exception("Wrong XP boundary");
        try { ExperienceChange.Calculate(long.MaxValue, 1, 1, []); throw new Exception("XP overflow"); }
        catch (OverflowException) { }
        try { ExperienceChange.Calculate(0, 1, 0, []); throw new Exception("Zero grant"); }
        catch (ArgumentOutOfRangeException) { }
        try { RaidDebit.Decide(1, owner, run, -1, null); throw new Exception("Negative cost"); }
        catch (ArgumentOutOfRangeException) { }
        if (CheckInWithdrawalRules.StatusError(new() { Method = "Count" }) is not null ||
            CheckInWithdrawalRules.StatusError(new() { Method = "Count", SettledAtUtc = DateTime.UnixEpoch }) != "check_in_already_settled" ||
            CheckInWithdrawalRules.StatusError(new() { Method = "Count", Status = "Withdrawn" }) != "check_in_unavailable" ||
            CheckInWithdrawalRules.FundingError(false, 1, 1) is not null ||
            CheckInWithdrawalRules.FundingError(false, 1, 2) != "insufficient_action_point_balance" ||
            CheckInWithdrawalRules.FundingError(true, 0, 1) != "check_in_already_spent" ||
            CheckInWithdrawalRules.FundingError(true, 5, 1) != "check_in_already_spent")
            throw new Exception("Invalid withdrawal decision");
        Console.WriteLine("Posting rules: replay, conflict, balance, level boundary and invalid amounts passed");
    }

    // Both connections must have open transactions before either attempts its posting.
    private static async Task<T[]> RaceAsync<T>(DbContextOptions<HabitRaidDbContext> options,
        Func<HabitRaidDbContext, int, Task<T>> post)
    {
        var ready = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        var count = 0;
        async Task<T> Writer(int index)
        {
            await using var db = new HabitRaidDbContext(options);
            await using var tx = await db.Database.BeginTransactionAsync();
            if (Interlocked.Increment(ref count) == 2) ready.SetResult();
            await ready.Task.WaitAsync(TimeSpan.FromSeconds(10));
            var result = await post(db, index);
            await tx.CommitAsync();
            return result;
        }
        return await Task.WhenAll(Writer(0), Writer(1));
    }

    internal static async Task DebitsAsync(DbContextOptions<HabitRaidDbContext> options, Guid run, Guid owner, TimeProvider clock)
    {
        var ids = new[] { Guid.NewGuid(), Guid.NewGuid() };
        var results = await RaceAsync(options, (ctx, i) =>
            new CheckInService(ctx, clock).DebitRaidAsync(owner, run, ids[i], 1, default));
        var win = results.Single(r => r.Status == RaidDebitStatus.Posted);
        var action = ids[Array.IndexOf(results, win)];
        await using var db = new HabitRaidDbContext(options);
        var service = new CheckInService(db, clock);
        try { await service.DebitRaidAsync(owner, run, action, 1, default); throw new Exception("Missing action transaction"); }
        catch (InvalidOperationException) { }
        await using var tx = await db.Database.BeginTransactionAsync();
        var replay = await service.DebitRaidAsync(owner, run, action, 1, default);
        if (win is not { Charged: 1, Balance: 0, LedgerEntryId: not null } ||
            !results.Contains(new RaidDebit(RaidDebitStatus.InsufficientBalance, 0, 0, null)) ||
            replay != new RaidDebit(RaidDebitStatus.Replay, 0, 0, win.LedgerEntryId) ||
            await db.ActionPointLedgerEntries.CountAsync(e => e.RaidActionId == ids[0] || e.RaidActionId == ids[1]) != 1 ||
            (await service.ActionIncomeAsync(owner, run, action, default)).Single().Amount != 1 ||
            (await service.BalanceAsync(owner, default)).Balance != 0)
            throw new Exception("Last point was lost, spent twice or not attributed");
        await tx.CommitAsync();
        Console.WriteLine("Debit race: posted 1/0, insufficient 0/0, replay 0/0, one debit and one allocation");
    }

    internal static async Task ExperienceAsync(DbContextOptions<HabitRaidDbContext> options)
    {
        await using var db = new HabitRaidDbContext(options);
        var owner = Guid.NewGuid();
        var source = Guid.NewGuid();
        db.Add(new Account { Id = owner, Email = "experience@example.test" });
        await db.SaveChangesAsync();
        var service = new ExperienceService(db, TimeProvider.System);
        try { await service.PostAsync(owner, source, 10, 1, default); throw new Exception("Missing XP transaction"); }
        catch (InvalidOperationException) { }
        await using (var tx = await db.Database.BeginTransactionAsync())
        {
            if (await service.PostAsync(owner, source, 10, 1, default) != new ExperienceChange(true, 0, 10, 1, 2))
                throw new Exception("First grant did not initialize progress");
            await tx.RollbackAsync();
        }
        if (await db.UserProgresses.AnyAsync(p => p.AccountId == owner) ||
            await db.ExperienceEntries.AnyAsync(e => e.AccountId == owner))
            throw new Exception("Rolled back grant left a source or progress");
        var same = await RaceAsync(options, (ctx, _) =>
            new ExperienceService(ctx, TimeProvider.System).PostAsync(owner, source, 10, 1, default));
        var different = await RaceAsync(options, (ctx, i) =>
            new ExperienceService(ctx, TimeProvider.System).PostAsync(owner, Guid.NewGuid(), i == 0 ? 7 : 13, 1, default));
        await using (var tx = await db.Database.BeginTransactionAsync())
        {
            try { await service.PostAsync(owner, source, 11, 1, default); throw new Exception("Changed XP accepted"); }
            catch (InvalidOperationException) { }
            await tx.RollbackAsync();
        }
        if (!same.Contains(new ExperienceChange(true, 0, 10, 1, 2)) ||
            !same.Contains(new ExperienceChange(false, 10, 10, 2, 2)) ||
            different.Any(c => !c.Added) || different.Single(c => c.Before == 10).After != different.Single(c => c.After == 30).Before ||
            !await db.UserProgresses.AnyAsync(p => p.AccountId == owner && p.Experience == 30 && p.Level == 3) ||
            await db.ExperienceEntries.CountAsync(e => e.AccountId == owner) != 3)
            throw new Exception("Concurrent grants lost or duplicated XP");
        Console.WriteLine("XP: rollback left 0 rows, same source 0→10 once, distinct +7 and +13 reached 30/L3, 3 entries");

        db.ExperienceRuleSets.Add(new() { Version = 2 });
        db.LevelThresholds.AddRange(new LevelThreshold { RuleVersion = 2, Level = 1 },
            new LevelThreshold { RuleVersion = 2, Level = 2, MinimumExperience = 100 },
            new LevelThreshold { RuleVersion = 2, Level = 3, MinimumExperience = 250 });
        var newcomer = Guid.NewGuid();
        db.Add(new Account { Id = newcomer, Email = "profile-progress@example.test" });
        await db.SaveChangesAsync();

        async Task Grant(long amount)
        {
            await using var tx = await db.Database.BeginTransactionAsync();
            await service.PostAsync(newcomer, Guid.NewGuid(), amount, 2, default);
            await tx.CommitAsync();
        }

        var profile = new ProfileService(db);
        await Grant(140);
        if (await profile.ReadAsync(newcomer, default) is not
            { Level: 2, Experience: 140, ExperienceInLevel: 40, ExperienceRemainingForLevelUp: 110 })
            throw new Exception("Profile did not reflect partial progress after posting");
        await Grant(110);
        if (await profile.ReadAsync(newcomer, default) is not
            { Level: 3, Experience: 250, ExperienceInLevel: 0, ExperienceRemainingForLevelUp: null, IsMaxLevel: true })
            throw new Exception("Profile did not reflect the new level after posting");
        Console.WriteLine("Profile read after XP posting: L2/140 then +110 to L3/250 capped");
    }
}
