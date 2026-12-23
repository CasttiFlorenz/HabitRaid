using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.CheckIns.Application;

internal sealed partial class CheckInService
{
    // Preview and action writers pass the same server instant used for the rest of their operation.
    private IQueryable<HabitRaid.Api.Modules.CheckIns.Domain.ReviewSubmission> ApprovedBetween(
        Guid accountId, DateOnly start, DateOnly end)
    {
        var from = new DateTimeOffset(CheckInCalendar.StartUtc(start));
        var until = new DateTimeOffset(CheckInCalendar.StartUtc(end));
        return db.ReviewSubmissions.AsNoTracking().Where(s => s.AccountId == accountId &&
            s.Status == ReviewStatus.Approved && s.ApprovedAt >= from && s.ApprovedAt < until);
    }

    internal Task<Guid[]> AchievedHabitIdsAsync(Guid accountId, DateTimeOffset at, CancellationToken ct)
    {
        var date = CheckInCalendar.DateAt(at.UtcDateTime);
        return db.DailyCheckIns.AsNoTracking()
            .Where(c => c.AccountId == accountId && c.CheckInDate == date && c.Status == "Valid")
            .Where(c => c.Method != "Review").Select(c => c.HabitId)
            .Union(ApprovedBetween(accountId, date, date.AddDays(1)).Select(s => s.HabitId)).ToArrayAsync(ct);
    }
}
