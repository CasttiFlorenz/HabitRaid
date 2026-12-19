using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Modules.Rewards.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Raids.Application;

internal sealed record PersonalResult(RaidExperienceReport Experience, RaidItemReport[] Items, string? NoRewardReason);
internal sealed record RaidReport(Guid RunId, string Phase, string Reason, DateTimeOffset EndedAtUtc,
    int FinalBossHp, long TeamContribution, int MyContribution, int? MyFinalHp, PersonalResult? Reward);

internal sealed class RaidReportService(HabitRaidDbContext db, RaidSettlementStore settlements)
{
    internal static RaidReport Project(RaidSettlement end, Guid actor, PersonalResult? reward)
    {
        var mine = end.Contributions.Single(c => c.AccountId == actor);
        var done = end.CompletedAtUtc != null;
        return new(end.RaidRunId, done ? "completed" : "settling", end.Reason.ToString(), end.EndedAtUtc,
            end.FinalBossHp, end.Contributions.Sum(c => (long)c.Contribution), mine.Contribution, mine.FinalHp,
            done ? reward ?? throw new InvalidOperationException("Missing personal result") : null);
    }

    internal async Task<RaidPreparationResult<RaidReport>> ReadAsync(Guid id, Guid actor, CancellationToken ct)
    {
        var run = await db.RaidRuns.AsNoTracking().SingleOrDefaultAsync(r => r.Id == id &&
            r.Participants.Any(p => p.AccountId == actor), ct);
        if (run == null) return new(null, "raid_run_not_found");
        var end = await settlements.FindAsync(id, ct);
        if (end == null) return new(null, "raid_not_ended");
        if (end.CompletedAtUtc == null) return new(Project(end, actor, null));

        var mine = end.Contributions.Single(c => c.AccountId == actor);
        var reason = RaidRewardRules.Calculate(end.Reason, mine, run.Rules).NoRewardReason;
        var entry = await db.ExperienceEntries.AsNoTracking()
            .SingleOrDefaultAsync(e => e.AccountId == actor && e.SourceId == id, ct);
        var xp = entry == null ? new RaidExperienceReport(0, null, null, null, null)
            : new RaidExperienceReport(entry.Amount, entry.ExperienceBefore, entry.ExperienceBefore + entry.Amount,
                entry.LevelBefore, entry.LevelAfter);
        var ids = await db.SettlementRewards.Where(x => x.RaidRunId == id && x.AccountId == actor && x.ItemId != null)
            .OrderBy(x => x.ItemId).Select(x => x.ItemId).ToListAsync(ct);
        var items = ids.Select(key =>
        {
            var (item, category) = ProfileItems.DescribeOwned(key!);
            return new RaidItemReport(item.Id, category, item.Name, item.Resource);
        }).ToArray();
        if (entry == null && items.Length == 0) reason ??= "no_recorded_grant";
        else reason = null;
        return new(Project(end, actor, new(xp, items, reason)));
    }
}
