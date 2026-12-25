using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Raids.Application;

internal sealed class RaidNightService(HabitRaidDbContext db, TimeProvider clock, IRaidEvents? events = null)
{
    // One scoped context per job. The caller supplies the last Beijing business date to include.
    internal async Task<int> ResolveThroughAsync(Guid runId, DateOnly through, CancellationToken ct)
    {
        await using var tx = await db.Database.BeginTransactionAsync(ct);
        var run = await new RaidActionStore(db, clock).LockAsync(runId, ct);
        if (run == null) return 0;
        try
        {
            var previous = run.StateVersion;
            var count = await ResolveLockedAsync(run, through, clock.GetUtcNow(), ct);
            await tx.CommitAsync(ct);
            if (run.StateVersion != previous && events != null)
                await events.PublishAsync(run.Id, run.StateVersion);
            return count;
        }
        finally
        {
            db.ChangeTracker.Clear();
        }
    }

    internal static IEnumerable<DateOnly> DueDates(DateTimeOffset start, DateTimeOffset end,
        DateTimeOffset now, DateOnly through)
    {
        for (var date = CheckInCalendar.DateAt(start.UtcDateTime); date <= through; date = date.AddDays(1))
        {
            var midnight = CheckInCalendar.StartUtc(date.AddDays(1));
            if (midnight > now || midnight >= end) yield break;
            yield return date;
        }
    }

    // Caller holds the same run lock as action writes. Save the whole catch-up batch atomically.
    internal async Task<int> ResolveLockedAsync(RaidRun run, DateOnly through, DateTimeOffset now, CancellationToken ct)
    {
        if (db.Database.CurrentTransaction == null) throw new InvalidOperationException("Missing run transaction");
        if (run.Status != "Active" || run.BossDefeated) return 0;
        var dates = DueDates(run.StartedAt, run.EndsAt, now, through).ToArray();
        var expire = now >= run.EndsAt && through >= CheckInCalendar.DateAt(run.EndsAt.UtcDateTime).AddDays(-1);
        if (dates.Length == 0 && !expire) return 0;
        var completed = await db.RaidNights.Where(n => n.RaidRunId == run.Id)
            .Select(n => n.BusinessDate).ToListAsync(ct);
        var pending = dates.Except(completed).Order().ToArray();
        if (pending.Length == 0 && !expire) return 0;

        db.Attach(run);
        await db.Entry(run).Collection(r => r.Participants).LoadAsync(ct);
        var characters = await db.RaidCharacters.Where(c => c.RaidRunId == run.Id).ToArrayAsync(ct);
        var attendance = new RaidAttendance(db, clock);
        var nights = new RaidNightStore(db);
        var applied = 0;
        foreach (var date in pending)
        {
            var shields = await RaidShields.ForDay(db, run.Id, date).ToListAsync(ct);
            var amounts = shields.ToLookup(a => a.TargetAccountId ?? a.AccountId, a => a.EffectAmount);
            List<RaidNightResult> results = [];
            foreach (var player in characters)
            {
                var id = player.AccountId;
                var habits = player.Alive && run.Rules.ChallengeVersion == null
                    ? await attendance.DetailsAsync(id, id, run.StartedAt, date, ct) : [];
                var damage = player.Alive ? run.Rules.DamageAtMidnight(habits.Count(h => h.Missed), amounts[id].Sum())
                    : new RaidNightDamage(0, 0, 0, 0);
                var before = player.CurrentHp;
                player.CurrentHp = Math.Max(0, before - damage.ExpectedDamage);
                player.Alive = player.CurrentHp > 0;
                results.Add(new RaidNightResult
                {
                    RaidRunId = run.Id, BusinessDate = date, AccountId = id, RuleVersion = run.Rules.RuleVersion,
                    ChallengeVersion = run.Rules.ChallengeVersion,
                    Missed = damage.MissedHabits, WeeklyExempt = habits.Count(h => h.Exempt),
                    RawDamage = damage.BaseDamage, Mitigated = damage.BaseDamage - damage.ExpectedDamage,
                    HpBefore = before, HpAfter = player.CurrentHp
                });
            }
            run.StateVersion = checked(run.StateVersion + 1);
            await nights.StageAsync(run, date, now, results, ct);
            applied++;
            if (characters.Any(c => c.Alive)) continue;
            RaidEnd.Finish(db, run, new DateTimeOffset(CheckInCalendar.StartUtc(date.AddDays(1))), characters);
            break;
        }
        if (expire && run.Status == "Active") RaidEnd.Finish(db, run, now, characters);
        await db.SaveChangesAsync(ct);
        return applied;
    }
}
