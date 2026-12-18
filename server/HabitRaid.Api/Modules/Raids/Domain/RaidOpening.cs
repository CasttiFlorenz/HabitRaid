using HabitRaid.Api.Modules.CheckIns.Application;

namespace HabitRaid.Api.Modules.Raids.Domain;

internal sealed record RaidOpeningPreview(int BossMaxHp, int BossDefense, DateTimeOffset? NextMidnight,
    int MissedHabits, int NightDamage, RaidCharacter[] Characters, DateTimeOffset EndsAt);

internal static class RaidOpening
{
    internal static DateTimeOffset NextMidnight(DateTimeOffset startedAt) =>
        new(CheckInCalendar.StartUtc(CheckInCalendar.DateAt(startedAt.UtcDateTime).AddDays(1)));

    internal static RaidCharacter Character(Guid runId, Guid accountId, string? nickname,
        int level, PlayerGrowth growth, int minimumLevel)
    {
        var stats = growth.Stats(level, minimumLevel);
        return new RaidCharacter
        {
            RaidRunId = runId, AccountId = accountId, Level = level, GrowthVersion = growth.Version,
            DisplayName = string.IsNullOrWhiteSpace(nickname) ? "冒险者" : nickname.Trim(),
            MaxHp = stats.MaxHp, CurrentHp = stats.MaxHp, Attack = stats.Attack, Defense = stats.Defense,
            Alive = true, RescueLimit = growth.RescuesPerPlayer
        };
    }
}
