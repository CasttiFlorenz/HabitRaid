using System.Security.Claims;
using HabitRaid.Api.Modules.Agent.Application;

namespace HabitRaid.Api.Modules.Agent.Presentation;

internal static class AgentEndpoints
{
    internal static void MapAgentEndpoints(this WebApplication app)
    {
        var group = app.MapGroup("/api/v1").RequireAuthorization();
        group.MapGet("/agent-settings", (HttpContext http, AgentSettingsService service, CancellationToken ct) =>
            Settings(http, service, null, ct));
        group.MapPut("/agent-settings", (HttpContext http, AgentSettingsService service,
            AgentSettingsInput input, CancellationToken ct) => Settings(http, service, input, ct));
        group.MapDelete("/agent-settings", (HttpContext http, AgentSettingsService service, CancellationToken ct) =>
            Settings(http, service, null, ct));
        group.MapPost("/agent-drafts/preview", Preview).RequireRateLimiting("agent");
        group.MapPost("/habits/{habitId:guid}/agent-drafts", Generate).RequireRateLimiting("agent");
        group.MapGet("/habits/{habitId:guid}/agent-drafts/pending", GetPending);
        group.MapGet("/agent-drafts/{draftId:guid}", Get);
        group.MapPost("/weekly-reports/{weekStart}", (string weekStart, HttpContext http,
            WeeklyReportService service, CancellationToken ct) => WeeklyReport(weekStart, http, service, true, ct));
        group.MapGet("/weekly-reports/{weekStart}", (string weekStart, HttpContext http,
            WeeklyReportService service, CancellationToken ct) => WeeklyReport(weekStart, http, service, false, ct));
        group.MapPost("/agent-drafts/{draftId:guid}/confirm", (Guid draftId, DraftDecisionRequest input,
            ClaimsPrincipal user, DraftDecisionService service, CancellationToken ct) =>
            Decide(draftId, input, user, service, true, ct));
        group.MapPost("/agent-drafts/{draftId:guid}/reject", (Guid draftId, DraftDecisionRequest input,
            ClaimsPrincipal user, DraftDecisionService service, CancellationToken ct) =>
            Decide(draftId, input, user, service, false, ct));
    }

    private static async Task<IResult> Settings(HttpContext http, AgentSettingsService service,
        AgentSettingsInput? input, CancellationToken ct)
    {
        http.Response.Headers.CacheControl = "private, no-store";
        if (!Guid.TryParse(http.User.FindFirstValue(ClaimTypes.NameIdentifier), out var account))
            return Results.Unauthorized();
        if (!HttpMethods.IsGet(http.Request.Method) && await service.SaveAsync(account, input, ct) is { } error)
            return Results.BadRequest(new { errorCode = error });
        return Results.Ok(await service.ReadAsync(account, ct));
    }

    private static async Task<IResult> WeeklyReport(string weekStart, HttpContext http,
        WeeklyReportService service, bool generate, CancellationToken ct)
    {
        http.Response.Headers.CacheControl = "private, no-store";
        if (!Guid.TryParse(http.User.FindFirstValue(ClaimTypes.NameIdentifier), out var accountId))
            return Results.Unauthorized();
        if (!service.TryWeek(weekStart, out var start, generate))
            return Results.BadRequest(new { errorCode = "invalid_report_week" });

        if (!generate)
        {
            var report = await service.ReadAsync(accountId, start, ct);
            return report.Status == "NotGenerated"
                ? Results.NotFound(new { errorCode = "weekly_report_not_found", report.Statistics })
                : Results.Ok(report);
        }

        WeeklyReportAdvice result;
        try { result = await service.RequestAsync(accountId, start, ct); }
        catch (WeeklyReportConfigurationException ex)
        {
            return Results.BadRequest(new { errorCode = ex.Code, message = "请先配置个人模型与有效密钥。", ex.Statistics });
        }
        return result.Status == "Generating"
            ? Results.Accepted($"/api/v1/weekly-reports/{weekStart}", result)
            : Results.Ok(result);
    }

