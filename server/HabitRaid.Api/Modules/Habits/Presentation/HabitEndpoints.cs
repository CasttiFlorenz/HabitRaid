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
        habits.MapGet("/{habitId:guid}", GetAsync);
    }

    private static async Task<IResult> CreateAsync(CreateHabitRequest input, ClaimsPrincipal user, HabitService service, CancellationToken ct)
    {
        if (!Guid.TryParse(user.FindFirstValue(ClaimTypes.NameIdentifier), out var accountId))
            return Results.Unauthorized();

        var result = await service.CreateAsync(accountId, input, ct);
        return result.Status switch
        {
            HabitCreationStatus.Created => Results.Created($"/api/v1/habits/{result.Habit!.Id}", result.Habit),
            HabitCreationStatus.InvalidName => Results.BadRequest(new
                { errorCode = "invalid_habit_name", message = "Habit name must contain 2–30 characters." }),
            HabitCreationStatus.InvalidRequestId => Results.BadRequest(new
                { errorCode = "invalid_request_id", message = "Provide a non-empty requestId UUID." }),
            HabitCreationStatus.InvalidSettings => Results.BadRequest(new
                { errorCode = "invalid_habit_settings", message = "Provide a valid goal and visibility." }),
            HabitCreationStatus.InvalidSchedule => Results.BadRequest(new
                { errorCode = "invalid_habit_schedule", message = "Provide a valid weekly or cycle schedule." }),
            HabitCreationStatus.InvalidPlan => Results.BadRequest(new
                { errorCode = "invalid_check_in_plan", message = "Provide a check-in method and its required settings." }),
            _ => Results.Conflict(new
                { errorCode = "habit_request_conflict", message = "This requestId was used with a different habit configuration." })
        };
    }

    private static async Task<IResult> GetAsync(Guid habitId, ClaimsPrincipal user, HabitService service, CancellationToken ct)
    {
        if (!Guid.TryParse(user.FindFirstValue(ClaimTypes.NameIdentifier), out var accountId))
            return Results.Unauthorized();

        var habit = await service.GetAsync(accountId, habitId, ct);
        return habit is null ? Results.NotFound() : Results.Ok(habit);
    }

    private static async Task<IResult> ListAsync(ClaimsPrincipal user, HabitService service, CancellationToken ct)
    {
        if (!Guid.TryParse(user.FindFirstValue(ClaimTypes.NameIdentifier), out var accountId))
            return Results.Unauthorized();
        return Results.Ok(await service.ListAsync(accountId, ct));
    }
}
