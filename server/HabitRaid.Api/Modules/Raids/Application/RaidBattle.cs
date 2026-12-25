using HabitRaid.Api.Modules.Raids.Infrastructure;
using System.Data;
using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.Raids.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Raids.Application;

internal sealed record BattleBoss(string Name, int CurrentHp, int MaxHp, int Defense);
internal sealed record BattleMember(Guid MembershipId, string DisplayName, bool IsMe, int CurrentHp, int MaxHp,
    bool Down, bool CanRescue, int Contribution, int Shield = 0, int RescuesRemaining = 0, string? RescueBlockedReason = null);
internal sealed record BattleEvent(string Kind, DateTimeOffset At, int? Version = null,
    Guid? ActorMembershipId = null, Guid? TargetMembershipId = null, int? Amount = null,
    DateOnly? BusinessDate = null, NightMember[]? Team = null, BattleNightCause? MyNight = null);
internal sealed record NightMember(Guid MembershipId, int HpBefore, int HpAfter);
internal sealed record BattleNightCause(int Missed, int WeeklyExempt, int RawDamage, int Mitigated, int HpBefore, int HpAfter);
internal sealed record BattleRiskSummary(DateOnly BusinessDate, int TotalHabits, int CheckedToday, int WeeklyExempt, int Missed, int WeeklyTargetMet);
internal sealed record BattleActions(bool Attack, bool Defense, bool Support, bool Rescue);
internal sealed record BattleEffects(int Attack, int Defense, int Support, int Rescue);
internal sealed record RaidBattle(Guid RunId, int Version, string Phase, DateTimeOffset EndsAt, string? EndReason,
    BattleBoss Boss, BattleMember[] Members, long TeamContribution, long MyBalance, RaidCosts Costs,
    BattleActions Actions, DateTimeOffset? NextMidnight, RaidNightDamage? MyRisk, BattleEvent[] RecentEvents,
    DateTimeOffset ServerTime, BattleRiskSummary? MyRiskSummary, BattleEffects? Effects, int ShieldCap,
    [property: System.Text.Json.Serialization.JsonIgnore(Condition = System.Text.Json.Serialization.JsonIgnoreCondition.WhenWritingNull)]
    ChallengeState? Challenge = null);
internal sealed record ChallengeState(int Version, long RemainingSeconds, int MyContribution, int InspirationStacks,
    int BonusPercent, int ExpectedAttack, int NightDamage, int ExperiencePercent);

internal sealed partial class RaidPreparationService
{
    internal static BattleActions AvailableActions(bool live, long balance, RaidCosts costs, bool night,
        BattleMember[] members)
    {
        var able = live && members.Any(m => m.IsMe && !m.Down);
        return new(able && balance >= costs.Attack, able && balance >= costs.Defense,
            able && balance >= costs.Support && members.Any(m => !m.IsMe && !m.Down && m.CurrentHp < m.MaxHp),
            able && balance >= costs.Rescue && members.Any(m => !m.IsMe && m.CanRescue));
    }

