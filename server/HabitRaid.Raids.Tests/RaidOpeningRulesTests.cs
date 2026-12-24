using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Modules.Raids.Application;
using HabitRaid.Api.Modules.Raids.Domain;

internal static class RaidOpeningRulesTests
{
    internal static void Run()
    {
        var habit = Guid.NewGuid();
        if (RaidBalance.Inspiration(6, 1, []) != new RaidInspiration(0, 0, 5) ||
            RaidBalance.Inspiration(6, 1, [habit, habit]) != new RaidInspiration(1, 10, 6) ||
            RaidBalance.Inspiration(6, 1, [habit, Guid.NewGuid()]) != new RaidInspiration(2, 20, 6) ||
            RaidBalance.Inspiration(5, 1, [habit]).ExpectedDamage != 4 ||
            RaidBalance.Inspiration(1, 2, [habit]).ExpectedDamage != 1 ||
            RaidBalance.Inspiration(8, 1, Enumerable.Range(0, 7).Select(_ => Guid.NewGuid())) != new RaidInspiration(5, 50, 11))
            throw new Exception("Inspiration must deduplicate, cap and round once after defense");
        var subscriptions = new HabitRaid.Api.Realtime.RaidSubscriptions();
        var subscriptionId = Guid.NewGuid();
        subscriptions.Entries[("first", subscriptionId)] = (subscriptionId, subscriptionId);
        subscriptions.Entries[("first", Guid.NewGuid())] = (subscriptionId, subscriptionId);
        subscriptions.Entries[("another", subscriptionId)] = (subscriptionId, subscriptionId);
        subscriptions.Remove("first");
        if (subscriptions.Entries.Single().Key.Connection != "another")
            throw new Exception("Disconnect did not isolate subscriptions");
        var deadline = DateTimeOffset.UnixEpoch.AddDays(1);
        if (RaidEnd.Decide(deadline.AddTicks(-1), deadline, 0, true) != RaidEndReason.Victory ||
            RaidEnd.Decide(deadline, deadline, 0, true) != RaidEndReason.Timeout ||
            RaidEnd.Decide(deadline.AddSeconds(-1), deadline, 5, false) != RaidEndReason.Wipe ||
            RaidEnd.Decide(deadline.AddSeconds(-1), deadline, 5, true) != null)
            throw new Exception("Invalid end precedence");
        var attack = new SubmitRaidAction(Guid.NewGuid(), "attack", 0);
        if (RaidActionService.Validate(attack) != null ||
            RaidActionService.Validate(attack with { ExpectedVersion = null }) == null ||
            RaidActionService.Validate(attack with { ExpectedVersion = -1 }) == null ||
            RaidActionService.Validate(attack with { RequestId = Guid.Empty }) == null ||
            RaidActionService.Validate(attack with { Kind = "unknown" }) == null)
            throw new Exception("Invalid raid action contract");
        if (RaidBalance.CalculateAttackDamage(6, 1, 16) != 5 ||
            RaidBalance.CalculateAttackDamage(6, 10, 16) != 1 ||
            RaidBalance.CalculateAttackDamage(6, 1, 2) != 2 ||
            RaidBalance.CalculateAttackDamage(6, 1, 0) != 0)
            throw new Exception("Attack must credit actual damage without overkill");

        var caster = Guid.NewGuid();
        var target = Guid.NewGuid();
        var defense = attack with { Kind = "defense", TargetMembershipId = target };
        if (RaidActionService.Validate(defense) != null ||
            RaidActionService.Validate(defense with { Kind = "support" }) != null ||
            RaidActionService.Validate(defense with { TargetMembershipId = null }) == null ||
            RaidActionService.Validate(attack with { TargetMembershipId = target }) == null ||
            RaidBalance.Healing(5, 1, 16) != 5 || RaidBalance.Healing(5, 14, 16) != 2 ||
            RaidBalance.Healing(5, 16, 16) != 0 || RaidBalance.Healing(5, 0, 16) != 0)
            throw new Exception("Invalid defense or support rules");
        var rescue = defense with { Kind = "rescue" };
        if (RaidActionService.Validate(rescue) != null ||
            RaidActionService.Validate(rescue with { TargetMembershipId = Guid.Empty }) == null ||
            RaidActionService.Validate(rescue with { TargetMembershipId = null }) == null)
            throw new Exception("Rescue requires an explicit target");
        var fallen = new RaidCharacter { DisplayName = "Test", RescueLimit = 1, MaxHp = 3 };
        if (fallen.RescueBlocker != null || fallen.Rescue(4) != 3 || !fallen.Alive ||
            fallen.RescuesUsed != 1 || fallen.RescueBlocker != "raid_target_alive")
            throw new Exception("Rescue must restore capped HP exactly once");
        fallen.CurrentHp = 0;
        fallen.Alive = false;
        if (fallen.RescueBlocker != "raid_rescue_exhausted")
            throw new Exception("Second fall refreshed rescue limit");

        RaidAction[] shields = [
            new() { AccountId = target, Kind = "defense", VersionAfter = 2, EffectAmount = 4 },
            new() { AccountId = caster, TargetAccountId = target, Kind = "defense", VersionAfter = 1, EffectAmount = 4 }
        ];
        var credits = RaidShields.Credits(shields, [new() { AccountId = target, Mitigated = 5 }]).ToArray();
        if (!credits.SequenceEqual(new[] { (shields[1], target, 4), (shields[0], target, 1) }) ||
            RaidShields.Credits(shields, [new() { AccountId = target, Mitigated = 0 }]).Any())
            throw new Exception("Unused shield granted contribution");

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
