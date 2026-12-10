using System.Security.Claims;
using HabitRaid.Api.Modules.Habits.Application;

namespace HabitRaid.Api.Modules.Habits.Presentation;

internal static class HabitEndpoints
{
    public static void MapHabitEndpoints(this WebApplication app)
    {
        var habits = app.MapGroup("/api/v1/habits").RequireAuthorization();
        habits.MapPost("", CreateAsync);
        habits.MapGet("", ListAsync);
    }

    private static async Task<IResult> CreateAsync(CreateHabitRequest input, ClaimsPrincipal user, HabitService service, CancellationToken ct)
    {
        if (!Guid.TryParse(user.FindFirstValue(ClaimTypes.NameIdentifier), out var accountId))
            return Results.Unauthorized();

        var result = await service.CreateAsync(accountId, input.Name, input.RequestId, ct);
        return result.Status switch
        {
            HabitCreationStatus.Created => Results.Created((string?)null, result.Habit),
            HabitCreationStatus.InvalidName => Results.BadRequest(new
                { errorCode = "invalid_habit_name", message = "Habit name must contain 2–30 characters." }),
            HabitCreationStatus.InvalidRequestId => Results.BadRequest(new
                { errorCode = "invalid_request_id", message = "Provide a non-empty requestId UUID." }),
            _ => Results.Conflict(new
                { errorCode = "habit_request_conflict", message = "This requestId was used with a different name." })
        };
    }

    private static async Task<IResult> ListAsync(ClaimsPrincipal user, HabitService service, CancellationToken ct)
    {
        if (!Guid.TryParse(user.FindFirstValue(ClaimTypes.NameIdentifier), out var accountId))
            return Results.Unauthorized();
        return Results.Ok(await service.ListAsync(accountId, ct));
    }

    internal record CreateHabitRequest(string? Name, Guid? RequestId);
}
