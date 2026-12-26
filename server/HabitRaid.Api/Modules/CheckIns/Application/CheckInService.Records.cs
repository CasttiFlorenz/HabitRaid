using System.Data;
using HabitRaid.Api.Modules.Habits.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.CheckIns.Application;

internal sealed record ActivityRecord(Guid Id, Guid? HabitId, string HabitName, DateOnly Date,
    DateTime SubmittedAtUtc, string Method, int ActualValue, int TargetValue, string Unit,
    int PointsAwarded, string Status, Guid[] ImageIds, string? Note, bool ReviewedByMe,
    DateTimeOffset? ApprovedAt, string? SubmitterName);

internal sealed partial class CheckInService
{
    // Personal activity is dated by submission. A reviewer's own action is dated by the vote.
    internal async Task<CheckInResult<ActivityRecord[]>> RecordsAsync(Guid accountId,
        DateOnly? from, DateOnly? to, CancellationToken ct)
    {
        if (from > to)
            return CheckInResult<ActivityRecord[]>.Reject(400, "invalid_date_range");

        var now = UtcNow();
        var start = from is { } first && first > DateOnly.MinValue
            ? new DateTimeOffset(CheckInCalendar.StartUtc(first)) : DateTimeOffset.MinValue;
        var end = to is { } last && last < DateOnly.MaxValue
            ? new DateTimeOffset(CheckInCalendar.StartUtc(last.AddDays(1))) : DateTimeOffset.MaxValue;
        await using var transaction = await db.Database.BeginTransactionAsync(IsolationLevel.RepeatableRead, ct);
        // Approved submissions also have a DailyCheckIn. Render the submission exactly once.
        var own = RecordsFor(accountId).Where(x => x.Record.Method != CheckInPlan.ReviewMethod);
        if (from.HasValue) own = own.Where(x => x.Record.CheckInDate >= from.Value);
        if (to.HasValue) own = own.Where(x => x.Record.CheckInDate <= to.Value);
        var rows = await own.Select(x => new ActivityRecord(x.Record.Id, x.Record.HabitId, x.HabitName,
            x.Record.CheckInDate, x.Record.SubmittedAtUtc, x.Record.Method == "Timer" ? "Timed" : x.Record.Method,
            x.Record.ActualValue, x.Record.TargetValue, x.Record.Method == "Timer" ? "秒" : x.Record.Unit ?? "次",
            x.Record.PointsAwarded, x.Record.Status, Array.Empty<Guid>(), null, false, null, null)).ToListAsync(ct);

        var submissions = db.ReviewSubmissions.AsNoTracking().Where(s => s.AccountId == accountId &&
            s.SubmittedAt >= start && s.SubmittedAt < end);
        var photos = await ReviewViews(submissions, accountId, CheckInCalendar.DateAt(now)).ToArrayAsync(ct);
        var awards = await db.DailyCheckIns.AsNoTracking().Where(c => c.AccountId == accountId &&
            c.Method == CheckInPlan.ReviewMethod && submissions.Any(s => s.Id == c.Id))
            .ToDictionaryAsync(c => c.Id, c => c.PointsAwarded, ct);
        rows.AddRange(photos.Select(s => new ActivityRecord(s.Id, s.HabitId, s.HabitName,
            CheckInCalendar.DateAt(s.SubmittedAt.UtcDateTime), s.SubmittedAt.UtcDateTime,
            CheckInPlan.ReviewMethod, 0, 0, "次", awards.GetValueOrDefault(s.Id), s.Status.ToString(),
            s.ImageIds, s.Note, false, s.ApprovedAt, null)));

        // The approval itself remains in history, even after access to its content has ended.
        var votes = await db.ReviewSubmissions.AsNoTracking()
            .Where(s => s.AccountId != accountId && s.Status == ReviewStatus.Approved &&
                s.ApprovedAt >= start && s.ApprovedAt < end &&
                s.Reviewers.Any(i => i.ReviewerId == accountId && i.Vote == ReviewVote.Approve))
            .Select(s => new { s.Id, At = s.ApprovedAt!.Value }).ToArrayAsync(ct);
        var today = CheckInCalendar.DateAt(now);
        var readable = new ReviewAccess(db).ApprovedFor(accountId, today, now)
            .Where(s => s.ApprovedAt >= start && s.ApprovedAt < end);
        var details = await ReviewViews(readable, accountId, today).ToDictionaryAsync(s => s.Id, ct);
        await transaction.CommitAsync(ct);
        foreach (var vote in votes)
        {
            var detail = details.GetValueOrDefault(vote.Id);
            rows.Add(new ActivityRecord(vote.Id, null, detail?.HabitName ?? "图文审核",
                CheckInCalendar.DateAt(vote.At.UtcDateTime), detail?.SubmittedAt.UtcDateTime ?? vote.At.UtcDateTime,
                CheckInPlan.ReviewMethod,
                0, 0, "次", 0, "Approved", detail?.ImageIds ?? [], detail?.Note, true,
                vote.At, detail?.AuthorName));
        }
        return CheckInResult<ActivityRecord[]>.Ok(rows.OrderByDescending(x =>
                x.ReviewedByMe ? x.ApprovedAt!.Value.UtcDateTime : x.SubmittedAtUtc)
            .ThenByDescending(x => x.Id).ToArray());
    }
}
