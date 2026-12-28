using System.Text.Json.Serialization;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Modules.Squads.Domain;

namespace HabitRaid.Api.Modules.Raids.Application;

[JsonUnmappedMemberHandling(JsonUnmappedMemberHandling.Disallow)]
internal sealed record SaveRaidPreparation(Guid TemplateId, int TemplateVersion, Guid? PreparationId, int? ExpectedVersion,
    Guid[]? ParticipantMembershipIds, string? Objective, int DurationMinutes, string? Difficulty);

[JsonUnmappedMemberHandling(JsonUnmappedMemberHandling.Disallow)]
internal sealed record ChooseRaidParticipation(Guid PreparationId, int Version, bool? Participating);

internal sealed record RaidPreparationResult<T>(T? Value, string? Error = null) where T : class;
internal sealed record RaidPreparationView(Guid PreparationId, int Version, Guid TemplateId, int TemplateVersion,
    string Objective, int DurationMinutes, string Difficulty, int ReadyCount, RaidPreparationMemberView[] Members,
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] RaidChallenge? Challenge = null);
internal sealed record RaidPreparationMemberView(Guid MembershipId, bool? Participating);
internal sealed record RaidParticipationView(Guid PreparationId, int Version, Guid MembershipId, bool Participating,
    int ReadyCount);
internal sealed record RaidDuration(int Minimum, int Maximum, int Step, string Unit);
internal sealed record RaidDifficulty(string Code, Guid BossVersionId, int BossMaxHp, int BossDefense,
    int HpPerExtraPlayer, int VictoryExperience);
internal sealed record RaidCosts(int Attack, int Defense, int Support, int Rescue, string Unit);
internal sealed record RaidOption(Guid TemplateId, int TemplateVersion, string Code, string Name, int MinimumPlayers,
    int MinimumLevel, RaidCosts Costs, bool Selectable, string[] DisabledReasons, string[] Objectives,
    RaidDuration Duration, RaidDifficulty[] Difficulties, RaidChallenge[]? Challenges = null);

internal sealed partial class RaidPreparationService
{
    internal static RaidOption ToOption(RaidDefinition definition, int[] levels, RaidChallenge[]? challenges = null, RaidLaunchPolicy? policy = null)
    {
        var rules = definition.Rules;
        var balance = RaidBalance.Get(definition);
        List<string> reasons = [];
        if (levels.Length < rules.MinimumPlayers) reasons.Add("insufficient_players");
        if (levels.Count(level => level >= rules.MinimumLevel) < Math.Min(levels.Length, rules.MinimumPlayers))
            reasons.Add("insufficient_level");
        List<string> objectives = [];
        if (policy?.AllowLegacy == true) objectives.Add(balance.Goal);
        if (challenges is { Length: > 0 }) objectives.Add(RaidChallenge.Objective);
        if (objectives.Count == 0) reasons.Add("raid_template_unavailable");
        return new(definition.Template.Id, rules.Version, definition.Template.Code, definition.Template.Name,
            rules.MinimumPlayers, rules.MinimumLevel,
            new(rules.AttackCost, rules.DefenseCost, rules.SupportCost, rules.RescueCost, "action_points"),
            reasons.Count == 0, reasons.ToArray(), objectives.ToArray(),
            new(balance.MinimumDurationMinutes, balance.MaximumDurationMinutes, balance.DurationStepMinutes, "minutes"),
            balance.Difficulties.Select(code =>
            {
                var stats = balance.BossStats(code, rules.MinimumPlayers);
                return new RaidDifficulty(code, rules.RaidBossRuleId, stats.MaxHp, stats.Defense,
                    definition.Boss.Difficulties.Single(d => d.Code == code).HpPerExtraPlayer,
                    balance.VictoryExperience(code));
            }).ToArray(), challenges);
    }

    internal static bool ValidConfiguration(RaidOption option, SaveRaidPreparation input) =>
        option.Objectives.Contains(input.Objective) &&
        (input.Objective != RaidChallenge.Objective || option.Challenges!.Any(d => d.Difficulty == input.Difficulty)) && option.Difficulties.Any(d => d.Code == input.Difficulty) &&
        input.DurationMinutes >= option.Duration.Minimum && input.DurationMinutes <= option.Duration.Maximum &&
        (input.DurationMinutes - option.Duration.Minimum) % option.Duration.Step == 0;

    internal static RaidPreparationMember[] LiveMembers(RaidPreparationMember[] members, SquadMembership[] roster)
    {
        var activeIds = roster.Select(m => m.Id).ToHashSet();
        return members.Where(m => activeIds.Contains(m.MembershipId)).ToArray();
    }

    internal static bool MatchesCurrent(RaidPreparation? preparation, Guid? preparationId, int? version) =>
        preparation?.Id == preparationId && preparation?.CurrentVersion == version;

    internal static int CountReady(RaidPreparationMember[] members) => members.Count(member => member.Participating == true);

    private static RaidPreparationView ToView(RaidPreparation preparation, RaidPreparationVersion version,
        RaidRuleVersion rule, RaidPreparationMember[] members) =>
        new(preparation.Id, version.Version, rule.RaidTemplateId, rule.Version, version.Objective,
            version.DurationMinutes, version.Difficulty, CountReady(members),
            members.Select(m => new RaidPreparationMemberView(m.MembershipId, m.Participating)).ToArray());
}
