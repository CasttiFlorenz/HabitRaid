using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using HabitRaid.Api.Modules.Agent.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;
using Npgsql;

namespace HabitRaid.Api.Modules.Agent.Application;

// Older manual saves advanced the plan without marking pending drafts as superseded.
internal sealed record DraftSnapshot(AgentDraft Draft, bool HasNewerPlan = false)
{
    public static Task<DraftSnapshot?> LoadAsync(HabitRaidDbContext db, IQueryable<AgentDraft> source,
        CancellationToken ct) =>
        source.Select(d => new DraftSnapshot(d, d.Status == "PendingConfirmation" &&
            db.CheckInPlans.Any(p => p.HabitId == d.HabitId && p.Version > d.HabitVersion)))
            .SingleOrDefaultAsync(ct);

    public string StatusAt(DateTime now)
    {
        if (Draft.Status != "PendingConfirmation") return Draft.Status;
        if (HasNewerPlan) return "Superseded";
        return Draft.CreatedAtUtc <= now - AgentDraft.Lifetime ? "Expired" : Draft.Status;
    }
}

public sealed class AgentDraftService(IDbContextFactory<HabitRaidDbContext> factory,
    IPlanCandidateProvider provider)
{
    public async Task<AgentServiceResult> GenerateAsync(Guid accountId, Guid habitId,
        GenerateDraftRequest input, CancellationToken ct)
    {
        if (input.RequestId == Guid.Empty || input.Goal?.Length > 500 ||
            input.Preferences?.Length > 500 || input.Unit?.Length > 40 ||
            input.PreferredMethod is not (null or "count" or "timed" or "review"))
            return AgentServiceResult.Error(400, "invalid_request");

        await using var db = await factory.CreateDbContextAsync(ct);
        var habit = await db.Habits.AsNoTracking()
            .SingleOrDefaultAsync(value => value.Id == habitId && value.AccountId == accountId && value.Status != "Deleted", ct);
        if (habit is null) return AgentServiceResult.Error(404, "habit_not_found");
        if (habit.Status != "Active") return AgentServiceResult.Error(409, "habit_inactive");
        var goal = string.IsNullOrWhiteSpace(input.Goal) ? habit.Name.Trim() : input.Goal.Trim();
        if (goal.Length == 0) return AgentServiceResult.Error(400, "goal_required");
        var preferences = input.Preferences?.Trim();
        var unit = input.Unit?.Trim();
        var normalized = JsonSerializer.Serialize(new { habitId, requestedGoal = input.Goal?.Trim(), preferences,
            input.PreferredMethod, unit });
        var hash = Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(normalized)));
        var existing = await db.AgentTasks.AsNoTracking().SingleOrDefaultAsync(
            value => value.AccountId == accountId && value.RequestId == input.RequestId, ct);
        if (existing is not null) return await ReplayedAsync(db, existing, hash, ct);
        var baselineVersion = await db.CheckInPlans.Where(value => value.HabitId == habitId)
            .MaxAsync(value => value.Version, ct);

        var task = new AgentTask
        {
            Id = Guid.NewGuid(), AccountId = accountId, HabitId = habitId,
            RequestId = input.RequestId, InputHash = hash, Status = "Running",
            CreatedAtUtc = DateTime.UtcNow
        };
        db.AgentTasks.Add(task);
        try { await db.SaveChangesAsync(ct); }
        catch (DbUpdateException exception) when (exception.InnerException is PostgresException
            { SqlState: PostgresErrorCodes.UniqueViolation })
        {
            db.ChangeTracker.Clear();
            existing = await db.AgentTasks.AsNoTracking().SingleOrDefaultAsync(
                value => value.AccountId == accountId && value.RequestId == input.RequestId, ct);
            if (existing is null) throw;
            return await ReplayedAsync(db, existing, hash, ct);
        }
        catch (DbUpdateException exception) when (exception.InnerException is PostgresException
            { SqlState: PostgresErrorCodes.ForeignKeyViolation, ConstraintName: "FK_AgentTasks_Habits_HabitId" })
        {
            // Deletion won after the initial read, before task reservation.
            return AgentServiceResult.Error(404, "habit_not_found");
        }

        PlanGenerationResult generation;
        string? failure = null;
        try
        {
            using var limit = CancellationTokenSource.CreateLinkedTokenSource(ct);
            limit.CancelAfter(AgentGenerationTiming.Timeout);
            generation = await provider.GenerateAsync(goal, preferences, input.PreferredMethod, unit, limit.Token, accountId);
            failure = PlanCandidateValidator.Validate(generation.Candidate);
        }
        catch (AgentModelException exception)
        {
            generation = null!;
            failure = exception.Code;
        }
        catch (OperationCanceledException) when (!ct.IsCancellationRequested)
        {
            generation = null!;
            failure = "model_timeout";
        }
        catch (OperationCanceledException) when (ct.IsCancellationRequested)
        {
            task.Status = "Cancelled";
            task.ErrorCode = "generation_cancelled";
            task.CompletedAtUtc = DateTime.UtcNow;
            await db.SaveChangesAsync(CancellationToken.None);
            throw;
        }
        if (failure is not null)
        {
            task.Status = "Failed";
            task.ErrorCode = failure;
            task.CompletedAtUtc = DateTime.UtcNow;
            await db.SaveChangesAsync(ct);
            return GenerationError(failure);
        }

        // Serialize draft creation with future plan updates for this habit.
        await using var transaction = await db.Database.BeginTransactionAsync(ct);
        var lockedHabit = db.Database.IsNpgsql()
            ? (await db.Habits.FromSqlInterpolated(
                $"SELECT * FROM \"Habits\" WHERE \"Id\" = {habitId} FOR UPDATE").ToListAsync(ct)).SingleOrDefault()
            : await db.Habits.SingleOrDefaultAsync(value => value.Id == habitId, ct);
        if (lockedHabit is null || lockedHabit.AccountId != accountId || lockedHabit.Status != "Active")
        {
            task.Status = "Failed";
            task.ErrorCode = "habit_inactive";
            task.CompletedAtUtc = DateTime.UtcNow;
            await db.SaveChangesAsync(ct);
            await transaction.CommitAsync(ct);
            return AgentServiceResult.Error(409, "habit_inactive");
        }
        var habitVersion = await db.CheckInPlans.Where(value => value.HabitId == habitId)
            .Select(value => (int?)value.Version).MaxAsync(ct) ?? 0;
        if (habitVersion != baselineVersion)
        {
            task.Status = "Failed";
            task.ErrorCode = "plan_version_conflict";
            task.CompletedAtUtc = DateTime.UtcNow;
            await db.SaveChangesAsync(ct);
            await transaction.CommitAsync(ct);
            return AgentServiceResult.Error(409, "plan_version_conflict");
        }
        var draftVersion = await db.AgentDrafts.Where(value => value.HabitId == habitId)
            .Select(value => (int?)value.Version).MaxAsync(ct) ?? 0;
        var draft = new AgentDraft
        {
            Id = Guid.NewGuid(), AccountId = accountId, HabitId = habitId,
            RequestId = input.RequestId, Version = draftVersion + 1,
            HabitVersion = habitVersion, RecommendationJson = JsonSerializer.Serialize(generation.Candidate),
            CreatedAtUtc = DateTime.UtcNow
        };
        db.AgentDrafts.Add(draft);
        task.Status = "Completed";
        task.DraftId = draft.Id;
        task.CompletedAtUtc = DateTime.UtcNow;
        await db.SaveChangesAsync(ct);
        await transaction.CommitAsync(ct);
        return AgentServiceResult.Success(ToResponse(new DraftSnapshot(draft)), true);
    }

    public async Task<AgentDraftResponse?> GetAsync(Guid accountId, Guid draftId, CancellationToken ct)
    {
        await using var db = await factory.CreateDbContextAsync(ct);
        return await ReadAsync(db, accountId, draftId, ct);
    }

    private static async Task<AgentDraftResponse?> ReadAsync(HabitRaidDbContext db, Guid accountId,
        Guid? draftId, CancellationToken ct)
    {
        var owned = db.AgentDrafts.AsNoTracking().Where(d => d.Id == draftId && d.AccountId == accountId);
        var snapshot = await DraftSnapshot.LoadAsync(db, owned, ct);
        return snapshot is null ? null : ToResponse(snapshot);
    }

    public async Task<AgentDraftResponse?> GetPendingAsync(Guid accountId, Guid habitId, CancellationToken ct)
    {
        await using var db = await factory.CreateDbContextAsync(ct);
        var cutoff = DateTime.UtcNow - AgentDraft.Lifetime;
        var draft = await db.AgentDrafts.AsNoTracking()
            .Where(value => value.AccountId == accountId && value.HabitId == habitId &&
                            value.Status == "PendingConfirmation" && value.CreatedAtUtc > cutoff &&
                            value.RuleVersion == 1 &&
                            !db.CheckInPlans.Any(p => p.HabitId == habitId && p.Version > value.HabitVersion))
            .OrderByDescending(value => value.Version).FirstOrDefaultAsync(ct);
        return draft is null ? null : ToResponse(new DraftSnapshot(draft));
    }

    private static AgentServiceResult GenerationError(string code) => AgentServiceResult.Error(code switch
    {
        "agent_settings_required" => 400,
        "plan_version_conflict" or "habit_inactive" => 409,
        _ => 503
    }, code);

    private static async Task<AgentServiceResult> ReplayedAsync(HabitRaidDbContext db,
        AgentTask task, string hash, CancellationToken ct)
    {
        if (task.InputHash != hash) return AgentServiceResult.Error(409, "request_id_reused");
        if (task.Status == "Running")
            return DateTime.UtcNow - task.CreatedAtUtc > AgentGenerationTiming.InterruptedAfter
                ? AgentServiceResult.Error(503, "generation_interrupted")
                : AgentServiceResult.Error(202, "generation_in_progress");
        if (task.Status == "Failed") return GenerationError(task.ErrorCode ?? "generation_failed");
        if (task.Status == "Cancelled")
            return AgentServiceResult.Error(503, task.ErrorCode ?? "generation_cancelled");
        var draft = await ReadAsync(db, task.AccountId, task.DraftId, ct);
        return draft is null ? AgentServiceResult.Error(503, "draft_unavailable")
            : AgentServiceResult.Success(draft, false);
    }

    private static AgentDraftResponse ToResponse(DraftSnapshot snapshot)
    {
        var draft = snapshot.Draft;
        return new(draft.Id, draft.HabitId, draft.Version, snapshot.StatusAt(DateTime.UtcNow),
            draft.HabitVersion, draft.RuleVersion, JsonSerializer.Deserialize<PlanCandidate>(draft.RecommendationJson)!,
            draft.CreatedAtUtc);
    }
}

public sealed record AgentServiceResult(int Status, string? ErrorCode,
    AgentDraftResponse? Draft, bool Created)
{
    public static AgentServiceResult Error(int status, string code) => new(status, code, null, false);
    public static AgentServiceResult Success(AgentDraftResponse draft, bool created) =>
        new(created ? 201 : 200, null, draft, created);
}
