using System.Text.Json.Serialization;
using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Raids.Application;

[JsonUnmappedMemberHandling(JsonUnmappedMemberHandling.Disallow)]
internal sealed record SubmitRaidAction(Guid RequestId, string? Kind, int? ExpectedVersion, Guid? TargetMembershipId = null);
internal sealed record RaidActionReceipt(Guid ActionId, Guid RunId, Guid RequestId, string Kind,
    int Charged, long Balance, int Damage, int BossHp, int Contribution, int Version,
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] Guid? TargetMembershipId,
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] int? Shield,
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] int? Healed,
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] Guid? ActorMembershipId);

internal sealed class RaidActionService(HabitRaidDbContext db, TimeProvider clock, CheckInService checkIns, IRaidEvents? events = null)
{
    internal static string? Validate(SubmitRaidAction input) =>
        input.RequestId == Guid.Empty || input.ExpectedVersion is null or < 0 || input.Kind switch
        {
            "attack" => input.TargetMembershipId.HasValue,
            "defense" or "support" or "rescue" => input.TargetMembershipId is not Guid target || target == Guid.Empty,
            _ => true
        }
            ? "invalid_raid_action" : null;

    internal async Task<RaidPreparationResult<RaidActionReceipt>> SubmitAsync(
        Guid squadId, Guid runId, Guid actorId, SubmitRaidAction input, CancellationToken ct)
    {
        if (Validate(input) is { } error) return new(null, error);
        await using var tx = await db.Database.BeginTransactionAsync(ct);
        var actorMembership = await (from participant in db.Set<RaidRunParticipant>().AsNoTracking()
            join raid in db.RaidRuns on participant.RaidRunId equals raid.Id
            join prep in db.RaidPreparations on raid.RaidPreparationId equals prep.Id
            where raid.Id == runId && prep.SquadId == squadId && participant.AccountId == actorId
            select (Guid?)participant.MembershipId).SingleOrDefaultAsync(ct);
        if (actorMembership is null) return new(null, "raid_run_not_found");

        var store = new RaidActionStore(db, clock);
        var run = await store.LockAsync(runId, ct);
        if (run is null) return new(null, "raid_run_not_found");
        var now = clock.GetUtcNow();
        var previous = run.StateVersion;
        var applied = await new RaidNightService(db, clock).ResolveLockedAsync(run,
            CheckInCalendar.DateAt(now.UtcDateTime), now, ct);
        // A rejected or replayed action must not undo an already due night.
        if (run.StateVersion != previous)
        {
            await tx.CommitAsync(ct);
            if (events != null) await events.PublishAsync(run.Id, run.StateVersion);
        }
        Guid? targetId = null;
        if (input.TargetMembershipId is Guid membership)
            targetId = await db.Set<RaidRunParticipant>().Where(p => p.RaidRunId == runId && p.MembershipId == membership)
                .Select(p => (Guid?)p.AccountId).SingleOrDefaultAsync(ct);
        // Check the original request before the deadline or version: even a lethal hit can be retried.
        var prior = await store.FindByRequestAsync(runId, actorId, input.RequestId, ct);
        if (prior != null)
        {
            if (prior.Kind != input.Kind || prior.VersionBefore != input.ExpectedVersion ||
                prior.TargetAccountId != targetId || (input.TargetMembershipId.HasValue && targetId == null))
                return new(null, "raid_request_conflict");
            var original = await db.ActionPointLedgerEntries.Where(e => e.Id == prior.LedgerEntryId &&
                e.AccountId == actorId && e.RaidActionId == prior.Id).Select(e => e.RaidBalanceAfter)
                .SingleOrDefaultAsync(ct);
            return original is long amount ? Receipt(prior, amount, input.TargetMembershipId, actorMembership.Value) : new(null, "raid_request_conflict");
        }

        if (run.Status != "Active" || run.BossDefeated || now >= run.EndsAt) return new(null, "raid_ended");
        if (now < run.StartedAt) return new(null, "raid_not_started");
        if (applied > 0 || input.ExpectedVersion != run.StateVersion) return new(null, "raid_version_stale");
        var character = await db.RaidCharacters.AsNoTracking().SingleAsync(
            c => c.RaidRunId == runId && c.AccountId == actorId, ct);
        if (!character.Alive) return new(null, "raid_character_down");

        var contribution = await db.Set<RaidRunParticipant>().Where(p => p.RaidRunId == runId && p.AccountId == actorId)
            .Select(p => p.Contribution).SingleAsync(ct);
        var bossHp = run.BossHp;
        var cost = run.Rules.AttackCost;
        int effect;
        int? inspirationStacks = null;
        if (input.Kind == "attack")
        {
            (effect, inspirationStacks) = await run.AttackEffectAsync(character.Attack, actorId, now, checkIns, ct);
            if (run.Rules.ChallengeVersion == null) bossHp -= effect;
        }
        else
        {
            if (targetId == null) return new(null, "raid_target_invalid");
            var target = await db.RaidCharacters.SingleAsync(c => c.RaidRunId == runId && c.AccountId == targetId, ct);
            if (!target.Alive && input.Kind != "rescue") return new(null, "raid_target_down");
            if (input.Kind == "defense")
            {
                cost = run.Rules.DefenseCost;
                effect = character.Defense;
            }
            else
            {
                if (targetId == actorId) return new(null, "raid_target_invalid");
                if (input.Kind == "rescue" && target.RescueBlocker is { } reason) return new(null, reason);
                if (input.Kind == "support" && target.CurrentHp == target.MaxHp) return new(null, "raid_target_full");
                var definition = await new RaidCatalog(db).FindAsync(run.Rules.RaidTemplateId, run.Rules.RuleVersion, ct);
                if (definition == null || RaidBalance.Find(definition) is not { } profile)
                    return new(null, "raid_template_unavailable");
                if (input.Kind == "rescue")
                {
                    cost = run.Rules.RescueCost;
                    effect = target.Rescue(profile.RescueHp);
                }
                else
                {
                    cost = run.Rules.SupportCost;
                    effect = RaidBalance.Healing(profile.HealHp, target.CurrentHp, target.MaxHp);
                    target.CurrentHp += effect;
                }
            }
        }
        var credit = input.Kind == "defense" || (input.Kind == "rescue" && run.Rules.ChallengeVersion != null)
            ? 0 : effect;
        var write = new RaidActionWrite(runId, actorId, input.RequestId, run.StateVersion, input.Kind!,
            bossHp, checked(contribution + credit), cost, targetId, effect, inspirationStacks);
        var finalPlayers = run.Rules.ChallengeVersion == null && bossHp == 0
            ? await db.RaidCharacters.AsNoTracking().Where(c => c.RaidRunId == runId).ToArrayAsync(ct) : null;
        RaidDebit? debit = null;
        var action = await store.AppendLockedAsync(run, write, async (_, id, posting, token) =>
        {
            debit = await checkIns.DebitRaidAsync(actorId, runId, id, posting.PointCost, token);
            return debit.LedgerEntryId;
        }, ct, updated =>
        {
            if (finalPlayers != null) RaidEnd.Finish(db, updated, now, finalPlayers);
        }, acceptedAt: now);
        if (debit?.Status == RaidDebitStatus.InsufficientBalance) return new(null, "insufficient_action_points");
        if (action is null || debit is not { Status: RaidDebitStatus.Posted }) return new(null, "raid_request_conflict");
        await tx.CommitAsync(ct);
        if (events != null) await events.PublishAsync(run.Id, run.StateVersion);
        return Receipt(action, debit.Balance, input.TargetMembershipId, actorMembership.Value);
    }

    private static RaidPreparationResult<RaidActionReceipt> Receipt(RaidAction action, long balance, Guid? target, Guid actor) =>
        new(new(action.Id, action.RaidRunId, action.RequestId, action.Kind, action.PointCost, balance,
            action.Kind == "attack" ? action.EffectAmount : 0, action.BossHpAfter, action.ContributionAfter,
            action.VersionAfter, target, action.Kind == "defense" ? action.EffectAmount : null,
            action.Kind is "support" or "rescue" ? action.EffectAmount : null,
            action.Kind == "rescue" ? actor : null));
}
