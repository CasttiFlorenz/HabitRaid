namespace HabitRaid.Api.Modules.Agent.Application;

public sealed record AgentPreviewResult(int Status, PlanCandidate? Recommendation = null, string? ErrorCode = null);

// New-habit suggestions are previews: no habit, plan, task or draft is persisted.
public sealed class AgentPreviewService(IPlanCandidateProvider provider)
{
    public async Task<AgentPreviewResult> PreviewAsync(GenerateDraftRequest input, CancellationToken ct, Guid accountId = default)
    {
        if (input.RequestId == Guid.Empty || input.Goal?.Length > 500 ||
            input.Preferences?.Length > 500 || input.Unit?.Length > 40 ||
            input.PreferredMethod is not (null or "count" or "timed" or "review"))
            return new(400, ErrorCode: "invalid_request");
        if (string.IsNullOrWhiteSpace(input.Goal)) return new(400, ErrorCode: "goal_required");
        try
        {
            using var limit = CancellationTokenSource.CreateLinkedTokenSource(ct);
            limit.CancelAfter(AgentGenerationTiming.Timeout);
            var result = await provider.GenerateAsync(input.Goal.Trim(), input.Preferences?.Trim(),
                input.PreferredMethod, input.Unit?.Trim(), limit.Token, accountId);
            return PlanCandidateValidator.Validate(result.Candidate) is { } error
                ? new(503, ErrorCode: error) : new(200, result.Candidate);
        }
        catch (AgentModelException error) { return new(error.Code == "agent_settings_required" ? 400 : 503, ErrorCode: error.Code); }
        catch (OperationCanceledException) when (!ct.IsCancellationRequested)
        { return new(503, ErrorCode: "model_timeout"); }
    }
}
