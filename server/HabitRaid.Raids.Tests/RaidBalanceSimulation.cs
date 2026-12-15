using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;
using Microsoft.EntityFrameworkCore.Infrastructure;
using Microsoft.EntityFrameworkCore.Metadata;

internal static class RaidBalanceSimulation
{
    private static readonly TimeZoneInfo BusinessZone = TimeZoneInfo.FindSystemTimeZoneById("Asia/Shanghai");
    private static readonly DateOnly FirstDay = new(2026, 12, 11); // Friday

    internal static void Run()
    {
        // Read the actual #181 seed without starting PostgreSQL or duplicating versioned values.
        var options = new DbContextOptionsBuilder<HabitRaidDbContext>()
            .UseNpgsql("Host=127.0.0.1;Database=unused").Options;
        using var db = new HabitRaidDbContext(options);
        var model = db.GetService<IDesignTimeModel>().Model;
        T Seed<T>() where T : class => (T)Activator.CreateInstance(typeof(T), nonPublic: true)!
            .WithSeed(model.FindEntityType(typeof(T))!.GetSeedData().Single());

        var definition = new RaidDefinition
        {
            Template = Seed<RaidTemplate>(), Rules = Seed<RaidRuleVersion>(), Boss = Seed<RaidBossRule>()
        };
        definition.Boss.Difficulties.AddRange(model.FindEntityType(typeof(RaidBossDifficulty))!.GetSeedData()
            .Select(row => (RaidBossDifficulty)Activator.CreateInstance(typeof(RaidBossDifficulty))!.WithSeed(row)));
        var balance = RaidBalance.Get(definition);
        foreach (var difficulty in balance.Difficulties)
        {
            Simulate("daily", 2, difficulty, 1, (_, _) => 1, "victory", distinctDays: difficulty == "normal" ? 2 : 3);
            Simulate("daily", 3, difficulty, 1, (_, _) => 1, "victory", distinctDays: difficulty == "normal" ? 2 : 3);
        }

        Simulate("partial", 3, "normal", 3, (player, day) => player == day ? 0 : 1, "victory", distinctDays: 3);
        Simulate("offline", 2, "normal", 5, (_, _) => 0, "wipe", distinctDays: 2);
        Simulate("offline", 3, "hard", 7, (_, _) => 0, "wipe", distinctDays: 2);
        Simulate("many habits", 3, "hard", 12, (_, _) => 9, "victory", distinctDays: 3);
        Simulate("zero applicable habits", 2, "normal", 0, (_, _) => 0, "timeout", distinctDays: 4);
        Simulate("weekly waiver resets (save points)", 2, "hard", 7, (_, day) => day == 0 ? 5 : 0,
            "wipe", distinctDays: 4, weeklyTarget: 1, spendPoints: false);

        var misses = new[] { 0, 3, 5, 7, 12 };
        var damages = misses.Select(count => balance.NightDamage(count)).ToArray();
        Require(damages.SequenceEqual(new[] { 0, 6, 10, 14, 20 }), "night damage table");
        Console.WriteLine("Night damage (misses:damage) " + string.Join(" ", misses.Zip(damages, (m, d) => $"{m}:{d}")));
        Require(balance.NightDamage(0, 4) == 0 && balance.NightDamage(7, 4) == 10, "shield");
        Console.WriteLine("Seven applicable habits, two weekly waivers: 7 -> 5 misses, 14 -> 10 damage");

        void Simulate(string name, int playerCount, string difficulty, int habits,
            Func<int, int, int> completedHabits, string expected, int distinctDays, int weeklyTarget = 4, bool spendPoints = true)
        {
            var playerStats = balance.PlayerStats(definition.Rules.MinimumLevel);
            var bossStats = balance.BossStats(difficulty, playerCount);
            var bossHp = bossStats.MaxHp;
            var health = Enumerable.Repeat(playerStats.MaxHp, playerCount).ToArray();
            var points = new int[playerCount];
            var completed = new HashSet<(int Player, int Habit, DateOnly Date)>();
            var startedAt = LocalToUtc(FirstDay, new TimeOnly(12, 0));
            var deadline = startedAt.AddMinutes(balance.MinimumDurationMinutes * 4);
            var outcome = "timeout";
            var days = 0;
            Console.WriteLine($"{name} / {difficulty} / {playerCount}p / {habits} habits");
            for (var day = FirstDay; LocalToUtc(day, new TimeOnly(18, 0)) < deadline; day = day.AddDays(1))
            {
                for (var player = 0; player < playerCount; player++)
                {
                    for (var habit = 0; habit < completedHabits(player, days); habit++)
                    {
                        const int actual = 10;
                        const int target = 10;
                        Require(habit < habits && CheckInRules.IsCountInputValid(actual, "minutes")
                            && CheckInRules.CompletionRatio(actual, target) >= 1
                            && completed.Add((player, habit, day)), "valid unique earned check-in");
                        points[player] += CheckInRules.PointsFor("Count");
                    }

                    // Spend at most one earned attack per player per day so excess check-ins remain visible.
                    if (spendPoints && health[player] > 0 && bossHp > 0 && points[player] >= definition.Rules.AttackCost)
                    {
                        points[player] -= definition.Rules.AttackCost;
                        bossHp = Math.Max(0, bossHp - balance.AttackDamage(playerStats.Attack, bossStats.Defense));
                    }
                }

                days++;
                if (bossHp == 0)
                {
                    outcome = "victory";
                    Print(day, "victory");
                    break;
                }

                var midnight = LocalToUtc(day.AddDays(1), TimeOnly.MinValue);
                if (midnight >= deadline)
                {
                    Print(day, "timeout before midnight");
                    break;
                }

                var week = CheckInRules.WeekOf(day);
                for (var player = 0; player < playerCount; player++)
                {
                    var missed = Enumerable.Range(0, habits).Count(habit =>
                        !completed.Contains((player, habit, day))
                        && completed.Count(entry => entry.Player == player && entry.Habit == habit
                            && entry.Date >= week.Start && entry.Date <= day) < weeklyTarget);
                    if (weeklyTarget == 1)
                        Require(missed == (days <= 3 ? 2 : 7), "Sunday must use the preceding week");
                    health[player] = Math.Max(0, health[player] - balance.NightDamage(missed));
                }

                Print(day, "midnight");
                if (health.All(hp => hp == 0))
                {
                    outcome = "wipe";
                    break;
                }
            }

            Require(outcome == expected && days == distinctDays,
                $"{name} {difficulty} {playerCount}p: expected {expected} after {distinctDays} days, got {outcome} after {days}");

            void Print(DateOnly day, string phase) =>
                Console.WriteLine($"  {day:yyyy-MM-dd} {phase}: boss={bossHp}, hp=[{string.Join(',', health)}], ap=[{string.Join(',', points)}]");
        }
    }

    private static DateTime LocalToUtc(DateOnly date, TimeOnly time) =>
        TimeZoneInfo.ConvertTimeToUtc(date.ToDateTime(time), BusinessZone);

    private static void Require(bool condition, string message)
    {
        if (!condition)
            throw new InvalidOperationException(message);
    }

    private static object WithSeed(this object entity, IDictionary<string, object?> seed)
    {
        foreach (var (property, value) in seed)
            entity.GetType().GetProperty(property)!.SetValue(entity, value);
        return entity;
    }
}
