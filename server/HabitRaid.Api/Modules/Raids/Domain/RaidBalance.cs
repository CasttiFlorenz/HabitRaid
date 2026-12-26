using System.Text.Json;
using HabitRaid.Api.Modules.Raids.Infrastructure;

namespace HabitRaid.Api.Modules.Raids.Domain;

internal sealed record RaidNightDamage(int MissedHabits, int BaseDamage, int Shield, int ExpectedDamage);

internal sealed record RaidInspiration(int Stacks, int BonusPercent, int ExpectedDamage);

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

    // The embedded v1 file supplies seed data and the player growth profile.
    // Runtime boss attributes always come from the selected immutable database version.
    internal static RaidBossRule InitialBoss(Guid id) => new()
    {
        Id = id, MaxHp = 12, Defense = 1, DamagePerMiss = 2, NightDamageCap = 20,
        AssetKey = Version1.AssetKey, BalanceVersion = Version1.RuleVersion, NightFormula = "capped-linear-v1"
    };

    internal static IEnumerable<RaidBossDifficulty> InitialDifficulties(Guid bossId) =>
        Version1.DifficultyRules.Select(pair => new RaidBossDifficulty
        {
            RaidBossRuleId = bossId, Code = pair.Key, BaseHpBonus = pair.Value.BaseHpBonus,
            HpPerExtraPlayer = pair.Value.HpPerExtraPlayer, DefenseBonus = pair.Value.DefenseBonus
        });

    public static RaidBalance Get(RaidDefinition definition) =>
        Find(definition) ?? throw new InvalidOperationException("No balance profile for this raid rule version.");

    public static RaidBalance? Find(RaidDefinition definition) =>
        definition.Template.Code == Version1.TemplateCode && definition.Boss.BalanceVersion == Version1.RuleVersion
            && definition.Boss.NightFormula == "capped-linear-v1"
            && Version1.DifficultyRules.Keys.All(code => definition.Boss.Difficulties.Any(d => d.Code == code))
            ? new RaidBalance(definition, Version1)
            : null;

    public string Goal => input.Goal;
    public string AssetKey => definition.Boss.AssetKey;
    public int MinimumDurationMinutes => definition.Rules.DurationMinutes;
    public int MaximumDurationMinutes => input.MaximumDurationDays * DurationStepMinutes;
    public int DurationStepMinutes => (int)TimeSpan.FromDays(1).TotalMinutes;
    public string[] Difficulties => input.DifficultyRules.Keys.ToArray();
    public int HealHp => input.HealHp;
    public int RescueHp => input.RescueHp;
    public int RescuesPerPlayer => input.RescuesPerPlayer;

    public int VictoryExperience(string difficulty) =>
        checked(definition.Rules.VictoryExperience * (difficulty == "hard" ? 2 : 1));

    public (int MaxHp, int Defense) BossStats(string difficulty, int playerCount)
    {
        if (playerCount < definition.Rules.MinimumPlayers)
            throw new ArgumentOutOfRangeException(nameof(playerCount));

        var modifier = definition.Boss.Difficulties.Single(d => d.Code == difficulty);
        return (definition.Boss.MaxHp + modifier.BaseHpBonus
               + modifier.HpPerExtraPlayer * (playerCount - definition.Rules.MinimumPlayers),
                definition.Boss.Defense + modifier.DefenseBonus);
    }

    internal static PlayerGrowth InitialGrowth { get; } = new(Version1.RuleVersion,
        Version1.PlayerBaseHp, Version1.PlayerBaseAttack, Version1.PlayerBaseDefense,
        Version1.HpPerLevel, Version1.AttackPerLevel, Version1.DefensePerLevels, Version1.RescuesPerPlayer);

    public (int MaxHp, int Attack, int Defense) PlayerStats(int level) =>
        InitialGrowth.Stats(level, definition.Rules.MinimumLevel);

    public int AttackDamage(int attack, int bossDefense) => CalculateAttackDamage(attack, bossDefense, int.MaxValue);

    internal static int Healing(int healHp, int currentHp, int maxHp) =>
        currentHp <= 0 ? 0 : Math.Min(healHp, Math.Max(0, maxHp - currentHp));

    // HP-based battles cap this boosted value at the remaining boss health.
    internal static RaidInspiration Inspiration(int attack, int bossDefense, IEnumerable<Guid> achievedHabitIds,
        int maxStacks = 5, int percentPerStack = 10)
    {
        var stacks = achievedHabitIds.Distinct().Take(maxStacks).Count();
        var percent = checked(stacks * percentPerStack);
        var baseDamage = CalculateAttackDamage(attack, bossDefense, int.MaxValue);
        var damage = decimal.Round(baseDamage * (100m + percent) / 100m, MidpointRounding.AwayFromZero);
        return new(stacks, percent, checked((int)damage));
    }

    internal static int CalculateAttackDamage(int attack, int bossDefense, int remainingHp) =>
        Math.Min(remainingHp, Math.Max(1, attack - bossDefense));

    public int NightDamage(int missedHabits, int shield = 0) =>
        CalculateNightDamage(missedHabits, definition.Boss.DamagePerMiss, definition.Boss.NightDamageCap, shield).ExpectedDamage;

    internal static RaidNightDamage CalculateNightDamage(int missedHabits, int damagePerMiss, int nightDamageCap,
        int shield = 0)
    {
        ArgumentOutOfRangeException.ThrowIfNegative(missedHabits);
        ArgumentOutOfRangeException.ThrowIfNegative(shield);
        ArgumentOutOfRangeException.ThrowIfNegative(damagePerMiss);
        ArgumentOutOfRangeException.ThrowIfNegative(nightDamageCap);
        var damage = (int)Math.Min(nightDamageCap, (long)damagePerMiss * missedHabits);
        return new(missedHabits, damage, shield, Math.Max(0, damage - shield));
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
