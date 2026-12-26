using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.Habits.Domain;
using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

internal static class RaidIncomeTests
{
    // Both submissions happen at 18:00 Beijing time. The two days also differ in UTC.
    private sealed class TestDay(int offset) : TimeProvider
    {
        public override DateTimeOffset GetUtcNow() =>
            new DateTimeOffset(2026, 12, 11, 10, 0, 0, TimeSpan.Zero).AddDays(offset);
    }

    internal static async Task RunAsync(DbContextOptions<HabitRaidDbContext> options, RaidDefinition definition)
    {
        var rules = RaidBalance.Get(definition);
        var boss = rules.BossStats("normal", 2);
        var remaining = boss.MaxHp;
        var created = new TestDay(0).GetUtcNow().UtcDateTime.AddMinutes(-10);
        var habits = new List<Habit>();
        await using (var seed = new HabitRaidDbContext(options))
        {
            for (var i = 0; i < 2; i++)
            {
                var account = new Account { Id = Guid.NewGuid(), Email = $"income-{i}@example.test", PasswordHash = "test" };
                var habit = new Habit { Id = Guid.NewGuid(), AccountId = account.Id, Name = "Read", CreatedAtUtc = created };
                seed.Add(account);
                seed.Add(habit);
                seed.Add(new CheckInPlan
                {
                    Id = Guid.NewGuid(), HabitId = habit.Id, Method = "Count", Version = 1,
                    WeeklyTargetDays = 3, TargetCount = 10, TargetUnit = "pages",
                    RequestId = Guid.NewGuid(), CreatedAtUtc = created
                });
                habits.Add(habit);
            }
            await seed.SaveChangesAsync();
        }

        for (var day = 0; day < 2; day++)
        {
            foreach (var habit in habits)
            {
                await using var db = new HabitRaidDbContext(options);
                var service = new CheckInService(db, new TestDay(day));
                var result = await service.SubmitAsync(habit.AccountId, habit.Id,
                    new(Guid.NewGuid(), 1, 10, "pages", null), default);
                var earned = await db.ActionPointLedgerEntries.Where(e => e.AccountId == habit.AccountId)
                    .SumAsync(e => e.Amount);
                if (result.Status != 201 || result.Value?.PointsAwarded != definition.Rules.AttackCost ||
                    earned != (day + 1) * definition.Rules.AttackCost)
                    throw new Exception("Daily check-in did not fund exactly one new attack");
                // Only combat is simulated. Do not insert fake raid debits into the check-in ledger.
                var ids = await service.AchievedHabitIdsAsync(habit.AccountId, new TestDay(day).GetUtcNow(), default);
                var attack = RaidBalance.Inspiration(rules.PlayerStats(1).Attack, boss.Defense, ids);
                if (attack.Stacks != 1 || attack.ExpectedDamage != 6)
                    throw new Exception("One daily completion must inspire each player independently");
                remaining = Math.Max(0, remaining - attack.ExpectedDamage);
            }
            if (day == 0 && (remaining != 4 || RaidRunRules.DefaultNightDamage("normal") != 3))
                throw new Exception("Expected a three-point first night with four boss HP");
        }
        if (remaining != 0) throw new Exception("Expected victory from four real daily credits");
        Console.WriteLine("Two days, two accounts, four PostgreSQL check-in credits: simulated victory");
    }
}
