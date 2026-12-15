namespace HabitRaid.Api.Modules.Rewards.Domain;

internal sealed record LevelProgress(int Level, long Earned, long? Required)
{
    internal bool IsMaxLevel => Required is null;

    // ReadThresholdsAsync supplies a single curve in ascending level order.
    internal static LevelProgress Calculate(long total, IReadOnlyList<LevelThreshold> curve)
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

        var floor = curve[current].MinimumExperience;
        return new(curve[current].Level, total - floor,
            current + 1 < curve.Count ? curve[current + 1].MinimumExperience - floor : null);
    }
}
