using System.Security.Claims;
using HabitRaid.Api.Modules.Habits.Application;
using HabitRaid.Api.Modules.Habits.Domain;
using HabitRaid.Api.Modules.Habits.Infrastructure;

namespace HabitRaid.Api.Modules.Habits.Presentation;

internal static class HabitEndpoints
{
    public static void MapHabitEndpoints(this WebApplication app)
    {
        var habits = app.MapGroup("/api/v1/habits").RequireAuthorization();
        habits.MapPost("", CreateAsync);
        habits.MapGet("", ListAsync);
        habits.MapGet("/{habitId:guid}/check-in-plan", GetPlanAsync);
        habits.MapPut("/{habitId:guid}/check-in-plan", PutPlanAsync);
    }

    private static async Task<IResult> CreateAsync(CreateHabitRequest input, ClaimsPrincipal user, HabitService service, CancellationToken ct)
    {
        if (!Guid.TryParse(user.FindFirstValue(ClaimTypes.NameIdentifier), out var accountId))
            return Results.Unauthorized();

        var result = await service.CreateAsync(accountId, input.Name, input.RequestId, ct, input.WeeklyReviewTarget);
        return result.Status switch
        {
            HabitCreationStatus.Created => Results.Created((string?)null, result.Habit),
            HabitCreationStatus.LimitReached => Results.Conflict(new
                { errorCode = "active_habit_limit_reached", activeLimit = Habit.ActiveLimit }),
            HabitCreationStatus.InvalidReviewTarget => Results.BadRequest(new { errorCode = "invalid_weekly_target" }),
            HabitCreationStatus.InvalidName => Results.BadRequest(new
                { errorCode = "invalid_habit_name", message = $"Habit name must contain 2–{Habit.NameMaxLength} characters." }),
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

    internal record CreateHabitRequest(string? Name, Guid? RequestId, int? WeeklyReviewTarget = null);

    private static async Task<IResult> GetPlanAsync(Guid habitId, DateTimeOffset? atUtc,
        ClaimsPrincipal user, PlanRepository repository, TimeProvider clock, CancellationToken ct)
    {
        if (!Guid.TryParse(user.FindFirstValue(ClaimTypes.NameIdentifier), out var accountId))
            return Results.Unauthorized();
        var plan = await repository.FindEffectiveAsync(accountId, habitId, (atUtc ?? clock.GetUtcNow()).UtcDateTime, ct);
        return plan is null ? Results.NotFound(new { errorCode = "plan_not_found" }) : Results.Ok(PlanResponse(plan));
    }

    private static async Task<IResult> PutPlanAsync(Guid habitId, SavePlanRequest input,
        ClaimsPrincipal user, PlanRepository repository, CancellationToken ct)
    {
        if (!Guid.TryParse(user.FindFirstValue(ClaimTypes.NameIdentifier), out var accountId))
            return Results.Unauthorized();
        if (input.Validate() is { } errorCode)
            return Results.BadRequest(new { errorCode });
        var (plan, error) = await repository.SaveAsync(accountId, habitId, input, ct);
        if (plan is not null)
            return Results.Ok(PlanResponse(plan));
        return error == "plan_not_found" ? Results.NotFound(new { errorCode = error })
            : Results.Conflict(new { errorCode = error });
    }

    private static object PlanResponse(CheckInPlan plan) => new
    {
        plan.Id, plan.HabitId, plan.Version,
        Method = plan.Method switch { CheckInPlan.ReviewMethod => "review", "Count" => "count", "Timer" or "Timed" => "timed", _ => plan.Method },
        plan.WeeklyTargetCount, plan.WeeklyTargetDays, plan.TargetCount, plan.TargetDurationSeconds,
        Unit = plan.TargetUnit,
        EffectiveAtUtc = plan.CreatedAtUtc
    };
}
