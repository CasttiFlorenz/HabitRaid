using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.Habits.Application;
using HabitRaid.Api.Modules.Habits.Domain;
using HabitRaid.Api.Modules.Habits.Infrastructure;
using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

internal static class RaidAttendanceTests
{
    private sealed class Clock(DateTimeOffset now) : TimeProvider
    {
        internal DateTimeOffset Now { get; set; } = now;
        public override DateTimeOffset GetUtcNow() => Now;
    }

    internal static async Task RunAsync(DbContextOptions<HabitRaidDbContext> options)
    {
        var sunday = new DateOnly(2026, 12, 13);
        var start = new DateTimeOffset(CheckInCalendar.StartUtc(sunday)).AddHours(9);
        var midnight = new DateTimeOffset(CheckInCalendar.StartUtc(sunday.AddDays(1)));
        var clock = new Clock(start.AddDays(-2));
        var owner = Guid.NewGuid();
        var other = Guid.NewGuid();
        await using var db = new HabitRaidDbContext(options);
        db.AddRange(new Account { Id = owner, Email = "night@example.test" },
            new Account { Id = other, Email = "other-night@example.test" });
        var habits = Enumerable.Range(0, 8).Select(_ => Guid.NewGuid()).ToArray();
        for (var i = 0; i < habits.Length; i++)
        {
            db.Add(new Habit { Id = habits[i], AccountId = owner, Name = $"Habit {i}", CreatedAtUtc = clock.Now.UtcDateTime });
            db.Add(new CheckInPlan
            {
                Id = Guid.NewGuid(), HabitId = habits[i], Version = 1, CreatedAtUtc = clock.Now.UtcDateTime,
                Method = i == 7 ? "Timer" : "Count", WeeklyTargetDays = i <= 2 ? 1 : 3,
                TargetCount = i == 7 ? null : 1, TargetDurationSeconds = i == 7 ? 60 : null,
                TargetUnit = i == 7 ? null : "page"
            });
        }
        await db.SaveChangesAsync();
        db.ChangeTracker.Clear();
        var check = new CheckInService(db, clock);
        var attendance = new RaidAttendance(db, clock);
        var management = new HabitManagementService(db, clock);
        async Task<Guid> Submit(int i)
        {
            var input = new SubmitCheckInRequest(Guid.NewGuid(), 1, 1, "page", null);
            var first = await check.SubmitAsync(owner, habits[i], input, default);
            var replay = await check.SubmitAsync(owner, habits[i], input, default);
            if (first.Status != 201 || first.Value == null || replay.Value?.Id != first.Value.Id)
                throw new Exception($"Failed submission or replay for {i}: {first.Error}");
            return first.Value.Id;
        }

        clock.Now = start.AddDays(-1);
        await Submit(0);
        var previousDay = await Submit(1);
        clock.Now = start;
        await attendance.FreezeFirstDayAsync(owner, start, default);
        var launch = await attendance.DetailsAsync(owner, owner, start, sunday, default);
        if (launch.Length != 8) throw new Exception("Expected eight frozen habits");

        clock.Now = start.AddMinutes(1);
        await management.UpdateReminderAsync(owner, habits[5], new(true, "10:00"), default);
        if (await management.ReminderAsync(owner, habits[5], default) is not { Enabled: true })
            throw new Exception("Failed to persist reminder");
        var changed = await new PlanRepository(db, clock).SaveAsync(owner, habits[0],
            new(Guid.NewGuid(), 1, "count", 7, 1, null, "page"), default);
        if (changed.Plan?.Version != 2 ||
            (await management.SetArchivedAsync(owner, habits[5], true, default)).Status != 200 ||
            (await management.DeleteAsync(owner, habits[6], true, default)).Status != 204 ||
            (await check.StartTimerAsync(owner, habits[7], new(Guid.NewGuid(), 1), default)).Status != 201)
            throw new Exception("Failed plan edit, archive, deletion or timer setup");

        var later = await Submit(2);
        var earlier = await Submit(3);
        clock.Now = midnight.AddSeconds(-1);
        if ((await check.WithdrawAsync(owner, earlier, default)).Status != 200)
            throw new Exception("Pre-cutoff withdrawal failed");
        var before = await attendance.DetailsAsync(owner, owner, start, sunday, default);
        var byHabit = before.ToDictionary(x => x.Target.HabitId);
        if (before.Length != 8 || before.Count(i => i.Exempt) != 2 || before.Count(i => i.Missed) != 5 ||
            !byHabit[habits[0]].Exempt || !byHabit[habits[1]].Exempt ||
            byHabit[habits[2]] is not { CheckedToday: true, Exempt: false, AchievedDays: 1 } ||
            !habits.Skip(3).All(id => byHabit[id].Missed) || byHabit[habits[0]].Target.PlanVersion != 1)
            throw new Exception("Expected seven unchecked, two exempt, five missed");

        clock.Now = midnight;
        if ((await check.WithdrawAsync(owner, later, default)).Status != 200)
            throw new Exception("Midnight withdrawal failed");
        clock.Now = midnight.AddHours(1);
        if ((await check.WithdrawAsync(owner, previousDay, default)).Status != 200)
            throw new Exception("Post-cutoff withdrawal failed");
        await Submit(3);
        if ((await management.SetArchivedAsync(owner, habits[5], false, default)).Status != 200)
            throw new Exception("Failed to restore archived habit");

        if (await management.ReminderAsync(owner, habits[5], default) is not { Enabled: false })
            throw new Exception("Restoring an archived habit re-enabled reminders");
        await using var reader = new HabitRaidDbContext(options);
        var replayService = new RaidAttendance(reader, clock);
        var after = await replayService.DetailsAsync(owner, owner, start, sunday, default);
        // A distinct launch time forces a first reconstruction after the edits, without a cached list.
        var late = await replayService.DetailsAsync(owner, owner, start.AddSeconds(1), sunday, default);
        if (!before.SequenceEqual(after) || !before.SequenceEqual(late) ||
            await replayService.CountMissedAsync(owner, start, sunday, default) != 5 ||
            await replayService.CountMissedAsync(other, start, sunday, default) != 0)
            throw new Exception("Sunday history or account isolation changed on Monday");
        var monday = await replayService.DetailsAsync(owner, owner, start, sunday.AddDays(1), default);
        if (monday.Length != 6 || monday.Any(i => i.Exempt) || monday.Count(i => i.Missed) != 5 ||
            monday.Any(i => i.Target.HabitId == habits[5] || i.Target.HabitId == habits[6]) ||
            monday.Single(i => i.Target.HabitId == habits[0]).Target is not { WeeklyTargetDays: 7, PlanVersion: 2 })
            throw new Exception("Monday did not use its own frozen plan and week");
        clock.Now = midnight.AddDays(1);
        if ((await replayService.DetailsAsync(owner, owner, start, sunday.AddDays(2), default)).Length != 7)
            throw new Exception("Restored habit absent on Tuesday");
        try
        {
            await replayService.DetailsAsync(other, owner, start, sunday, default);
            throw new Exception("Other viewer obtained private habit details");
        }
        catch (UnauthorizedAccessException) { }
        Console.WriteLine("Attendance: Sunday 8 due, 1 checked, 2 exempt, 5 missed, identical Monday replay; privacy passed");
    }
}
