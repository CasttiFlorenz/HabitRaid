using HabitRaid.Api.Modules.Notifications.Domain;
using HabitRaid.Api.Modules.Notifications.Infrastructure;
using HabitRaid.Api.Modules.Raids.Application;
using Microsoft.Extensions.Configuration;
using HabitRaid.Api.Modules.Raids.Domain;

internal static class RaidRewardRulesTests
{
    internal static void Run()
    {
        var frozen = new RaidRunRules(Guid.NewGuid(), "Squad", Guid.NewGuid(), "habits-guardian", "Guardian",
            Guid.NewGuid(), 1, "defeat-boss", "normal", 1440, 2, 1, 24, 2, 2, 20, 1, 1, 1, 1, 10, "leaf");
        var run = Guid.NewGuid();
        var contributor = Guid.NewGuid();
        var idle = Guid.NewGuid();
        List<RaidSettlementContribution> contributions =
        [
            new() { RaidRunId = run, AccountId = idle, Contribution = 0, FinalHp = 16 },
            new() { RaidRunId = run, AccountId = contributor, Contribution = 1, FinalHp = 0 }
        ];
        var victory = new RaidSettlement { RaidRunId = run, Reason = RaidEndReason.Victory, Contributions = contributions };
        var config = new ConfigurationBuilder().AddInMemoryCollection().Build();
        Require(RaidIntervals.Read(config) == new RaidIntervals(TimeSpan.FromSeconds(5), TimeSpan.FromSeconds(30)),
            "Invalid background defaults");
        config["Raids:ScanSeconds"] = "0";
        try { RaidIntervals.Read(config); throw new Exception("Zero interval accepted"); }
        catch (InvalidOperationException) { }
        var notice = new SettlementNotification { Id = Guid.NewGuid(), RaidRunId = run, AccountId = contributor };
        var key = ReportNotice.From(notice);
        notice.Attempts++;
        Require(key == ReportNotice.From(notice) && key.NotificationId == notice.Id && key.RunId == run,
            "Retry changed the report target");
        var personal = new PersonalResult(new(10, 0, 10, 1, 2), [], null);
        foreach (var phase in new[] { SettlementPhase.Failed, SettlementPhase.Processing, SettlementPhase.Pending })
        {
            victory.Phase = phase;
            Require(RaidReportService.Project(victory, contributor, personal) is { Phase: "settling", Reward: null },
                "Uncommitted reward visible");
        }
        victory.Phase = SettlementPhase.Completed;
        victory.CompletedAtUtc = DateTimeOffset.UtcNow;
        Require(RaidReportService.Project(victory, contributor, personal) is
            { MyFinalHp: 0, MyContribution: 1, TeamContribution: 1, Reward.Experience.Amount: 10 },
            "Report omitted downed contributor");
        var results = RaidRewardRules.Calculate(victory, frozen);
        Require(results.Single(g => g.AccountId == contributor) is
                { Experience: 10, ItemId: "leaf", NoRewardReason: null },
            "A contributor at the eligibility boundary lost the configured reward after being knocked down");
        Require(results.Single(g => g.AccountId == idle) is
                { Experience: 0, ItemId: null, NoRewardReason: "no_contribution" },
            "A participant without contribution received a victory reward");
        Require(results.SequenceEqual(RaidRewardRules.Calculate(victory, frozen)),
            "Repeated calculations must be deterministic");
        Require(contributions[0].Contribution == 0 && contributions[1].Contribution == 1 &&
            contributions[1].FinalHp == 0, "Reward calculation modified the end snapshot");

        var newer = frozen with { RuleVersion = 2, VictoryExperience = 15, VictoryItemId = "tide" };
        Require(RaidRewardRules.Calculate(victory, newer).Single(g => g.AccountId == contributor) is
                { Experience: 15, ItemId: "tide" } &&
            results.SequenceEqual(RaidRewardRules.Calculate(victory, frozen)),
            "Rewards must follow the supplied frozen rule version");

        foreach (var reason in new[] { RaidEndReason.Wipe, RaidEndReason.Timeout })
        {
            var failure = new RaidSettlement { RaidRunId = run, Reason = reason, Contributions = contributions };
            var expectedReason = reason == RaidEndReason.Wipe ? "raid_wipe" : "raid_timeout";
            Require(RaidRewardRules.Calculate(failure, frozen).All(g =>
                g.Experience == 0 && g.ItemId is null && g.NoRewardReason == expectedReason),
                "A loss awarded the victory prize or omitted its reason");
        }
        var larger = new RaidSettlement
        {
            RaidRunId = run, Reason = RaidEndReason.Victory,
            Contributions =
            [
                new() { RaidRunId = run, AccountId = contributor, Contribution = 12 },
                new() { RaidRunId = run, AccountId = idle, Contribution = 3 }
            ]
        };
        Require(RaidRewardRules.Calculate(larger, frozen).All(g => g.Experience == (g.AccountId == contributor ? 8 : 2) && g.ItemId == "leaf"),
            "Split the frozen pool by contribution");
        var split = RaidRewardRules.Calculate(larger, frozen with { VictoryExperience = 7 });
        Require(split.Sum(g => g.Experience) == 6 && split.Single(g => g.AccountId == contributor).Experience == 5,
            "Floor each share independently");
        foreach (var reason in new[] { RaidEndReason.Timeout, RaidEndReason.Wipe })
        {
            foreach (var percent in new[] { 100, 200 })
            {
                var challenge = new RaidSettlement
                {
                    RaidRunId = run, Reason = reason, ExperiencePercent = percent,
                    Contributions =
                    [
                        new() { AccountId = contributor, Contribution = 40, FinalHp = 0 },
                        new() { AccountId = idle, Contribution = 15, FinalHp = 0 },
                        new() { AccountId = Guid.NewGuid(), Contribution = 0, FinalHp = 0 }
                    ]
                };
                var rewards = RaidRewardRules.Calculate(challenge, frozen with { ChallengeVersion = 2, ExperiencePercent = 300 });
                Require(rewards.Single(x => x.AccountId == contributor).Experience == 40 * percent / 100 &&
                    rewards.Single(x => x.AccountId == idle).Experience == 15 * percent / 100 &&
                    rewards.Single(x => x.Experience == 0) is { ItemId: null, NoRewardReason: "no_contribution" },
                    "A downed challenge participant receives their own XP using the settlement snapshot");
                Require(rewards.Count(x => x.ItemId == "leaf") == (reason == RaidEndReason.Timeout ? 2 : 0),
                    "Item eligibility is independent of experience");
            }
        }
        Console.WriteLine("Raid rewards: zero/positive contribution, knockout, deterministic replay, loss and frozen rules passed");
    }

    private static void Require(bool condition, string message)
    {
        if (!condition) throw new InvalidOperationException(message);
    }
}
