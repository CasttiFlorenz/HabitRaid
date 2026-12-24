using System.Security.Claims;
using HabitRaid.Api.Modules.CheckIns.Application;

namespace HabitRaid.Api.Modules.CheckIns.Presentation;

internal static partial class CheckInEndpoints
{
    internal static void MapCheckInEndpoints(this WebApplication app)
    {
        app.MapCheckInQueries();
        var habit = app.MapGroup("/api/v1/habits/{habitId:guid}").RequireAuthorization();
        habit.MapPost("/check-ins", SubmitAsync);
        habit.MapPost("/review-submissions", async (Guid habitId, SubmitReview input, ClaimsPrincipal user,
            CheckInService service, EvidenceImageStore images, CancellationToken ct) =>
            TryAccountId(user, out var actor) ? Write(await service.SubmitReviewAsync(actor, habitId, input, images, ct))
                : Results.Unauthorized());
        app.MapPost("/api/v1/review-submissions/{id:guid}/decisions", async (Guid id, DecideReview input,
            ClaimsPrincipal user, CheckInService service, CancellationToken ct) =>
            TryAccountId(user, out var actor) ? Write(await service.DecideAsync(actor, id, input, ct))
                : Results.Unauthorized()).RequireAuthorization();
        var reviews = app.MapGroup("/api/v1").RequireAuthorization();
        reviews.MapGet("/reviews/inbox", async (ClaimsPrincipal user, CheckInService service, CancellationToken ct) =>
            TryAccountId(user, out var actor) ? Results.Ok(await service.ReviewInboxAsync(actor, ct))
                : Results.Unauthorized());
        reviews.MapGet("/review-submissions/mine", async (DateOnly? weekStart, ClaimsPrincipal user,
            CheckInService service, CancellationToken ct) =>
            TryAccountId(user, out var actor) ? Write(await service.ReviewArchiveAsync(actor, weekStart, ct))
                : Results.Unauthorized());
        reviews.MapGet("/review-submissions/{id:guid}", async (Guid id, ClaimsPrincipal user,
            CheckInService service, CancellationToken ct) =>
            TryAccountId(user, out var actor) ? Write(await service.ReviewDetailsAsync(actor, id, ct))
                : Results.Unauthorized());
        habit.MapPost("/check-in-timers", StartTimerAsync);
        habit.MapGet("/check-in-timers", CurrentTimerAsync);
        habit.MapPatch("/check-in-timers/{timerId:guid}", ChangeTimerAsync);
    }

    private static bool TryAccountId(ClaimsPrincipal user, out Guid accountId) =>
        Guid.TryParse(user.FindFirstValue(ClaimTypes.NameIdentifier), out accountId);

    private static async Task<IResult> SubmitAsync(Guid habitId, SubmitCheckInRequest input,
        ClaimsPrincipal user, CheckInService service, CancellationToken ct) =>
        TryAccountId(user, out var accountId)
            ? Write(await service.SubmitAsync(accountId, habitId, input, ct))
            : Results.Unauthorized();

    private static async Task<IResult> StartTimerAsync(Guid habitId, StartTimerRequest input,
        ClaimsPrincipal user, CheckInService service, CancellationToken ct) =>
        TryAccountId(user, out var accountId)
            ? Write(await service.StartTimerAsync(accountId, habitId, input, ct))
            : Results.Unauthorized();

    private static async Task<IResult> CurrentTimerAsync(Guid habitId, ClaimsPrincipal user,
        CheckInService service, CancellationToken ct) =>
        TryAccountId(user, out var accountId)
            ? Write(await service.CurrentTimerAsync(accountId, habitId, ct))
            : Results.Unauthorized();

    private static async Task<IResult> ChangeTimerAsync(Guid habitId, Guid timerId, ChangeTimerRequest input,
        ClaimsPrincipal user, CheckInService service, CancellationToken ct) =>
        TryAccountId(user, out var accountId)
            ? Write(await service.ChangeTimerAsync(accountId, habitId, timerId, input, ct))
            : Results.Unauthorized();

    private static IResult Write<T>(CheckInResult<T> result) where T : class =>
        result.Error is { } error
            ? Results.Json(error, statusCode: result.Status)
            : Results.Json(result.Value, statusCode: result.Status);
}
