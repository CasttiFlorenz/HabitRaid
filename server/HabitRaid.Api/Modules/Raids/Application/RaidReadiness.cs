using System.Data;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Raids.Application;

internal sealed record RaidAffordability(bool Attack, bool Defense, bool Support, bool Rescue);
internal sealed record OpeningCharacterView(Guid MembershipId, int Level, int MaxHp, int Attack, int Defense);
internal sealed record OpeningRiskView(int MissedHabits, int NightDamage, int Shield = 0);
internal sealed record OpeningView(int BossMaxHp, int BossDefense, OpeningCharacterView[] Characters,
    DateTimeOffset? NextMidnight, OpeningRiskView? MyRisk, DateTimeOffset EndsAt);
internal sealed record RaidReadiness(RaidPreparationView Preparation, bool CanStart, string[] Blockers,
    bool CanConfigure, bool CanChoose, Guid? RunId, OpeningView? Preview, RaidAffordability CanAfford);

internal sealed partial class RaidPreparationService
{
    internal static string[] StartBlockers(int minimumPlayers, RaidPreparationMember[] members,
        bool eligible, bool available)
    {
        List<string> reasons = [];
        if (!available) reasons.Add("raid_template_unavailable");
        if (members.Any(m => m.Participating is null)) reasons.Add("pending_confirmation");
        if (CountReady(members) < minimumPlayers) reasons.Add("insufficient_players");
        if (!eligible) reasons.Add("insufficient_level");
        return reasons.ToArray();
    }

    internal static RaidAffordability Affordable(long balance, RaidRuleVersion rule) =>
        new(balance >= rule.AttackCost, balance >= rule.DefenseCost,
            balance >= rule.SupportCost, balance >= rule.RescueCost);

    public async Task<RaidPreparationResult<RaidReadiness>> ReadinessAsync(
        Guid squadId, Guid actorId, CancellationToken ct)
    {
        // The membership, confirmations, costs and preview must describe one database snapshot.
        await using var tx = await db.Database.BeginTransactionAsync(IsolationLevel.RepeatableRead, ct);
        return await ReadinessInSnapshotAsync(squadId, actorId, ct);
    }

    private async Task<RaidPreparationResult<RaidReadiness>> ReadinessInSnapshotAsync(
        Guid squadId, Guid actorId, CancellationToken ct)
    {
        var squad = await db.Squads.AsNoTracking().SingleOrDefaultAsync(s => s.Id == squadId && s.Status == "Active", ct);
        if (squad is null) return new(null, "squad_not_found");
        var roster = await db.SquadMemberships.AsNoTracking().Where(m => m.SquadId == squadId &&
            m.AccountId != null && m.EndedAtUtc == null).ToArrayAsync(ct);
        var actor = roster.SingleOrDefault(m => m.AccountId == actorId);
        if (actor is null) return new(null, "squad_not_found");

        var active = await (from run in RaidRosterLock.Unfinished(db, squadId)
            join prep in db.RaidPreparations on run.RaidPreparationId equals prep.Id
            orderby run.StartedAt descending, run.Id
            select new { run.Id, Preparation = prep, CanEnter = run.Participants.Any(p =>
                p.AccountId == actorId && p.MembershipId == actor.Id) }).FirstOrDefaultAsync(ct);
        var preparation = active?.Preparation ?? await CurrentAsync(squadId, ct);
        if (preparation is null) return new(null, "raid_preparation_not_found");
        var version = await LoadVersionAsync(preparation, ct);
        var rule = await db.RaidRuleVersions.AsNoTracking().SingleAsync(r => r.Id == version.RaidRuleVersionId, ct);
        var members = LiveMembers(await LoadMembersAsync(preparation, ct), roster);
        var view = await DescribeAsync(ToView(preparation, version, rule, members), ct);
        var balance = await db.ActionPointAccounts.AsNoTracking().Where(x => x.AccountId == actorId)
            .Select(x => x.Balance).SingleOrDefaultAsync(ct);
        var afford = Affordable(balance, rule);
        if (active != null)
            return new(new(view, false, ["already_started"], false, false,
                active.CanEnter ? active.Id : null, null, afford));

        var confirmed = members.Where(m => m.Participating == true).ToDictionary(m => m.AccountId);
        var levels = await LoadLevelsAsync(roster.Where(m => confirmed.ContainsKey(m.AccountId!.Value)).ToArray(), ct);
        var available = (await catalog.ListAvailableAsync(ct)).Any(d => d.Template.Id == rule.RaidTemplateId
            && d.Rules.Version == rule.Version && RaidBalance.Find(d) is not null);
        var blockers = StartBlockers(rule.MinimumPlayers, members, levels.All(l => l >= rule.MinimumLevel), available);
        var leader = actor.Role == "Leader";
        OpeningView? preview = null;
        if (blockers.Length == 0 && (leader || confirmed.ContainsKey(actorId)))
        {
            var opening = await new RaidSnapshotStore(db, clock, policy).PreviewInSnapshotAsync(
                squad, preparation.Id, version.Version, actorId, ct);
            if (opening is null) blockers = ["raid_template_unavailable"];
            else preview = new(opening.BossMaxHp, opening.BossDefense,
                opening.Characters.Select(c => new OpeningCharacterView(confirmed[c.AccountId].MembershipId,
                    c.Level, c.MaxHp, c.Attack, c.Defense)).ToArray(), opening.NextMidnight,
                opening.NextMidnight.HasValue && confirmed.ContainsKey(actorId)
                    ? new(opening.MissedHabits, opening.NightDamage) : null, opening.EndsAt);
        }
        return new(new(view, leader && blockers.Length == 0, blockers, leader,
            members.Any(m => m.MembershipId == actor.Id && (available || m.Participating == true)), null, preview, afford));
    }
}
