using System.Security.Claims;
using HabitRaid.Api.Modules.Identity.Presentation;
using HabitRaid.Api.Modules.Raids.Application;

namespace HabitRaid.Api.Modules.Raids.Presentation;

internal static class RaidSettlementEndpoints
{
    internal static void MapRaidSettlementEndpoints(this WebApplication app)
    {
        var raids = app.MapGroup("/api/v1/raids").RequireAuthorization();
        raids.MapGet("/history", HistoryAsync);
        raids.MapGet("/{runId:guid}/settlement", ReportAsync);
    }

    private static async Task<IResult> HistoryAsync(int? pageSize, string? cursor, ClaimsPrincipal user,
        HttpContext context, RaidSettlementQueries queries, CancellationToken ct)
    {
        if (ActiveLoginSessionRequirement.ReadSession(user) is not { } session)
            return Results.Unauthorized();
        var parsed = cursor is null ? null : RaidHistoryCursor.Parse(cursor);
        if (pageSize is < 1 or > 100 || (cursor is not null && parsed is null))
            return Results.BadRequest(new { errorCode = "invalid_pagination" });
        context.Response.Headers.CacheControl = "no-store";
        return Results.Ok(await queries.HistoryAsync(session.AccountId, pageSize ?? 20, parsed, ct));
    }

    private static async Task<IResult> ReportAsync(Guid runId, ClaimsPrincipal user, HttpContext context,
        RaidSettlementQueries queries, CancellationToken ct)
    {
        if (ActiveLoginSessionRequirement.ReadSession(user) is not { } session)
            return Results.Unauthorized();
        context.Response.Headers.CacheControl = "no-store";
        var report = await queries.ReportAsync(runId, session.AccountId, ct);
        return report is null
            ? Results.NotFound(new { errorCode = "raid_settlement_not_found" })
            : Results.Ok(report);
    }
}
