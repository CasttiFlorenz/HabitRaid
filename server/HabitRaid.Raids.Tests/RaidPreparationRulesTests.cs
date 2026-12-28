using System.Text.Json;
using HabitRaid.Api.Modules.Raids.Application;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Modules.Squads.Domain;

internal static class RaidPreparationRulesTests
{
    public static void Run()
    {
        var startId = Guid.NewGuid();
        Check(new StartRaid(startId, 1).Valid && !new StartRaid(Guid.Empty, 1).Valid &&
            !new StartRaid(startId, 0).Valid && !new StartRaid(startId, -1).Valid, "start requires a versioned preparation");
        var template = new RaidTemplate { Id = Guid.NewGuid(), Code = "habits-guardian", Name = "Habits守护者" };
        var boss = RaidBalance.InitialBoss(Guid.NewGuid());
        boss.Difficulties.AddRange(RaidBalance.InitialDifficulties(boss.Id));
        var definition = new RaidDefinition
        {
            Template = template, Boss = boss,
            Rules = new RaidRuleVersion
            {
                Version = 1, MinimumPlayers = 2, MinimumLevel = 2, DurationMinutes = 1440,
                RaidBossRuleId = boss.Id, VictoryItemId = "leaf"
            }
        };
        var available = RaidPreparationService.ToOption(definition, [2, 3], policy: new(true));
        Check(available.Selectable && available.Difficulties.All(d => d.BossVersionId == boss.Id), "available option");
        var insufficient = RaidPreparationService.ToOption(definition, [1], policy: new(true));
        Check(!insufficient.Selectable &&
            insufficient.DisabledReasons.SequenceEqual(["insufficient_players", "insufficient_level"]), "disabled reasons");

        var input = new SaveRaidPreparation(template.Id, 1, null, null, [], "defeat-boss", 1440, "normal");
        var currentOption = RaidPreparationService.ToOption(definition, [2, 3], [new(1, "normal", 3, 100, 10, 5)]);
        Check(currentOption.Objectives.SequenceEqual(["timed-contribution"]) &&
            !RaidPreparationService.ValidConfiguration(currentOption, input) &&
            RaidPreparationService.ValidConfiguration(currentOption, input with { Objective = "timed-contribution" }),
            "Only timed challenges may be configured in normal operation");
        var unavailable = RaidPreparationService.ToOption(definition, [2, 3]);
        Check(!unavailable.Selectable && unavailable.Objectives.Length == 0, "Missing challenges must not enable legacy raids");
        Check(RaidPreparationService.ValidConfiguration(available, input), "valid configuration");
        Check(!RaidPreparationService.ValidConfiguration(available, input with { DurationMinutes = 1500 }), "duration step");
        Check(!RaidPreparationService.ValidConfiguration(available, input with { DurationMinutes = 11520 }), "duration bound");
        Check(!RaidPreparationService.ValidConfiguration(available, input with { Difficulty = "missing" }), "unknown difficulty");
        Check(!RaidPreparationService.ValidConfiguration(available, input with { Objective = "missing" }), "unknown objective");

        var preparation = new RaidPreparation { Id = Guid.NewGuid(), CurrentVersion = 1 };
        Check(RaidPreparationService.MatchesCurrent(null, null, null), "initial create");
        Check(RaidPreparationService.MatchesCurrent(preparation, preparation.Id, 1), "current edit");
        Check(!RaidPreparationService.MatchesCurrent(preparation, Guid.NewGuid(), 1), "previous preparation v1");
        Check(!RaidPreparationService.MatchesCurrent(preparation, preparation.Id, 2), "stale version");

        RaidPreparationMember ready = new() { Participating = true };
        RaidPreparationMember pending = new();
        RaidPreparationMember declined = new() { Participating = false };
        Check(RaidPreparationService.StartBlockers(2, [ready, pending], true, true)
            .SequenceEqual(["pending_confirmation", "insufficient_players"]), "pending member and quorum");
        Check(RaidPreparationService.StartBlockers(2, [ready, ready, declined], true, true).Length == 0,
            "decline is a decision, not a missing confirmation");
        Check(RaidPreparationService.StartBlockers(2, [ready, ready], false, false)
            .SequenceEqual(["raid_template_unavailable", "insufficient_level"]), "template and level");
        var prices = new RaidRuleVersion { AttackCost = 1, DefenseCost = 2, SupportCost = 3, RescueCost = 4,
            VictoryItemId = "leaf" };
        Check(RaidPreparationService.Affordable(2, prices) == new RaidAffordability(true, true, false, false),
            "action prices and exact balance");
        Check(RaidPreparationService.Affordable(0, prices) == new RaidAffordability(false, false, false, false),
            "zero balance cannot pay for an action");

        foreach (var phase in new[] { "none", "active", "settling", "completed" })
        {
            Check(RaidPreparationService.RunLobby(phase, null, true).CanCreate == (phase is "none" or "completed")
                && !RaidPreparationService.RunLobby(phase, null, false).CanCreate, "leader-only creation between runs");
        }
        RaidCosts costs = new(1, 2, 3, 4, "action_points");
        BattleMember me = new(Guid.NewGuid(), "me", true, 8, 16, false, false, 0);
        BattleMember ally = new(Guid.NewGuid(), "ally", false, 0, 16, true, true, 0);
        Check(RaidPreparationService.AvailableActions(true, 4, costs, false, [me, ally])
            == new BattleActions(true, true, false, true), "defense and rescue without a remaining night");
        Check(RaidPreparationService.AvailableActions(true, 3, costs, true,
            [me, ally with { Down = false, CanRescue = false, CurrentHp = 3 }])
            == new BattleActions(true, true, true, false), "support injured teammate");
        BattleActions none = new(false, false, false, false);
        Check(RaidPreparationService.AvailableActions(false, 5, costs, true, [me, ally]) == none &&
            RaidPreparationService.AvailableActions(true, 5, costs, true, [me with { Down = true }, ally]) == none &&
            RaidPreparationService.AvailableActions(true, 0, costs, true, [me, ally]) == none,
            "ended, down or unable to pay");

        var account = Guid.NewGuid();
        var priorMembership = new RaidPreparationMember { AccountId = account, MembershipId = Guid.NewGuid(), Participating = true };
        var currentMembership = new SquadMembership { AccountId = account, Id = Guid.NewGuid(), Role = "Member" };
        var live = RaidPreparationService.LiveMembers([priorMembership], [currentMembership]);
        Check(RaidPreparationService.CountReady(live) == 0, "rejoined membership does not inherit confirmation");
        Check(RaidPreparationService.CountReady([priorMembership, new() { Participating = false }, new()]) == 1,
            "opted-out and pending members do not count");

        try
        {
            JsonSerializer.Deserialize<ChooseRaidParticipation>("""{"accountId":"spoofed","Participating":true}""");
            throw new Exception("Participation request accepted an injected account");
        }
        catch (JsonException)
        {
            // The endpoint uses the same contract with the web JSON defaults.
        }
        Console.WriteLine("Raid preparation rules passed");
    }

    private static void Check(bool condition, string scenario)
    {
        if (!condition) throw new Exception($"Raid preparation rule failed: {scenario}");
    }
}
