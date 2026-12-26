using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.Raids.Domain;

namespace HabitRaid.Api.Modules.Raids.Application;

internal static class RaidAttack
{
    internal static async Task<(int Damage, int? Stacks)> AttackEffectAsync(this RaidRun run, int attack, Guid accountId,
        DateTimeOffset now, CheckInService checkIns, CancellationToken ct)
    {
        var rules = run.Rules;
        var habits = await checkIns.AchievedHabitIdsAsync(accountId, now, ct);
        var inspiration = RaidBalance.Inspiration(attack, rules.BossDefense, habits,
            rules.StackLimit, rules.BonusPerStack);
        var damage = rules.ChallengeVersion == null
            ? Math.Min(run.BossHp, inspiration.ExpectedDamage)
            : inspiration.ExpectedDamage;
        return (damage, inspiration.Stacks);
    }
}
