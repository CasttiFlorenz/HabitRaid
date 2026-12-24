using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Raids.Infrastructure;

internal sealed record RaidActionWrite(
    Guid RaidRunId, Guid AccountId, Guid RequestId, int ExpectedVersion, string Kind,
    int BossHpAfter, int ContributionAfter, int PointCost, Guid? TargetAccountId = null, int EffectAmount = 0,
    int? InspirationStacks = null);

// Post through the supplied context and transaction and return the matching debit ID.
internal delegate Task<Guid?> RaidActionPosting(
    HabitRaidDbContext db, Guid raidActionId, RaidActionWrite write, CancellationToken ct);

internal sealed class RaidActionStore(HabitRaidDbContext db, TimeProvider clock)
{
    public Task<RaidRun?> FindLatestAsync(Guid raidRunId, CancellationToken ct) =>
        db.RaidRuns.AsNoTracking().Include(run => run.Participants)
            .SingleOrDefaultAsync(run => run.Id == raidRunId, ct);

    public Task<RaidAction?> FindByRequestAsync(Guid raidRunId, Guid accountId, Guid requestId, CancellationToken ct) =>
        db.RaidActions.AsNoTracking().SingleOrDefaultAsync(
            action => action.RaidRunId == raidRunId && action.AccountId == accountId && action.RequestId == requestId, ct);

    public async Task<RaidAction?> AppendAsync(
        RaidActionWrite write, RaidActionPosting post, CancellationToken ct,
        Action<RaidRun>? stageSettlement = null)
    {
        await using var transaction = await db.Database.BeginTransactionAsync(ct);
        var run = await LockAsync(write.RaidRunId, ct);
        if (run is null) return null;
        var action = await AppendLockedAsync(run, write, post, ct, stageSettlement);
        if (action != null) await transaction.CommitAsync(ct);
        return action;
    }

    internal async Task<RaidRun?> LockAsync(Guid runId, CancellationToken ct)
    {
        if (db.Database.CurrentTransaction is null)
            throw new InvalidOperationException("A run lock requires a transaction.");
        return (await db.RaidRuns.FromSqlInterpolated($"""
            SELECT * FROM "RaidRuns" WHERE "Id" = {runId} FOR UPDATE
            """).AsNoTracking().ToListAsync(ct)).SingleOrDefault();
    }

    // The caller locks the run before calculating effects and owns the commit.
    internal async Task<RaidAction?> AppendLockedAsync(RaidRun run, RaidActionWrite write,
        RaidActionPosting post, CancellationToken ct, Action<RaidRun>? stageSettlement = null, DateTimeOffset? acceptedAt = null)
    {
        if (db.Database.CurrentTransaction is null || run.Id != write.RaidRunId)
            throw new InvalidOperationException("Expected the locked run in the current transaction.");
        var existing = await FindByRequestAsync(write.RaidRunId, write.AccountId, write.RequestId, ct);
        if (existing is not null)
            return Matches(existing, write) ? existing : null;

        var now = acceptedAt ?? clock.GetUtcNow();
        if (run.Status != "Active" || run.BossDefeated || now < run.StartedAt || now >= run.EndsAt ||
            run.StateVersion != write.ExpectedVersion || run.StateVersion == int.MaxValue ||
            write.RequestId == Guid.Empty || write.PointCost <= 0 ||
            string.IsNullOrWhiteSpace(write.Kind) || write.Kind.Length > 16 ||
            write.BossHpAfter < 0 || write.BossHpAfter > run.BossHp ||
            write.ContributionAfter < 0 || write.EffectAmount < 0 ||
            (write.InspirationStacks is int stacks && (write.Kind != "attack" || stacks < 0)))
            return null;

        run.Participants.AddRange(await db.Set<RaidRunParticipant>().AsNoTracking()
            .Where(participant => participant.RaidRunId == run.Id).ToListAsync(ct));
        var actor = run.Participants.SingleOrDefault(participant => participant.AccountId == write.AccountId);
        if (actor is null || write.ContributionAfter < actor.Contribution || (write.TargetAccountId is Guid target &&
            !run.Participants.Any(participant => participant.AccountId == target)))
            return null;

        // Reject inconsistent challenge postings before the debit callback runs.
        if (run.Rules.ChallengeVersion is int version &&
            (write.BossHpAfter != run.BossHp ||
             write.ContributionAfter - actor.Contribution != RaidAction.ImmediateCredit(write.Kind, write.EffectAmount, version) ||
             (write.Kind == "attack" && write.InspirationStacks is null)))
            return null;

        var actionId = Guid.NewGuid();
        try
        {
            var ledgerEntryId = await post(db, actionId, write, ct);
            if (ledgerEntryId is null || ledgerEntryId == Guid.Empty)
            {
                db.ChangeTracker.Clear();
                return null;
            }

            var action = new RaidAction
            {
                Id = actionId,
                RaidRunId = run.Id,
                AccountId = actor.AccountId,
                RequestId = write.RequestId,
                Kind = write.Kind,
                VersionBefore = run.StateVersion,
                VersionAfter = run.StateVersion + 1,
                BossHpBefore = run.BossHp,
                BossHpAfter = write.BossHpAfter,
                ContributionBefore = actor.Contribution,
                ContributionAfter = write.ContributionAfter,
                TargetAccountId = write.TargetAccountId,
                EffectAmount = write.EffectAmount,
                InspirationStacks = write.InspirationStacks,
                PointCost = write.PointCost,
                LedgerEntryId = ledgerEntryId.Value,
                CreatedAt = now
            };

            db.RaidRuns.Attach(run);
            run.BossHp = action.BossHpAfter;
            run.StateVersion = action.VersionAfter;
            actor.Contribution = action.ContributionAfter;
            db.RaidActions.Add(action);
            stageSettlement?.Invoke(run);
            await db.SaveChangesAsync(ct);

            // Account erasure can delete the debit later while keeping the action history.
            var posted = await db.ActionPointLedgerEntries.AnyAsync(entry =>
                entry.Id == action.LedgerEntryId && entry.RaidActionId == action.Id &&
                entry.RaidRunId == action.RaidRunId && entry.AccountId == action.AccountId &&
                entry.Amount == action.PointCost && entry.Direction == "Debit" && entry.Reason == "RaidAction", ct);
            if (!posted)
                throw new InvalidOperationException("The action must have a matching point debit in the transaction.");

            db.Entry(run).State = EntityState.Detached;
            foreach (var participant in run.Participants)
                db.Entry(participant).State = EntityState.Detached;
            return action;
        }
        catch
        {
            db.ChangeTracker.Clear();
            throw;
        }
    }

    private static bool Matches(RaidAction action, RaidActionWrite write) =>
        action.Kind == write.Kind && action.VersionBefore == write.ExpectedVersion &&
        action.BossHpAfter == write.BossHpAfter && action.ContributionAfter == write.ContributionAfter &&
        action.PointCost == write.PointCost && action.TargetAccountId == write.TargetAccountId &&
        action.EffectAmount == write.EffectAmount && action.InspirationStacks == write.InspirationStacks;
}
