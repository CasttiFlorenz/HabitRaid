namespace HabitRaid.Api.Modules.Rewards.Domain;

internal sealed record LevelProgress(int Level, long Earned, long? Required, long? Remaining)
{
    internal bool IsMaxLevel => Required is null;

    // ReadThresholdsAsync supplies a single curve in ascending level order.
    internal static LevelProgress Calculate(long total, IReadOnlyList<LevelThreshold> curve, int? currentLevel = null)
    {
        ArgumentOutOfRangeException.ThrowIfNegative(total);
        if (curve.Count == 0 || curve[0].MinimumExperience != 0 || curve[0].RuleVersion < 1)
            throw new ArgumentException("A level curve must start at zero.", nameof(curve));

        var current = 0;
        for (var i = 0; i < curve.Count; i++)
        {
            var row = curve[i];
            if (row.RuleVersion != curve[0].RuleVersion || row.Level != i + 1 ||
                (i > 0 && row.MinimumExperience <= curve[i - 1].MinimumExperience))
                throw new ArgumentException("Expected consecutive levels and increasing thresholds.", nameof(curve));
            if (total >= row.MinimumExperience) current = i;
        }

        // Profile reads use the recorded level, even when the latest curve has different thresholds.
        var level = currentLevel ?? curve[current].Level;
        current = Math.Min(level, curve.Count) - 1;
        var floor = curve[current].MinimumExperience;
        var earned = Math.Max(0, total - floor);
        if (current + 1 == curve.Count)
            return new(level, earned, null, null);

        var nextFloor = curve[current + 1].MinimumExperience;
        var required = nextFloor - floor;
        return new(level, Math.Min(earned, required), required, Math.Max(0, nextFloor - total));
    }
}
