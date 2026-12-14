using System.Security.Claims;
using HabitRaid.Api.Modules.CheckIns.Application;

namespace HabitRaid.Api.Modules.CheckIns.Presentation;

internal static class WeeklyProgressEndpoints
{
    internal static void MapWeeklyProgressEndpoints(this WebApplication app) =>
        app.MapGet("/api/v1/habits/{habitId:guid}/weekly-progress", ReadAsync).RequireAuthorization();

    private static async Task<IResult> ReadAsync(Guid habitId, DateOnly? date, ClaimsPrincipal user,
        CheckInService service, CancellationToken ct)
    {
        if (!Guid.TryParse(user.FindFirstValue(ClaimTypes.NameIdentifier), out var accountId))
            return Results.Unauthorized();
        var result = await service.WeeklyProgressAsync(accountId, habitId, date, ct);
        return result.Error is { } error
            ? Results.Json(error, statusCode: result.Status)
            : Results.Ok(result.Value);
    }
}
