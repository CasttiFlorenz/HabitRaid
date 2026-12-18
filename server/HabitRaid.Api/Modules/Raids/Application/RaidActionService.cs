using System.Text.Json.Serialization;
using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Raids.Application;

[JsonUnmappedMemberHandling(JsonUnmappedMemberHandling.Disallow)]
internal sealed record SubmitRaidAction(Guid RequestId, string? Kind, int? ExpectedVersion);
internal sealed record RaidActionReceipt(Guid ActionId, Guid RunId, Guid RequestId, string Kind,
    int Charged, long Balance, int Damage, int BossHp, int Contribution, int Version);

internal sealed class RaidActionService(HabitRaidDbContext db, TimeProvider clock, CheckInService checkIns)
{
    internal static string? Validate(SubmitRaidAction input) =>
        input.RequestId == Guid.Empty || input.ExpectedVersion is null or < 0 || input.Kind != "attack"
            ? "invalid_raid_action" : null;

    internal async Task<RaidPreparationResult<RaidActionReceipt>> SubmitAsync(
        Guid squadId, Guid runId, Guid actorId, SubmitRaidAction input, CancellationToken ct)
    {
        if (Validate(input) is { } error) return new(null, error);
        await using var tx = await db.Database.BeginTransactionAsync(ct);
        var participantExists = await (from participant in db.Set<RaidRunParticipant>().AsNoTracking()
            join raid in db.RaidRuns on participant.RaidRunId equals raid.Id
            join prep in db.RaidPreparations on raid.RaidPreparationId equals prep.Id
            where raid.Id == runId && prep.SquadId == squadId && participant.AccountId == actorId
            select participant).AnyAsync(ct);
        if (!participantExists) return new(null, "raid_run_not_found");

        var store = new RaidActionStore(db, clock);
        var run = await store.LockAsync(runId, ct);
        if (run is null) return new(null, "raid_run_not_found");
        // Check the original request before the deadline or version: even a lethal hit can be retried.
        var prior = await store.FindByRequestAsync(runId, actorId, input.RequestId, ct);
        if (prior != null)
        {
            if (prior.Kind != input.Kind || prior.VersionBefore != input.ExpectedVersion)
                return new(null, "raid_request_conflict");
            var original = await db.ActionPointLedgerEntries.Where(e => e.Id == prior.LedgerEntryId &&
                e.AccountId == actorId && e.RaidActionId == prior.Id).Select(e => e.RaidBalanceAfter)
                .SingleOrDefaultAsync(ct);
            return original is long amount ? Receipt(prior, amount) : new(null, "raid_request_conflict");
        }

        var now = clock.GetUtcNow();
        if (run.Status != "Active" || run.BossHp <= 0 || now >= run.EndsAt) return new(null, "raid_ended");
        if (now < run.StartedAt) return new(null, "raid_not_started");
        if (input.ExpectedVersion != run.StateVersion) return new(null, "raid_version_stale");
        var character = await db.RaidCharacters.AsNoTracking().SingleAsync(
            c => c.RaidRunId == runId && c.AccountId == actorId, ct);
        if (!character.Alive) return new(null, "raid_character_down");

        var contribution = await db.Set<RaidRunParticipant>().Where(p => p.RaidRunId == runId && p.AccountId == actorId)
            .Select(p => p.Contribution).SingleAsync(ct);
        var damage = RaidBalance.CalculateAttackDamage(character.Attack, run.Rules.BossDefense, run.BossHp);
        var write = new RaidActionWrite(runId, actorId, input.RequestId, run.StateVersion, "attack",
            run.BossHp - damage, checked(contribution + damage), run.Rules.AttackCost, EffectAmount: damage);
        RaidDebit? debit = null;
        var action = await store.AppendLockedAsync(run, write, async (_, id, posting, token) =>
        {
            debit = await checkIns.DebitRaidAsync(actorId, runId, id, posting.PointCost, token);
            return debit.LedgerEntryId;
        }, ct, updated =>
        {
            if (updated.BossHp != 0) return;
            updated.Status = "Ended";
            new RaidSettlementStore(db).Stage(updated, RaidEndReason.Victory, now);
        });
        if (debit?.Status == RaidDebitStatus.InsufficientBalance) return new(null, "insufficient_action_points");
        if (clock.GetUtcNow() >= run.EndsAt) return new(null, "raid_ended");
        if (action is null || debit is not { Status: RaidDebitStatus.Posted }) return new(null, "raid_request_conflict");
        await tx.CommitAsync(ct);
        return Receipt(action, debit.Balance);
    }

    private static RaidPreparationResult<RaidActionReceipt> Receipt(RaidAction action, long balance) =>
        new(new(action.Id, action.RaidRunId, action.RequestId, action.Kind, action.PointCost, balance,
            action.EffectAmount, action.BossHpAfter, action.ContributionAfter, action.VersionAfter));
}