    public async Task<RaidPreparationResult<RaidBattle>> BattleAsync(
        Guid squadId, Guid actorId, Guid? runId, CancellationToken ct)
    {
        await AdvanceChallengeAsync(squadId, actorId, runId, ct);
        await using var tx = await db.Database.BeginTransactionAsync(IsolationLevel.RepeatableRead, ct);
        if (runId is null)
        {
            var lobby = await LobbyInSnapshotAsync(squadId, actorId, ct);
            runId = lobby.Value?.RunId;
            if (runId is null) return new(null, "raid_run_not_found");
        }

        // Historical access follows the frozen participant list, even after the squad changes.
        var run = await db.RaidRuns.AsNoTracking().Include(r => r.Participants).SingleOrDefaultAsync(r =>
            r.Id == runId && r.Participants.Any(p => p.AccountId == actorId) &&
            db.RaidPreparations.Any(p => p.Id == r.RaidPreparationId && p.SquadId == squadId), ct);
        if (run is null) return new(null, "raid_run_not_found");
        var settlement = await db.RaidSettlements.AsNoTracking().SingleOrDefaultAsync(s => s.RaidRunId == run.Id, ct);
        var phase = run.Status == "Active" ? "active" : settlement?.CompletedAtUtc != null ? "completed" : "settling";
        var characters = await db.RaidCharacters.AsNoTracking().Where(c => c.RaidRunId == run.Id)
            .ToDictionaryAsync(c => c.AccountId, ct);
        var now = clock.GetUtcNow();
        var live = phase == "active" && now >= run.StartedAt && now < run.EndsAt && !run.BossDefeated &&
            characters.Values.Any(c => c.Alive);
        var night = live && RaidOpening.NextMidnight(now) < run.EndsAt;
        var shields = new Dictionary<Guid, int>();
        if (live)
        {
            var date = CheckInCalendar.DateAt(now.UtcDateTime);
            shields = await RaidShields.ForDay(db, run.Id, date).Where(a => a.CreatedAt <= now)
                .GroupBy(a => a.TargetAccountId ?? a.AccountId)
                .Select(g => new { Id = g.Key, Amount = g.Sum(a => a.EffectAmount) })
                .ToDictionaryAsync(x => x.Id, x => x.Amount, ct);
        }
        var balance = await db.ActionPointAccounts.Where(a => a.AccountId == actorId)
            .Select(a => a.Balance).SingleOrDefaultAsync(ct);
        var rules = run.Rules;
        var costs = new RaidCosts(rules.AttackCost, rules.DefenseCost, rules.SupportCost, rules.RescueCost, "action_points");
        var members = run.Participants.OrderBy(p => p.MembershipId).Select(p =>
        {
            var c = characters[p.AccountId];
            var reason = !live ? "raid_ended" :
                p.AccountId == actorId ? "raid_target_invalid" :
                !characters[actorId].Alive ? "raid_character_down" :
                c.RescueBlocker ?? (balance < costs.Rescue ? "insufficient_action_points" : null);
            return new BattleMember(p.MembershipId, c.DisplayName, p.AccountId == actorId, c.CurrentHp, c.MaxHp,
                !c.Alive, live && c.RescueBlocker == null, p.Contribution, shields.GetValueOrDefault(p.AccountId),
                c.RescueLimit - c.RescuesUsed, reason);
        }).ToArray();
        RaidPersonalRisk? risk = null;
        if (night)
            risk = await new RaidRiskService(db, clock).MineAsync(run.Id, actorId, shields.GetValueOrDefault(actorId), ct);
        var actions = AvailableActions(live, balance, costs, risk != null, members);
        var actor = characters[actorId];
        var definition = await new RaidCatalog(db).FindAsync(rules.RaidTemplateId, rules.RuleVersion, ct);
        var attack = rules.ChallengeVersion != null && !live ? (Damage: 0, Stacks: (int?)0)
            : await run.AttackEffectAsync(actor.Attack, actorId, now, new CheckInService(db, clock), ct);
        var challenge = rules.ChallengeVersion is int version ? new ChallengeState(version,
            live ? (long)Math.Ceiling((run.EndsAt - now).TotalSeconds) : 0,
            members.Single(m => m.IsMe).Contribution, attack.Stacks ?? 0,
            (attack.Stacks ?? 0) * rules.InspirationPercent!.Value, attack.Damage,
            rules.NightDamage!.Value, rules.ExperiencePercent!.Value) : null;
        var effects = definition != null && RaidBalance.Find(definition) is { } profile
            ? new BattleEffects(attack.Damage,
                actor.Defense, profile.HealHp, profile.RescueHp)
            : null;
        var events = await RecentEventsAsync(run, settlement, actorId, ct);
        return new(new(run.Id, run.StateVersion, phase, run.EndsAt, settlement?.Reason.ToString(),
            new(rules.TemplateName, run.BossHp, rules.BossMaxHp, rules.BossDefense),
            members, members.Sum(m => (long)m.Contribution), balance, costs, actions, live && (challenge == null || night) ? RaidOpening.NextMidnight(now) : null,
            characters[actorId].Alive ? risk?.Damage : null, events, now,
            challenge == null && characters[actorId].Alive && risk != null ? new BattleRiskSummary(risk.BusinessDate, risk.Habits.Length,
                risk.Habits.Count(h => h.CheckedToday), risk.Habits.Count(h => h.Exempt), risk.Habits.Count(h => h.Missed),
                risk.Habits.Count(h => h.AchievedDays >= h.Target.WeeklyTargetDays)) : null,
            effects, rules.NightDamage ?? rules.NightDamageCap, challenge));
    }

    private async Task<BattleEvent[]> RecentEventsAsync(RaidRun run, RaidSettlement? settlement, Guid viewerId, CancellationToken ct)
    {
        const int limit = 10;
        var ids = run.Participants.ToDictionary(p => p.AccountId, p => p.MembershipId);
        var actions = await db.RaidActions.Where(a => a.RaidRunId == run.Id)
            .OrderByDescending(a => a.VersionAfter).Take(limit)
            .Select(a => new { a.Kind, a.CreatedAt, a.VersionAfter, a.AccountId, a.TargetAccountId, a.EffectAmount })
            .ToListAsync(ct);
        var nights = await db.RaidNights.AsNoTracking().Include(n => n.Results).Where(n => n.RaidRunId == run.Id)
            .OrderByDescending(n => n.RecordedAtUtc).ThenByDescending(n => n.BusinessDate)
            .Take(limit).ToListAsync(ct);
        List<BattleEvent> events = [new("started", run.StartedAt, 0)];
        events.AddRange(actions.Select(a => new BattleEvent(a.Kind, a.CreatedAt, a.VersionAfter, ids[a.AccountId],
            a.TargetAccountId is Guid target ? ids[target] : null, a.EffectAmount)));
        events.AddRange(nights.Select(n => new BattleEvent("night",
            new DateTimeOffset(CheckInCalendar.StartUtc(n.BusinessDate.AddDays(1))), n.StateVersion,
            BusinessDate: n.BusinessDate, Team: n.Results.Select(row =>
                new NightMember(ids[row.AccountId], row.HpBefore, row.HpAfter)).OrderBy(m => m.MembershipId).ToArray(),
            MyNight: n.Results.Where(row => row.AccountId == viewerId).Select(row => new BattleNightCause(
                row.Missed, row.WeeklyExempt, row.RawDamage, row.Mitigated, row.HpBefore, row.HpAfter)).SingleOrDefault())));
        if (settlement != null) events.Add(new("ended", settlement.EndedAtUtc, run.StateVersion));
        return events.OrderByDescending(e => e.At).ThenByDescending(e => e.Version).Take(limit).ToArray();
    }
}
