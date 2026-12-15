using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.Habits.Domain;
using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

internal static class BeijingCalendarTests
{
    private sealed class Clock(DateTimeOffset at) : TimeProvider
    {
        public override DateTimeOffset GetUtcNow() => at;
    }

    internal static async Task RunAsync(DbContextOptions<HabitRaidDbContext> options)
    {
        var midnight = new DateTimeOffset(2026, 12, 13, 16, 0, 0, TimeSpan.Zero);
        var monday = new DateOnly(2026, 12, 14);
        var sunday = monday.AddDays(-1);
        var account = Guid.NewGuid();
        var count = Guid.NewGuid();
        var timed = Guid.NewGuid();
        await using var db = new HabitRaidDbContext(options);
        db.Add(new Account { Id = account, Email = "calendar@example.test", PasswordHash = "test", TimeZone = "UTC" });
        CheckInPlan Plan(Guid id, int version, DateTimeOffset created) => new()
        {
            Id = Guid.NewGuid(), HabitId = id, Method = id == timed ? "Timer" : "Count",
            Version = version, WeeklyTargetDays = version, TargetCount = id == timed ? null : 1,
            TargetUnit = id == timed ? null : "page", TargetDurationSeconds = id == timed ? 60 : null,
            CreatedAtUtc = created.UtcDateTime, RequestId = Guid.NewGuid()
        };
        foreach (var id in new[] { count, timed })
        {
            db.Add(new Habit { Id = id, AccountId = account, Name = id.ToString(), CreatedAtUtc = midnight.AddDays(-1).UtcDateTime });
            db.Add(Plan(id, 1, midnight.AddDays(-1)));
        }
        await db.SaveChangesAsync();

        var timer = await new CheckInService(db, new Clock(midnight.AddSeconds(-60)))
            .StartTimerAsync(account, timed, new(Guid.NewGuid(), 1), default);
        var gate = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        async Task<CheckInResponse> Submit(DateTimeOffset at)
        {
            await using var session = new HabitRaidDbContext(options);
            await session.Database.OpenConnectionAsync();
            await gate.Task;
            var response = await new CheckInService(session, new Clock(at))
                .SubmitAsync(account, count, new(Guid.NewGuid(), 1, 1, "page", null), default);
            return response.Status == 201 ? response.Value! : throw new Exception(response.Error?.ErrorCode);
        }

        var before = Submit(midnight.AddSeconds(-1));
        var after = Submit(midnight);
        gate.SetResult();
        var pair = await Task.WhenAll(before, after);
        if (pair[0].CheckInDate != sunday || pair[1].CheckInDate != monday ||
            pair[0].Week.EndExclusive != monday || pair[1].Week.Start != monday ||
            pair.Any(r => r.Week.AchievedDays != 1) || pair.Max(r => r.ActionPointBalance) != 2)
            throw new Exception("Midnight submissions must post once per Beijing day and week");

        var service = new CheckInService(db, new Clock(midnight));
        var duplicate = await service.SubmitAsync(account, count, new(Guid.NewGuid(), 1, 1, "page", null), default);
        var finish = await service.SubmitAsync(account, timed, new(Guid.NewGuid(), 1, null, null, timer.Value!.Id), default);
        var restart = await service.StartTimerAsync(account, timed, new(Guid.NewGuid(), 1), default);
        if (duplicate.Error?.ErrorCode != "daily_check_in_exists" || restart.Error?.ErrorCode != "daily_check_in_exists" ||
            finish.Value?.CheckInDate != monday || finish.Value.ActionPointBalance != 3)
            throw new Exception("Timer must use completion date and respect same-day uniqueness");

        db.Add(Plan(count, 2, midnight));
        await db.SaveChangesAsync();
        var old = await service.WeeklyProgressAsync(account, count, sunday, default);
        var current = await service.WeeklyProgressAsync(account, count, null, default);
        var history = await service.HistoryAsync(account, count, 1, 10, default);
        if (old.Value is not { PlanVersion: 1, AchievedDays: 1, TodayAchieved: false } ||
            current.Value is not { TimeZone: "Asia/Shanghai", PlanVersion: 2, AchievedDays: 1, TodayAchieved: true }
            || current.Value.Today != monday ||
            !history.Value!.Items.Select(i => i.CheckIn.CheckInDate).SequenceEqual([monday, sunday]))
            throw new Exception("Historical plan cutoff or history disagrees with the Beijing week");
        var withdrawal = await service.WithdrawAsync(account, pair[0].Id, default);
        if (withdrawal.Value?.ActionPointBalance != 2 ||
            (await service.WeeklyProgressAsync(account, count, sunday, default)).Value?.AchievedDays != 0 ||
            (await service.WeeklyProgressAsync(account, count, monday, default)).Value?.AchievedDays != 1 ||
            await db.ActionPointLedgerEntries.CountAsync(e => e.AccountId == account) != 4)
            throw new Exception("Withdrawal changed the wrong week or ledger");
        Console.WriteLine("Beijing: Sunday 23:59:59 + Monday 00:00:00 -> two credits, timer +1, Sunday withdrawal -1, balance 2");
    }
}
