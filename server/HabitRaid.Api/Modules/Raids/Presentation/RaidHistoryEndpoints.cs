using System.Security.Claims;
using HabitRaid.Api.Modules.Identity.Presentation;
using HabitRaid.Api.Modules.Raids.Application;

namespace HabitRaid.Api.Modules.Raids.Presentation;

internal static class RaidHistoryEndpoints
{
    internal static void MapRaidHistoryEndpoints(this WebApplication app) =>
        app.MapGet("/api/v1/raid-runs/history", HistoryAsync).RequireAuthorization();

    private static async Task<IResult> HistoryAsync(int? pageSize, string? cursor, ClaimsPrincipal user,
        HttpContext context, RaidHistoryQueries queries, CancellationToken ct)
    {
        if (ActiveLoginSessionRequirement.ReadSession(user) is not { } session)
            return Results.Unauthorized();
        var parsed = cursor is null ? null : RaidHistoryCursor.Parse(cursor);
        if (pageSize is < 1 or > 100 || (cursor is not null && parsed is null))
            return Results.BadRequest(new { errorCode = "invalid_pagination" });
        context.Response.Headers.CacheControl = "no-store";
        return Results.Ok(await queries.ReadAsync(session.AccountId, pageSize ?? 20, parsed, ct));
    }
}
