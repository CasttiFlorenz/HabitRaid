using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.Raids.Domain;

namespace HabitRaid.Api.Modules.Raids.Application;

internal static class RaidAttack
{
    internal static async Task<int> AttackDamageAsync(this RaidRun run, int attack, Guid accountId,
        DateTimeOffset now, CheckInService checkIns, CancellationToken ct)
    {
        var rules = run.Rules;
        if (rules.ChallengeVersion == null)
            return RaidBalance.CalculateAttackDamage(attack, rules.BossDefense, run.BossHp);
        var habits = await checkIns.AchievedHabitIdsAsync(accountId, now, ct);
        return RaidBalance.Inspiration(attack, rules.BossDefense, habits,
            rules.MaxStacks!.Value, rules.InspirationPercent!.Value).ExpectedDamage;
    }
}
