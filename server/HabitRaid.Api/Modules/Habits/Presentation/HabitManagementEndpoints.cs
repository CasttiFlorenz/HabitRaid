using System.Security.Claims;
using HabitRaid.Api.Modules.Habits.Application;

namespace HabitRaid.Api.Modules.Habits.Presentation;

internal static class HabitManagementEndpoints
{
    internal static void MapHabitManagementEndpoints(this WebApplication app)
    {
        var group = app.MapGroup("/api/v1/habits").RequireAuthorization();
        group.MapGet("/summary", async (ClaimsPrincipal user, HabitManagementService service, CancellationToken ct) =>
            ReadId(user) is { } id ? Results.Ok(await service.SummaryAsync(id, ct)) : Results.Unauthorized());
        group.MapGet("/{habitId:guid}/reminder", async (Guid habitId, ClaimsPrincipal user,
            HabitManagementService service, CancellationToken ct) =>
        {
            if (ReadId(user) is not { } id) return Results.Unauthorized();
            var reminder = await service.ReminderAsync(id, habitId, ct);
            return reminder is null ? Results.NotFound(new { errorCode = "habit_not_found" }) : Results.Ok(reminder);
        });
        group.MapPut("/{habitId:guid}/reminder", async (Guid habitId, UpdateHabitReminderRequest input,
            ClaimsPrincipal user, HabitManagementService service, CancellationToken ct) =>
        {
            if (ReadId(user) is not { } id) return Results.Unauthorized();
            var result = await service.UpdateReminderAsync(id, habitId, input, ct);
            return result.ErrorCode is { } code ? Results.Json(new { errorCode = code }, statusCode: result.Status)
                : Results.Ok(result.Value);
        });
        group.MapGet("/archived", async (ClaimsPrincipal user, HabitManagementService service, CancellationToken ct) =>
            ReadId(user) is { } id ? Results.Ok(await service.ArchivedAsync(id, ct)) : Results.Unauthorized());
        group.MapGet("/{habitId:guid}", async (Guid habitId, ClaimsPrincipal user, HabitManagementService service, CancellationToken ct) =>
        {
            if (ReadId(user) is not { } id) return Results.Unauthorized();
            var detail = await service.DetailAsync(id, habitId, ct);
            return detail is null ? Results.NotFound(new { errorCode = "habit_not_found" }) : Results.Ok(detail);
        });
        group.MapPatch("/{habitId:guid}", async (Guid habitId, PatchHabitRequest input, ClaimsPrincipal user,
            HabitManagementService service, CancellationToken ct) => ReadId(user) is { } id
                ? Write(await service.UpdateAsync(id, habitId, input, ct)) : Results.Unauthorized());
        group.MapPost("/{habitId:guid}/archive", async (Guid habitId, ClaimsPrincipal user,
            HabitManagementService service, CancellationToken ct) => ReadId(user) is { } id
                ? Write(await service.SetArchivedAsync(id, habitId, true, ct)) : Results.Unauthorized());
        group.MapPost("/{habitId:guid}/restore", async (Guid habitId, ClaimsPrincipal user,
            HabitManagementService service, CancellationToken ct) => ReadId(user) is { } id
                ? Write(await service.SetArchivedAsync(id, habitId, false, ct)) : Results.Unauthorized());
        group.MapDelete("/{habitId:guid}", async (Guid habitId, bool? confirm, ClaimsPrincipal user,
            HabitManagementService service, CancellationToken ct) => ReadId(user) is { } id
                ? Write(await service.DeleteAsync(id, habitId, confirm == true, ct)) : Results.Unauthorized());
    }

    private static Guid? ReadId(ClaimsPrincipal user) =>
        Guid.TryParse(user.FindFirstValue(ClaimTypes.NameIdentifier), out var id) ? id : null;
    private static IResult Write(HabitManagementResult result) => result.ErrorCode is { } code
        ? Results.Json(new { errorCode = code }, statusCode: result.Status)
        : result.Status == 204 ? Results.NoContent() : Results.Ok(result.Value);
}
