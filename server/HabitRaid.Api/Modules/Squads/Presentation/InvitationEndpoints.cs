using System.Security.Claims;
using HabitRaid.Api.Modules.Squads.Application;

namespace HabitRaid.Api.Modules.Squads.Presentation;

internal static class InvitationEndpoints
{
    internal sealed record PreviewRequest(string? Code);
    internal static void MapInvitationEndpoints(this WebApplication app)
    {
        var management = app.MapGroup("/api/v1/squads/{squadId:guid}/invitations")
            .RequireAuthorization().RequireRateLimiting("squad-invitation");
        management.AddEndpointFilter(NoStoreAsync);
        management.MapPost("", async (Guid squadId, CreateInvitationRequest input, ClaimsPrincipal user,
            SquadInvitations service, CancellationToken ct) => Write(await service.CreateAsync(Actor(user), squadId, input, ct)));
        management.MapGet("/current", async (Guid squadId, ClaimsPrincipal user, SquadInvitations service,
            CancellationToken ct) => Write(await service.CurrentAsync(Actor(user), squadId, ct)));
        management.MapPost("/{invitationId:guid}/revoke", async (Guid squadId, Guid invitationId,
            ClaimsPrincipal user, SquadInvitations service, CancellationToken ct) =>
            Write(await service.RevokeAsync(Actor(user), squadId, invitationId, ct)));
        var preview = app.MapGroup("/api/v1/squad-invitations").RequireAuthorization()
            .RequireRateLimiting("squad-invitation");
        preview.AddEndpointFilter(NoStoreAsync);
        preview.MapPost("/preview", async (PreviewRequest input, ClaimsPrincipal user,
            SquadInvitations service, CancellationToken ct) => Write(await service.PreviewAsync(Actor(user), input.Code, ct)));
    }
    internal static void MapSquadJoinEndpoints(this WebApplication app)
    {
        app.MapPost("/api/v1/squad-invitations/join", async (JoinInvitationRequest input,
            ClaimsPrincipal user, SquadInvitations service, CancellationToken ct) =>
            Write(await service.JoinAsync(Actor(user), input, ct)))
            .RequireAuthorization().RequireRateLimiting("squad-invitation")
            .AddEndpointFilter(NoStoreAsync);
    }

    private static Guid Actor(ClaimsPrincipal user) => Guid.Parse(user.FindFirstValue(ClaimTypes.NameIdentifier)!);
    private static IResult Write<T>(InvitationResult<T> result) where T : class => result.ErrorCode is { } error
        ? Results.Json(new { errorCode = error }, statusCode: result.Status)
        : Results.Json(result.Value, statusCode: result.Status);
    private static async ValueTask<object?> NoStoreAsync(EndpointFilterInvocationContext context, EndpointFilterDelegate next)
    {
        context.HttpContext.Response.Headers.CacheControl = "no-store";
        return await next(context);
    }
}
