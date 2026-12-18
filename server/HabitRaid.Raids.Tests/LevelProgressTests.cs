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
            (0, new(1, 0, 10, 10)), (9, new(1, 9, 10, 1)), (10, new(2, 0, 20, 20)),
            (35, new(3, 5, 30, 25)), (99, new(4, 39, 40, 1)), (100, new(5, 0, null, null)),
            (long.MaxValue, new(5, long.MaxValue - 100, null, null))
        })
        {
            var actual = LevelProgress.Calculate(total, curve);
            if (actual != expected || actual.IsMaxLevel != (total >= 100))
                throw new Exception($"Unexpected level at {total}: {actual}");
        }
        if (LevelProgress.Calculate(7, Curve(0, 5, 8)) != new LevelProgress(2, 2, 3, 1))
            throw new Exception("Ignored custom thresholds");
        var profileCurve = Curve(0, 100, 250);
        if (LevelProgress.Calculate(140, profileCurve) is not { Level: 2, Earned: 40, Required: 150, Remaining: 110 } ||
            LevelProgress.Calculate(250, profileCurve) is not { Level: 3, Earned: 0, Remaining: null, IsMaxLevel: true } ||
            LevelProgress.Calculate(80, profileCurve, 2) is not { Level: 2, Earned: 0, Required: 150, Remaining: 170 } ||
            LevelProgress.Calculate(260, profileCurve, 2) is not { Level: 2, Earned: 150, Remaining: 0, IsMaxLevel: false } ||
            LevelProgress.Calculate(140, profileCurve, 7) is not { Level: 7, Earned: 0, Remaining: null, IsMaxLevel: true })
            throw new Exception("Wrong profile progress, cap or legacy level");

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
