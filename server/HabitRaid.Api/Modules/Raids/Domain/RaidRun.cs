namespace HabitRaid.Api.Modules.Raids.Domain;

internal sealed class RaidRun
{
    public Guid Id { get; init; }
    public Guid RaidPreparationId { get; init; }
    public int PreparationVersion { get; init; }
    public DateTimeOffset StartedAt { get; init; }
    public DateTimeOffset EndsAt { get; init; }
    public required RaidRunRules Rules { get; init; }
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
    int VictoryExperience, string VictoryItemId);

internal sealed class RaidRunParticipant
{
    public Guid RaidRunId { get; init; }
    public Guid MembershipId { get; init; }
    public Guid AccountId { get; init; }
    public int Contribution { get; set; }
}
