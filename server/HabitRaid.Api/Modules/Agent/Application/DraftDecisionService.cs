using System.Text.Json;
using HabitRaid.Api.Modules.Agent.Domain;
using HabitRaid.Api.Modules.Habits.Application;
using HabitRaid.Api.Modules.Habits.Infrastructure;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Agent.Application;

internal sealed record DraftDecisionRequest(Guid RequestId, int ExpectedPlanVersion);
internal sealed record DraftDecision(Guid DraftId, string Status, int? PlanVersion);

internal sealed class DraftDecisionService(HabitRaidDbContext db, PlanRepository plans, TimeProvider clock)
{
    public async Task<(DraftDecision? Result, string? Error)> DecideAsync(Guid accountId, Guid draftId,
        DraftDecisionRequest input, bool confirm, CancellationToken ct)
    {
        if (input.RequestId == Guid.Empty || input.ExpectedPlanVersion is < 1 or int.MaxValue)
            return (null, "invalid_request");

        var owned = db.AgentDrafts.Where(d => d.Id == draftId && d.AccountId == accountId);
        var habitId = await owned.Select(d => (Guid?)d.HabitId).SingleOrDefaultAsync(ct);
        if (habitId is null) return (null, "draft_not_found");

        await using var tx = await db.Database.BeginTransactionAsync(ct);
        var habit = await plans.LockHabitAsync(accountId, habitId.Value, ct);
        if (habit is null) return (null, "draft_not_found");
        // Read after locking. Another decision or a manual save may have finished while we waited.
        var snapshot = await DraftSnapshot.LoadAsync(db, owned, ct);
        if (snapshot is null) return (null, "draft_not_found");
        var draft = snapshot.Draft;
        var status = snapshot.StatusAt(clock.GetUtcNow().UtcDateTime);
        if (draft.HabitVersion != input.ExpectedPlanVersion) return (null, "plan_version_conflict");

        var finalStatus = confirm ? "Confirmed" : "Rejected";
        var result = new DraftDecision(draftId, finalStatus, confirm ? draft.HabitVersion + 1 : null);
        // Confirmed is committed atomically with exactly version HabitVersion + 1.
        if (status == finalStatus) return (result, null);
        if (status == "Superseded") return (null, "plan_version_conflict");
        if (status == "Expired") return (null, "draft_expired");
        if (status != "PendingConfirmation") return (null, "draft_already_decided");
        if (habit.Status != "Active") return (null, "habit_inactive");

        draft.Status = finalStatus;
        if (confirm)
        {
            PlanCandidate? candidate;
            try { candidate = JsonSerializer.Deserialize<PlanCandidate>(draft.RecommendationJson); }
            catch (JsonException) { return (null, "draft_invalid"); }
            if (draft.RuleVersion != 1 || candidate is null || PlanCandidateValidator.Validate(candidate) != null)
                return (null, "draft_invalid");
            var request = new SavePlanRequest(input.RequestId, draft.HabitVersion, candidate.Method,
                candidate.WeeklyTargetDays, candidate.TargetCount, candidate.TargetDurationSeconds, candidate.Unit, candidate.WeeklyTargetCount);
            if (request.Validate() != null) return (null, "draft_invalid");
            var (_, error) = await plans.AppendLockedAsync(habit.Id, request, allowReplay: false, ct);
            if (error != null) return (null, error);
        }
        else
        {
            await db.SaveChangesAsync(ct);
        }
        await tx.CommitAsync(ct);
        return (result, null);
    }
}
