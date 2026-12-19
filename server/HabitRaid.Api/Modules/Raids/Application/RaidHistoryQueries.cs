using System.Globalization;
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

internal sealed class RaidHistoryQueries(HabitRaidDbContext db)
{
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
