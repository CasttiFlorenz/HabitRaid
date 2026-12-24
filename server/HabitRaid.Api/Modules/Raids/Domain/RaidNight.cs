namespace HabitRaid.Api.Modules.Raids.Domain;

// BusinessDate is the day just completed in Beijing, even when recovery runs later.
internal sealed class RaidNight
{
    public Guid RaidRunId { get; init; }
    public DateOnly BusinessDate { get; init; }
    public int? StateVersion { get; init; }
    public DateTimeOffset RecordedAtUtc { get; init; }
    public List<RaidNightResult> Results { get; init; } = [];
}

internal sealed class RaidNightShieldCredit
{
    // The defense action identifies the contributing participant. A shield can only be used on its own Beijing day.
    public Guid ActionId { get; init; }
    public Guid RaidRunId { get; init; }
    public DateOnly BusinessDate { get; init; }
    public Guid TargetAccountId { get; init; }
    public int Amount { get; init; }
}

internal sealed class RaidNightResult
{
    public Guid RaidRunId { get; init; }
    public DateOnly BusinessDate { get; init; }
    public Guid AccountId { get; init; }
    public int? ChallengeVersion { get; init; }
    public int RuleVersion { get; init; }
    public int Missed { get; init; }
    public int WeeklyExempt { get; init; }
    public int RawDamage { get; init; }
    public int Mitigated { get; init; }
    public int HpBefore { get; init; }
    public int HpAfter { get; init; }
}
