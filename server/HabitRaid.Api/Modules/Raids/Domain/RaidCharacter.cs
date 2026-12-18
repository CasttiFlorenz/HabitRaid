namespace HabitRaid.Api.Modules.Raids.Domain;

internal sealed record PlayerGrowth(int Version, int BaseHp, int BaseAttack, int BaseDefense,
    int HpPerLevel, int AttackPerLevel, int DefensePerLevels, int RescuesPerPlayer)
{
    internal (int MaxHp, int Attack, int Defense) Stats(int level, int minimumLevel)
    {
        ArgumentOutOfRangeException.ThrowIfLessThan(level, minimumLevel);
        var growth = level - minimumLevel;
        checked
        {
            return (BaseHp + HpPerLevel * growth, BaseAttack + AttackPerLevel * growth,
                BaseDefense + growth / DefensePerLevels);
        }
    }
}

internal sealed class RaidCharacter
{
    public Guid RaidRunId { get; init; }
    public Guid AccountId { get; init; }
    public required string DisplayName { get; init; }
    public int GrowthVersion { get; init; }
    public int Level { get; init; }
    public int MaxHp { get; init; }
    public int CurrentHp { get; set; }
    public int Attack { get; init; }
    public int Defense { get; init; }
    public bool Alive { get; set; }
    public int RescuesUsed { get; set; }
    public int RescueLimit { get; init; }

    internal string? RescueBlocker => Alive ? "raid_target_alive" :
        RescuesUsed >= RescueLimit ? "raid_rescue_exhausted" : null;

    internal int Rescue(int hp)
    {
        if (RescueBlocker != null) throw new InvalidOperationException(RescueBlocker);
        ArgumentOutOfRangeException.ThrowIfNegativeOrZero(hp);
        CurrentHp = Math.Min(MaxHp, hp);
        Alive = true;
        RescuesUsed++;
        return CurrentHp;
    }
}
