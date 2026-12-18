using HabitRaid.Api.Modules.Identity.Infrastructure;
using HabitRaid.Api.Modules.Rewards.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Rewards.Application;

internal sealed record ExperienceChange(bool Added, long Before, long After, int LevelBefore, int LevelAfter)
{
    internal static ExperienceChange Calculate(long total, int level, long amount, LevelThreshold[] curve)
    {
        ArgumentOutOfRangeException.ThrowIfNegativeOrZero(amount);
        var next = checked(total + amount);
        // Legacy accounts can already exceed the maximum of the current curve.
        var earnedLevel = LevelProgress.Calculate(next, curve).Level;
        return new(true, total, next, level, Math.Max(level, earnedLevel));
    }
}

internal sealed class ExperienceService(HabitRaidDbContext db, TimeProvider clock)
{
    internal async Task<ExperienceChange> PostAsync(Guid accountId, Guid sourceId, long amount,
        int ruleVersion, CancellationToken ct)
    {
        if (db.Database.CurrentTransaction is null)
            throw new InvalidOperationException("Experience requires a settlement transaction.");
        if (sourceId == Guid.Empty) throw new ArgumentException("Missing reward source.", nameof(sourceId));
        ArgumentOutOfRangeException.ThrowIfNegativeOrZero(amount);

        // The account row also serializes first-time grants when no progress row exists yet.
        if (await AccountLock.AcquireAsync(db, accountId, ct) is null)
            throw new InvalidOperationException("Unknown reward recipient.");
        var progress = await db.UserProgresses.AsNoTracking().SingleOrDefaultAsync(p => p.AccountId == accountId, ct)
            ?? new UserProgress { AccountId = accountId };
        var previous = await db.ExperienceEntries.AsNoTracking()
            .SingleOrDefaultAsync(e => e.AccountId == accountId && e.SourceId == sourceId, ct);
        if (previous is not null)
        {
            if (previous.Amount != amount || previous.RuleVersion != ruleVersion)
                throw new InvalidOperationException("A posted reward cannot change amount or rule version.");
            return new(false, progress.Experience, progress.Experience, progress.Level, progress.Level);
        }

        var change = ExperienceChange.Calculate(progress.Experience, progress.Level, amount,
            await db.ReadThresholdsAsync(ruleVersion, ct));
        // Leave the caller's tracked settlement changes untouched, including on rollback.
        await db.Database.ExecuteSqlInterpolatedAsync($"""
            INSERT INTO "UserProgresses" ("AccountId", "Experience", "Level")
            VALUES ({accountId}, {change.After}, {change.LevelAfter})
            ON CONFLICT ("AccountId") DO UPDATE SET
                "Experience" = EXCLUDED."Experience", "Level" = EXCLUDED."Level"
            """, ct);
        await db.Database.ExecuteSqlInterpolatedAsync($"""
            INSERT INTO "ExperienceEntries" ("AccountId", "SourceId", "Amount", "RuleVersion", "PostedAtUtc",
                "ExperienceBefore", "LevelBefore", "LevelAfter")
            VALUES ({accountId}, {sourceId}, {amount}, {ruleVersion}, {clock.GetUtcNow()},
                {change.Before}, {change.LevelBefore}, {change.LevelAfter})
            """, ct);
        return change;
    }
}
