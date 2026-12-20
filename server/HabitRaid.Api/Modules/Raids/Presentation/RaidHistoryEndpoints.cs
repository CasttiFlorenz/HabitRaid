using System.Security.Claims;
using HabitRaid.Api.Modules.Identity.Presentation;
using HabitRaid.Api.Modules.Raids.Application;

namespace HabitRaid.Api.Modules.Raids.Presentation;

internal static class RaidHistoryEndpoints
{
    internal static void MapRaidHistoryEndpoints(this WebApplication app)
    {
        app.MapGet("/api/v1/raid-runs/history", HistoryAsync).RequireAuthorization();
        app.MapGet("/api/v1/raid-runs/records", RecordsAsync).RequireAuthorization();
    }

    private static async Task<IResult> RecordsAsync(int? page, int? pageSize, ClaimsPrincipal user,
        HttpContext context, RaidHistoryQueries queries, CancellationToken ct)
    {
        if (ActiveLoginSessionRequirement.ReadSession(user) is not { } session)
            return Results.Unauthorized();
        var number = page ?? 1;
        var size = pageSize ?? 20;
        if (number < 1 || size is < 1 or > 100 || (long)(number - 1) * size > int.MaxValue)
            return Results.BadRequest(new { errorCode = "invalid_pagination" });
        context.Response.Headers.CacheControl = "no-store";
        return Results.Ok(await queries.RecordsAsync(session.AccountId, number, size, ct));
    }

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
