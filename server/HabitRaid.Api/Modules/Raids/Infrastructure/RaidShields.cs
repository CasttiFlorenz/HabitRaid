using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Raids.Infrastructure;

internal static class RaidShields
{
    internal static IQueryable<RaidAction> ForDay(HabitRaidDbContext db, Guid runId, DateOnly date)
    {
        var start = CheckInCalendar.StartUtc(date);
        var end = CheckInCalendar.StartUtc(date.AddDays(1));
        return db.RaidActions.AsNoTracking().Where(a => a.RaidRunId == runId && a.Kind == "defense" &&
            a.CreatedAt >= start && a.CreatedAt < end);
    }

    // Assign only mitigation actually used, in the order in which shields were purchased.
    internal static Dictionary<Guid, int> Credits(IEnumerable<RaidAction> shields, IReadOnlyList<RaidNightResult> results)
    {
        var remaining = results.ToDictionary(x => x.AccountId, x => x.Mitigated);
        Dictionary<Guid, int> credits = [];
        foreach (var shield in shields.OrderBy(a => a.VersionAfter))
        {
            var target = shield.TargetAccountId ?? shield.AccountId;
            var used = Math.Min(remaining[target], shield.EffectAmount);
            if (used <= 0) continue;
            remaining[target] -= used;
            credits[shield.AccountId] = checked(credits.GetValueOrDefault(shield.AccountId) + used);
        }
        return credits;
    }
}
