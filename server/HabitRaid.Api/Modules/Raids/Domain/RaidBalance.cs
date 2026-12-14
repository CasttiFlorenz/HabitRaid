using System.Text.Json;
using HabitRaid.Api.Modules.Raids.Infrastructure;

namespace HabitRaid.Api.Modules.Raids.Domain;

internal sealed class RaidBalance
{
    private static readonly BalanceInput Version1 = LoadVersion1();
    private readonly RaidDefinition definition;
    private readonly BalanceInput input;

    private RaidBalance(RaidDefinition definition, BalanceInput input)
    {
        this.definition = definition;
        this.input = input;
    }

    public static RaidBalance Get(RaidDefinition definition) =>
        Find(definition) ?? throw new InvalidOperationException("No balance profile for this raid rule version.");

    public static RaidBalance? Find(RaidDefinition definition) =>
        definition.Template.Code == Version1.TemplateCode && definition.Rules.Version == Version1.RuleVersion
            ? new RaidBalance(definition, Version1)
            : null;

    public string Goal => input.Goal;
    public string AssetKey => input.AssetKey;
    public int MinimumDurationMinutes => definition.Rules.DurationMinutes;
    public int MaximumDurationMinutes => input.MaximumDurationDays * DurationStepMinutes;
    public int DurationStepMinutes => (int)TimeSpan.FromDays(1).TotalMinutes;
    public string[] Difficulties => input.DifficultyRules.Keys.ToArray();
    public int HealHp => input.HealHp;
    public int RescueHp => input.RescueHp;
    public int RescuesPerPlayer => input.RescuesPerPlayer;

    public (int MaxHp, int Defense) BossStats(string difficulty, int playerCount)
    {
        if (playerCount < definition.Rules.MinimumPlayers)
            throw new ArgumentOutOfRangeException(nameof(playerCount));

        var modifier = input.DifficultyRules[difficulty];
        return (definition.Boss.MaxHp + modifier.BaseHpBonus
               + modifier.HpPerExtraPlayer * (playerCount - definition.Rules.MinimumPlayers),
                definition.Boss.Defense + modifier.DefenseBonus);
    }

    public (int MaxHp, int Attack, int Defense) PlayerStats(int level)
    {
        ArgumentOutOfRangeException.ThrowIfLessThan(level, definition.Rules.MinimumLevel);
        var growth = level - definition.Rules.MinimumLevel;
        return (input.PlayerBaseHp + input.HpPerLevel * growth,
                input.PlayerBaseAttack + input.AttackPerLevel * growth,
                input.PlayerBaseDefense + growth / input.DefensePerLevels);
    }

    public int AttackDamage(int attack, int bossDefense) => Math.Max(1, attack - bossDefense);

    public int NightDamage(int missedHabits, int shield = 0)
    {
        ArgumentOutOfRangeException.ThrowIfNegative(missedHabits);
        ArgumentOutOfRangeException.ThrowIfNegative(shield);
        var damage = Math.Min(definition.Boss.NightDamageCap, (long)definition.Boss.DamagePerMiss * missedHabits);
        return (int)Math.Max(0, damage - shield);
    }

    private static BalanceInput LoadVersion1()
    {
        using var stream = typeof(RaidBalance).Assembly.GetManifestResourceStream("Raids.habits-guardian-v1.json")
            ?? throw new InvalidOperationException("Missing Habits Guardian balance configuration.");
        return JsonSerializer.Deserialize<BalanceInput>(stream)
            ?? throw new InvalidOperationException("Empty Habits Guardian balance configuration.");
    }

    private sealed record BalanceInput(
        string TemplateCode, int RuleVersion, string Goal, string AssetKey, int MaximumDurationDays,
        int PlayerBaseHp, int PlayerBaseAttack, int PlayerBaseDefense, int HpPerLevel,
        int AttackPerLevel, int DefensePerLevels, int HealHp, int RescueHp, int RescuesPerPlayer,
        Dictionary<string, DifficultyInput> DifficultyRules);

    private sealed record DifficultyInput(int BaseHpBonus, int HpPerExtraPlayer, int DefenseBonus);
}
