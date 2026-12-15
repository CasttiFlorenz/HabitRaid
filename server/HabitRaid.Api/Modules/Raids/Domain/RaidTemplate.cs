namespace HabitRaid.Api.Modules.Raids.Domain;

internal sealed class RaidTemplate
{
    public Guid Id { get; init; }
    public required string Code { get; init; }
    public required string Name { get; init; }
    public bool Enabled { get; init; }
}

internal sealed class RaidBossRule
{
    public Guid Id { get; init; }
    public int MaxHp { get; init; }
    public int Defense { get; init; }
    public int DamagePerMiss { get; init; }
    public int NightDamageCap { get; init; }
    public required string AssetKey { get; init; }
    public required string NightFormula { get; init; }
    public int BalanceVersion { get; init; }
    public List<RaidBossDifficulty> Difficulties { get; init; } = [];
}

internal sealed class RaidBossDifficulty
{
    public Guid RaidBossRuleId { get; init; }
    public required string Code { get; init; }
    public int BaseHpBonus { get; init; }
    public int HpPerExtraPlayer { get; init; }
    public int DefenseBonus { get; init; }
}

internal sealed class RaidRuleVersion
{
    public Guid Id { get; init; }
    public Guid RaidTemplateId { get; init; }
    public Guid RaidBossRuleId { get; init; }
    public int Version { get; init; }
    public int DurationMinutes { get; init; }
    public int MinimumPlayers { get; init; }
    public int MinimumLevel { get; init; }
    public int AttackCost { get; init; }
    public int DefenseCost { get; init; }
    public int SupportCost { get; init; }
    public int RescueCost { get; init; }
    public int VictoryExperience { get; init; }
    public required string VictoryItemId { get; init; }
}
