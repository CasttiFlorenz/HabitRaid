using HabitRaid.Api.Modules.Notifications.Infrastructure;
using System.Security.Claims;
using HabitRaid.Api.Modules.Raids.Application;

namespace HabitRaid.Api.Modules.Raids.Presentation;

internal static class RaidPreparationEndpoints
{
    public static void MapRaidPreparationEndpoints(this WebApplication app)
    {
        var raids = app.MapGroup("/api/v1/raid-runs").RequireAuthorization();
        raids.AddEndpointFilter(async (context, next) =>
        {
            context.HttpContext.Response.Headers.CacheControl = "private, no-store";
            return await next(context);
        });
        raids.MapGet("/{runId:guid}/report", async (Guid runId, ClaimsPrincipal user,
            RaidReportService reports, CancellationToken ct) => Response(await reports.ReadAsync(runId, Actor(user), ct)));
        raids.MapGet("/notifications", async (ClaimsPrincipal user, SettlementDelivery delivery, CancellationToken ct) =>
            Results.Ok(await delivery.InboxAsync(Actor(user), ct)));
        raids.MapPost("/notifications/{id:guid}/ack", async (Guid id, ClaimsPrincipal user,
            SettlementDelivery delivery, CancellationToken ct) =>
            await delivery.AcknowledgeAsync(id, Actor(user), ct) ? Results.NoContent() : Results.NotFound());
        var squad = app.MapGroup("/api/v1/squads/{squadId:guid}").RequireAuthorization();
        squad.MapPost("/raid-runs/{runId:guid}/actions", async (Guid squadId, Guid runId, SubmitRaidAction input,
            ClaimsPrincipal user, RaidActionService service, CancellationToken ct) =>
            Response(await service.SubmitAsync(squadId, runId, Actor(user), input, ct)));
        squad.MapGet("/raid-lobby", async (Guid squadId, ClaimsPrincipal user, RaidPreparationService service,
            CancellationToken ct) => Response(await service.LobbyAsync(squadId, Actor(user), ct)));
        squad.MapGet("/raid-runs/current", async (Guid squadId, ClaimsPrincipal user, RaidPreparationService service,
            CancellationToken ct) => Response(await service.BattleAsync(squadId, Actor(user), null, ct)));
        squad.MapGet("/raid-runs/{runId:guid}", async (Guid squadId, Guid runId, ClaimsPrincipal user,
            RaidPreparationService service, CancellationToken ct) =>
            Response(await service.BattleAsync(squadId, Actor(user), runId, ct)));
        squad.MapPost("/raid-preparation/cancel", async (Guid squadId, CancelRaidPreparation input,
            ClaimsPrincipal user, RaidPreparationService service, CancellationToken ct) =>
            Response(await service.CancelAsync(squadId, Actor(user), input, ct)));
        squad.MapGet("/raid-options", async (Guid squadId, ClaimsPrincipal user, RaidPreparationService service,
            CancellationToken ct) => Response(await service.OptionsAsync(squadId, Actor(user), ct)));
        squad.MapGet("/raid-preparation", async (Guid squadId, ClaimsPrincipal user, RaidPreparationService service,
            CancellationToken ct) => Response(await service.GetAsync(squadId, Actor(user), ct)));
        squad.MapGet("/raid-preparation/readiness", async (Guid squadId, ClaimsPrincipal user,
            RaidPreparationService service, CancellationToken ct) =>
            Response(await service.ReadinessAsync(squadId, Actor(user), ct)));
        squad.MapPost("/raid-preparation/start", async (Guid squadId, StartRaid input, ClaimsPrincipal user,
            RaidPreparationService service, CancellationToken ct) =>
            Response(await service.StartAsync(squadId, Actor(user), input, ct)));
        squad.MapPut("/raid-preparation", async (Guid squadId, SaveRaidPreparation input, ClaimsPrincipal user,
            RaidPreparationService service, CancellationToken ct) =>
            Response(await service.SaveAsync(squadId, Actor(user), input, ct)));
        squad.MapPut("/raid-preparation/participation", async (Guid squadId, ChooseRaidParticipation input,
            ClaimsPrincipal user, RaidPreparationService service, CancellationToken ct) =>
            Response(await service.ParticipateAsync(squadId, Actor(user), input, ct)));
    }

    private static Guid Actor(ClaimsPrincipal user) => Guid.Parse(user.FindFirstValue(ClaimTypes.NameIdentifier)!);

    private static IResult Response<T>(RaidPreparationResult<T> result) where T : class
    {
        var errorCode = result.Error;
        return errorCode switch
        {
            null => Results.Ok(result.Value),
            "raid_run_not_found" or "squad_not_found" or "raid_preparation_not_found" => Results.NotFound(new { errorCode }),
            "leader_required" or "raid_participant_required" => Results.Json(new { errorCode }, statusCode: 403),
            "invalid_raid_action" or "invalid_raid_cancel" or "invalid_raid_start" or "invalid_raid_configuration" or "invalid_participant_scope" or "invalid_raid_participation" =>
                Results.BadRequest(new { errorCode }),
            _ => Results.Conflict(new { errorCode })
        };
    }
}