    private static async Task<IResult> Decide(Guid draftId, DraftDecisionRequest input, ClaimsPrincipal user,
        DraftDecisionService service, bool confirm, CancellationToken ct)
    {
        if (!Guid.TryParse(user.FindFirstValue(ClaimTypes.NameIdentifier), out var accountId))
            return Results.Unauthorized();
        var (result, error) = await service.DecideAsync(accountId, draftId, input, confirm, ct);
        return error switch
        {
            null => Results.Ok(result),
            "invalid_request" => Results.BadRequest(new { errorCode = error }),
            "draft_not_found" => Results.NotFound(new { errorCode = error }),
            _ => Results.Conflict(new { errorCode = error })
        };
    }

    private static async Task<IResult> Generate(Guid habitId, GenerateDraftRequest input,
        ClaimsPrincipal user, AgentDraftService service, CancellationToken ct)
    {
        if (!Guid.TryParse(user.FindFirstValue(ClaimTypes.NameIdentifier), out var accountId))
            return Results.Unauthorized();
        var result = await service.GenerateAsync(accountId, habitId, input, ct);
        if (result.Draft is { } draft)
            return result.Created ? Results.Created($"/api/v1/agent-drafts/{draft.Id}", draft)
                : Results.Ok(draft);
        return GenerationFailure(result.ErrorCode, result.Status, input.RequestId);
    }

    private static async Task<IResult> Preview(GenerateDraftRequest input, ClaimsPrincipal user,
        AgentPreviewService service, CancellationToken ct)
    {
        if (!Guid.TryParse(user.FindFirstValue(ClaimTypes.NameIdentifier), out var accountId))
            return Results.Unauthorized();
        var result = await service.PreviewAsync(input, ct, accountId);
        return result.Recommendation is { } recommendation
            ? Results.Ok(new { recommendation })
            : GenerationFailure(result.ErrorCode, result.Status, input.RequestId);
    }

    private static IResult GenerationFailure(string? code, int status, Guid requestId)
    {
        var error = new { errorCode = code, message = code switch
        {
            "generation_in_progress" => "建议正在生成，请稍后读取。",
            "agent_settings_required" => "请先配置个人模型与有效密钥。",
            "model_timeout" => "建议生成超时，请重试或手动配置方案。",
            "model_network_forbidden" => "模型平台拒绝当前网络，请检查校园网或学校 VPN。",
            "model_key_invalid" => "模型平台未接受 API Key，请检查密钥。",
            "model_forbidden" => "模型平台拒绝访问，请检查密钥、模型权限和网络。",
            "model_unavailable" => "建议暂不可用，请使用模板或手动配置。",
            "invalid_output" => "建议不符合规则，请重试或手动配置。",
            _ => "无法生成建议，请检查输入或稍后重试。"
        }, fallback = "manual_or_template", requestId };
        return Results.Json(error, statusCode: status);
    }

    private static async Task<IResult> Get(Guid draftId, ClaimsPrincipal user,
        AgentDraftService service, CancellationToken ct)
    {
        if (!Guid.TryParse(user.FindFirstValue(ClaimTypes.NameIdentifier), out var accountId))
            return Results.Unauthorized();
        var draft = await service.GetAsync(accountId, draftId, ct);
        return draft is null ? Results.NotFound() : Results.Ok(draft);
    }

    private static async Task<IResult> GetPending(Guid habitId, ClaimsPrincipal user,
        AgentDraftService service, CancellationToken ct)
    {
        if (!Guid.TryParse(user.FindFirstValue(ClaimTypes.NameIdentifier), out var accountId))
            return Results.Unauthorized();
        var draft = await service.GetPendingAsync(accountId, habitId, ct);
        return draft is null ? Results.NotFound() : Results.Ok(draft);
    }

}
