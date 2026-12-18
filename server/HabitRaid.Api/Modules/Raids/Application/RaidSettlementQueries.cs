using System.Data;
using System.Globalization;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Rewards.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Raids.Application;

internal sealed record RaidHistoryEntry(Guid RaidRunId, Guid SquadId, string SquadName,
    DateTimeOffset EndedAtUtc, string Outcome, string Phase);
internal sealed record RaidHistoryPage(RaidHistoryEntry[] Items, string? NextCursor);

internal sealed record RaidHistoryCursor(DateTimeOffset EndedAtUtc, Guid RaidRunId)
{
    internal static RaidHistoryCursor? Parse(string value)
    {
        var fields = value.Split('.', 2);
        return fields.Length == 2 &&
            long.TryParse(fields[0], NumberStyles.None, CultureInfo.InvariantCulture, out var ticks) &&
            ticks >= DateTime.MinValue.Ticks && ticks <= DateTime.MaxValue.Ticks &&
            Guid.TryParseExact(fields[1], "N", out var id)
            ? new(new DateTimeOffset(ticks, TimeSpan.Zero), id)
            : null;
    }

    internal static string From(RaidHistoryEntry entry) =>
        FormattableString.Invariant($"{entry.EndedAtUtc.UtcTicks}.{entry.RaidRunId:N}");
}

internal sealed record TeamContribution(string? DisplayName, bool IsMe, int Contribution, int? FinalHp);
internal sealed record RaidExperienceReport(long Amount, long? ExperienceBefore, long? ExperienceAfter,
    int? LevelBefore, int? LevelAfter);
internal sealed record RaidItemReport(string Id, string Category, string Name, string Resource);
internal sealed record PersonalRaidRewards(RaidExperienceReport? Experience, RaidItemReport[] Items, string? NoRewardReason);
internal sealed record RaidSettlementReport(RaidHistoryEntry Raid, int FinalBossHp, DateTimeOffset? CompletedAtUtc,
    TeamContribution[] Team, PersonalRaidRewards? MyRewards);

internal sealed class RaidSettlementQueries(HabitRaidDbContext db)
{
    internal async Task<RaidHistoryPage> HistoryAsync(Guid viewerId, int pageSize, RaidHistoryCursor? cursor,
        CancellationToken ct)
    {
        var visible = db.RaidSettlements.AsNoTracking()
            .Where(s => s.Contributions.Any(c => c.AccountId == viewerId));
        if (cursor is not null)
            visible = visible.Where(s => s.EndedAtUtc < cursor.EndedAtUtc ||
                (s.EndedAtUtc == cursor.EndedAtUtc && s.RaidRunId.CompareTo(cursor.RaidRunId) < 0));

        var rows = await (from settlement in visible
                          join run in db.RaidRuns on settlement.RaidRunId equals run.Id
                          orderby settlement.EndedAtUtc descending, settlement.RaidRunId descending
                          select new { Settlement = settlement, run.Rules.SquadId, run.Rules.SquadName })
            .Take(pageSize + 1).ToArrayAsync(ct);
        var items = rows.Take(pageSize).Select(row => new RaidHistoryEntry(row.Settlement.RaidRunId,
            row.SquadId, row.SquadName, row.Settlement.EndedAtUtc, row.Settlement.Reason.ToString(),
            row.Settlement.Phase.ToString())).ToArray();
        return new(items, rows.Length > pageSize ? RaidHistoryCursor.From(items[^1]) : null);
    }

    internal async Task<RaidSettlementReport?> ReportAsync(Guid runId, Guid viewerId, CancellationToken ct)
    {
        await using var transaction = await db.Database.BeginTransactionAsync(IsolationLevel.RepeatableRead, ct);
        var settlement = await db.RaidSettlements.AsNoTracking().Include(s => s.Contributions)
            .SingleOrDefaultAsync(s => s.RaidRunId == runId && s.Contributions.Any(c => c.AccountId == viewerId), ct);
        if (settlement is null) return null;

        var run = await db.RaidRuns.AsNoTracking().SingleAsync(r => r.Id == runId, ct);
        var names = await db.RaidCharacters.AsNoTracking().Where(c => c.RaidRunId == runId)
            .ToDictionaryAsync(c => c.AccountId, c => c.DisplayName, ct);
        var team = settlement.Contributions.OrderBy(c => c.AccountId).Select(c => new TeamContribution(
            names.GetValueOrDefault(c.AccountId), c.AccountId == viewerId, c.Contribution, c.FinalHp)).ToArray();
        var mine = settlement.CompletedAtUtc is null ? null : await RewardsAsync(settlement, run.Rules, viewerId, ct);
        await transaction.CommitAsync(ct);
        return new(new(runId, run.Rules.SquadId, run.Rules.SquadName, settlement.EndedAtUtc,
            settlement.Reason.ToString(), settlement.Phase.ToString()), settlement.FinalBossHp,
            settlement.CompletedAtUtc, team, mine);
    }

    private async Task<PersonalRaidRewards> RewardsAsync(RaidSettlement settlement, RaidRunRules rules,
        Guid viewerId, CancellationToken ct)
    {
        var grants = await db.SettlementRewards.AsNoTracking()
            .Where(g => g.RaidRunId == settlement.RaidRunId && g.AccountId == viewerId)
            .OrderBy(g => g.RewardKey).ToArrayAsync(ct);
        var items = grants.Where(g => g.ItemId != null).Select(g =>
        {
            var (item, category) = ProfileItems.DescribeOwned(g.ItemId!);
            return new RaidItemReport(item.Id, category, item.Name, item.Resource);
        }).ToArray();
        var xp = grants.SingleOrDefault(g => g.ExperienceSourceId != null);
        RaidExperienceReport? experience = null;
        if (xp is not null)
        {
            var entry = await db.ExperienceEntries.AsNoTracking().SingleAsync(e =>
                e.AccountId == viewerId && e.SourceId == xp.ExperienceSourceId, ct);
            experience = new(entry.Amount, entry.ExperienceBefore, entry.ExperienceBefore + entry.Amount,
                entry.LevelBefore, entry.LevelAfter);
        }
        var missingReason = grants.Length == 0
            ? RaidRewardRules.Calculate(settlement.Reason,
                settlement.Contributions.Single(c => c.AccountId == viewerId), rules).NoRewardReason
                ?? "no_recorded_reward"
            : null;
        return new(experience, items, missingReason);
    }
}
