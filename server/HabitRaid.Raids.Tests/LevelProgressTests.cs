using HabitRaid.Api.Modules.Rewards.Domain;

internal static class LevelProgressTests
{
    internal static void Run()
    {
        static LevelThreshold[] Curve(params long[] floors) => floors.Select((xp, index) =>
            new LevelThreshold { RuleVersion = 2, Level = index + 1, MinimumExperience = xp }).ToArray();

        var curve = Curve(0, 10, 30, 60, 100);
        foreach (var (total, expected) in new (long, LevelProgress)[]
        {
            (0, new(1, 0, 10)), (9, new(1, 9, 10)), (10, new(2, 0, 20)),
            (35, new(3, 5, 30)), (99, new(4, 39, 40)), (100, new(5, 0, null)),
            (long.MaxValue, new(5, long.MaxValue - 100, null))
        })
        {
            var actual = LevelProgress.Calculate(total, curve);
            if (actual != expected || actual.IsMaxLevel != (total >= 100))
                throw new Exception($"Unexpected level at {total}: {actual}");
        }
        if (LevelProgress.Calculate(7, Curve(0, 5, 8)) != new LevelProgress(2, 2, 3))
            throw new Exception("Ignored custom thresholds");

        static void Reject(long xp, LevelThreshold[] rows)
        {
            try { LevelProgress.Calculate(xp, rows); }
            catch (ArgumentException) { return; }
            throw new Exception("Invalid level curve or total accepted");
        }
        Reject(-1, curve);
        Reject(0, []);
        Reject(1, Curve(1));
        Reject(0, Curve(0, 5, 5));
        Reject(0, [curve[0], curve[2]]);
        Reject(0, [curve[0], new() { Level = 2, RuleVersion = 3, MinimumExperience = 10 }]);
        Console.WriteLine("Level progress: boundaries, multiple levels, cap and invalid configurations passed");
    }
}
