using HabitRaid.Api.Modules.Habits.Domain;

namespace HabitRaid.Api.Modules.Agent.Application;

internal static class AgentGenerationTiming
{
    internal static readonly TimeSpan Timeout = TimeSpan.FromSeconds(55);
    // The running record spans the model request plus local validation and persistence.
    internal static readonly TimeSpan InterruptedAfter = Timeout + TimeSpan.FromSeconds(15);
}

public sealed record GenerateDraftRequest(Guid RequestId, string? Goal, string? Preferences,
    string? PreferredMethod, string? Unit);

public sealed record PlanCandidate(string Method, int? WeeklyTargetDays, int? TargetCount,
    int? TargetDurationSeconds, string? Unit, string CompletionCriteria,
    string EvidenceRequirements, string ReminderRecommendation, string RiskNotice,
    string Rationale, int? WeeklyTargetCount = null);

public sealed class PlanGenerationResult(PlanCandidate candidate)
{
    public PlanCandidate Candidate { get; } = candidate.Method == "count"
        ? candidate with { Unit = CheckInPlan.CountUnit }
        : candidate;
}

public sealed record AgentDraftResponse(Guid Id, Guid HabitId, int Version, string Status,
    int HabitVersion, int RuleVersion, PlanCandidate Recommendation, DateTime CreatedAtUtc);

public interface IPlanCandidateProvider
{
    Task<PlanGenerationResult> GenerateAsync(string goal, string? preferences, string? preferredMethod,
        string? unit, CancellationToken cancellationToken, Guid accountId = default);
}

public static class PlanCandidateValidator
{
    public static string? Validate(PlanCandidate? value)
    {
        if (value is null) return "invalid_output";
        if (value.Method is not ("count" or "timed" or "review")) return "unsupported_method";
        if (value.Method == "review" && (value.WeeklyTargetCount is null or < 1 ||
            value.WeeklyTargetDays != null || value.TargetCount != null || value.TargetDurationSeconds != null ||
            value.Unit != null)) return "invalid_review_target";
        if (value.Method != "review" && (value.WeeklyTargetCount != null || value.WeeklyTargetDays is null or < 1 or > 7)) return "invalid_weekly_target";
        if (value.Method == "count" && (value.TargetCount is null or < 1 or > 100000
            || value.TargetDurationSeconds is not null || string.IsNullOrWhiteSpace(value.Unit)))
            return "invalid_count_target";
        if (value.Method == "timed" && (value.TargetDurationSeconds is null or < 60 or > 86400
            || value.TargetCount is not null || !string.IsNullOrWhiteSpace(value.Unit)))
            return "invalid_duration_target";
        if (string.IsNullOrWhiteSpace(value.CompletionCriteria) ||
            string.IsNullOrWhiteSpace(value.EvidenceRequirements) ||
            string.IsNullOrWhiteSpace(value.ReminderRecommendation) ||
            string.IsNullOrWhiteSpace(value.RiskNotice) ||
            string.IsNullOrWhiteSpace(value.Rationale)) return "missing_explanation";
        if (value.Unit?.Length > 40 || value.CompletionCriteria.Length > 500 ||
            value.EvidenceRequirements.Length > 500 || value.ReminderRecommendation.Length > 500 ||
            value.RiskNotice.Length > 500 || value.Rationale.Length > 1000)
            return "output_too_long";
        return null;
    }
}
