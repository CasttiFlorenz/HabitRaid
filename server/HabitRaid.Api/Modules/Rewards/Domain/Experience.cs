namespace HabitRaid.Api.Modules.Rewards.Domain;

internal sealed class ExperienceRuleSet
{
    public int Version { get; init; }
}

internal sealed class LevelThreshold
{
    public int RuleVersion { get; init; }
    public int Level { get; init; }
    public long MinimumExperience { get; init; }
}

// A reward keeps the same source ID across retries and rule changes.
internal sealed class ExperienceEntry
{
    public Guid AccountId { get; init; }
    public Guid SourceId { get; init; }
    public long Amount { get; init; }
    public int RuleVersion { get; init; }
    public DateTimeOffset PostedAtUtc { get; init; }
    public long? ExperienceBefore { get; init; }
    public int? LevelBefore { get; init; }
    public int? LevelAfter { get; init; }
}
