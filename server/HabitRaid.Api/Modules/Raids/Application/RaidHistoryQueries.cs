using System.Data;
using System.Globalization;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Raids.Application;

internal sealed record RaidHistoryEntry(Guid RaidRunId, Guid SquadId, string SquadName,
    DateTimeOffset EndedAtUtc, string Outcome, string Phase);
internal sealed record RaidHistoryPage(RaidHistoryEntry[] Items, string? NextCursor);
internal sealed record RaidRecord(Guid Id, Guid RaidRunId, string SquadName, DateTime OccurredAtUtc,
    string Kind, string? ActionKind, int PointCost, int EffectAmount, string? Outcome, string? Phase, int Contribution);
internal sealed record RaidRecordPage(RaidRecord[] Items, int Page, int PageSize, long TotalCount, bool HasMore);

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

internal sealed class RaidHistoryQueries(HabitRaidDbContext db)
{
    internal async Task<RaidRecordPage> RecordsAsync(Guid viewerId, int page, int pageSize, CancellationToken ct)
    {
        await using var transaction = await db.Database.BeginTransactionAsync(IsolationLevel.RepeatableRead, ct);
        var actions = db.RaidActions.Where(a => a.AccountId == viewerId).Select(a => new
        {
            a.Id, a.RaidRunId, Occurred = a.CreatedAt, ActionKind = (string?)a.Kind,
            a.PointCost, a.EffectAmount, Outcome = (RaidEndReason?)null, Phase = (SettlementPhase?)null,
            Contribution = a.ContributionAfter - a.ContributionBefore
        });
        var settlements = from s in db.RaidSettlements
                          from c in s.Contributions
                          where c.AccountId == viewerId
                          select new
                          {
                              Id = s.RaidRunId, s.RaidRunId, Occurred = s.EndedAtUtc, ActionKind = (string?)null,
                              PointCost = 0, EffectAmount = 0, Outcome = (RaidEndReason?)s.Reason,
                              Phase = (SettlementPhase?)s.Phase, c.Contribution
                          };
        // Keep the mapped enum columns first so the UNION uses their string converters.
        var query = settlements.Concat(actions);
        var total = await query.LongCountAsync(ct);
        var offset = (page - 1) * pageSize;
        var rows = await (from item in query
                          join run in db.RaidRuns on item.RaidRunId equals run.Id
                          orderby item.Occurred descending, item.ActionKind == null descending, item.Id descending
                          select new { Item = item, run.Rules.SquadName })
            .Skip(offset).Take(pageSize).ToArrayAsync(ct);
        await transaction.CommitAsync(ct);
        var items = rows.Select(row =>
        {
            var item = row.Item;
            return new RaidRecord(item.Id, item.RaidRunId, row.SquadName, item.Occurred.UtcDateTime,
                item.ActionKind is null ? "settlement" : "action", item.ActionKind, item.PointCost,
                item.EffectAmount, item.Outcome?.ToString(), item.Phase?.ToString(), item.Contribution);
        }).ToArray();
        return new(items, page, pageSize, total, (long)offset + items.Length < total);
    }

    internal async Task<RaidHistoryPage> ReadAsync(Guid viewerId, int pageSize, RaidHistoryCursor? cursor,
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
}
