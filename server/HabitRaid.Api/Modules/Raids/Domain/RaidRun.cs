namespace HabitRaid.Api.Modules.Raids.Domain;

internal sealed class RaidRun
{
    public Guid Id { get; init; }
    public Guid RaidPreparationId { get; init; }
    public int PreparationVersion { get; init; }
    public DateTimeOffset StartedAt { get; init; }
    public DateTimeOffset EndsAt { get; init; }
    public required RaidRunRules Rules { get; init; }
    internal bool BossDefeated => Rules.ChallengeVersion == null && BossHp <= 0;
    public int BossHp { get; set; }
    public int StateVersion { get; set; }
    public string Status { get; set; } = "Active";
    public List<RaidRunParticipant> Participants { get; init; } = [];
}

internal sealed record RaidRunRules(
    Guid SquadId, string SquadName, Guid RaidTemplateId, string TemplateCode, string TemplateName,
    Guid RaidRuleVersionId, int RuleVersion, string Objective, string Difficulty, int DurationMinutes,
    int MinimumPlayers, int MinimumLevel, int BossMaxHp, int BossDefense, int DamagePerMiss,
    int NightDamageCap, int AttackCost, int DefenseCost, int SupportCost, int RescueCost,
    int VictoryExperience, string VictoryItemId)
{
    // Missing JSON properties in historical runs select the original HP-based rules.
    public int? ChallengeVersion { get; init; }
    public int? NightDamage { get; init; }
    public int? ExperiencePercent { get; init; }
    public int? InspirationPercent { get; init; }
    public int? MaxStacks { get; init; }

    // HP-based runs keep their victory condition, but use v2 combat for future actions
    // and nights. Never rewrite existing action receipts or settled night records.
    internal int CombatVersion => ChallengeVersion ?? 2;
    internal static int DefaultNightDamage(string difficulty) => difficulty == "hard" ? 8 : 3;
    internal int FixedNightDamage => NightDamage ?? DefaultNightDamage(Difficulty);
    internal int StackLimit => MaxStacks ?? 5;
    internal int BonusPerStack => InspirationPercent ?? 10;

    internal RaidNightDamage DamageAtMidnight(int missed, int shield) =>
        new(0, FixedNightDamage, shield, Math.Max(0, FixedNightDamage - shield));
}

internal sealed class RaidRunParticipant
{
    public Guid RaidRunId { get; init; }
    public Guid MembershipId { get; init; }
    public Guid AccountId { get; init; }
    public int Contribution { get; set; }
}
