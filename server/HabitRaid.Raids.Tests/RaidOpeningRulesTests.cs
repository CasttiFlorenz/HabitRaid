using HabitRaid.Api.Modules.Raids.Domain;

internal static class RaidOpeningRulesTests
{
    internal static void Run()
    {
        var midnight = new DateTimeOffset(2026, 12, 14, 0, 0, 0, TimeSpan.FromHours(8));
        if (RaidOpening.NextMidnight(midnight.AddTicks(-1)) != midnight ||
            RaidOpening.NextMidnight(midnight.ToUniversalTime()) != midnight.AddDays(1))
            throw new Exception("Beijing midnight must be strictly after launch");

        var id = Guid.NewGuid();
        var first = RaidOpening.Character(Guid.NewGuid(), id, "  ", 1, RaidBalance.InitialGrowth, 1);
        if (first is not { Level: 1, MaxHp: 16, CurrentHp: 16, Attack: 6, Defense: 4, Alive: true })
            throw new Exception("Invalid initial character");
        first.Alive = false;
        first.CurrentHp = 0;
        first.RescuesUsed = 1;
        var next = RaidOpening.Character(Guid.NewGuid(), id, "  Sky ", 4, RaidBalance.InitialGrowth, 1);
        if (next is not { DisplayName: "Sky", MaxHp: 22, CurrentHp: 22, Attack: 9, Defense: 5,
            Alive: true, RescuesUsed: 0, RescueLimit: 1 } || first.CurrentHp != 0)
            throw new Exception("Unexpected carryover between launches");
        Console.WriteLine("Raid opening rules passed");
    }
}
