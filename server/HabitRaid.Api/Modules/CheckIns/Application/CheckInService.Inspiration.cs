using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.CheckIns.Application;

internal sealed partial class CheckInService
{
    // Preview and action writers pass the same server instant used for the rest of their operation.
    internal Task<Guid[]> AchievedHabitIdsAsync(Guid accountId, DateTimeOffset at, CancellationToken ct)
    {
        var date = CheckInCalendar.DateAt(at.UtcDateTime);
        return db.DailyCheckIns.AsNoTracking()
            .Where(c => c.AccountId == accountId && c.CheckInDate == date && c.Status == "Valid")
            .Select(c => c.HabitId).Distinct().ToArrayAsync(ct);
    }
}
