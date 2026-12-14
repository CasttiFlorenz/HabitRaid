using System.Security.Claims;
using HabitRaid.Api.Modules.Squads.Application;

namespace HabitRaid.Api.Modules.Squads.Presentation;

internal static class SquadEndpoints
{
    public static void MapSquadEndpoints(this WebApplication app)
    {
        var squads = app.MapGroup("/api/v1/squads").RequireAuthorization();
        squads.MapGet("", Mine);
        squads.MapPost("", Create);
        squads.MapGet("/{squadId:guid}", Detail);
        squads.MapGet("/{squadId:guid}/members", Members);
        squads.MapPut("/{squadId:guid}", Edit);
        squads.MapPost("/{squadId:guid}/disband", Disband);
        squads.MapPost("/{squadId:guid}/leave",
            (Guid squadId, MembershipRequest input, ClaimsPrincipal user, SquadManagement service, CancellationToken ct) =>
                ManageMembership(squadId, input, user, service, MembershipAction.Leave, ct));
        squads.MapPost("/{squadId:guid}/remove",
            (Guid squadId, MembershipRequest input, ClaimsPrincipal user, SquadManagement service, CancellationToken ct) =>
                ManageMembership(squadId, input, user, service, MembershipAction.Remove, ct));
        squads.MapPost("/{squadId:guid}/transfer-leadership",
            (Guid squadId, MembershipRequest input, ClaimsPrincipal user, SquadManagement service, CancellationToken ct) =>
                ManageMembership(squadId, input, user, service, MembershipAction.TransferLeadership, ct));
    }

    private static Guid Actor(ClaimsPrincipal user) => Guid.Parse(user.FindFirstValue(ClaimTypes.NameIdentifier)!);

    private static async Task<IResult> Create(CreateSquadRequest input, ClaimsPrincipal user, SquadCreation service,
        CancellationToken ct)
    {
        if (!input.IsValid()) return Results.BadRequest(new { errorCode = "invalid_squad_creation" });
        var result = await service.CreateAsync(Actor(user), input, ct);
        return result.Error switch
        {
            null => Results.Created($"/api/v1/squads/{result.View!.Id}", result.View),
            "account_not_found" => Results.Unauthorized(),
            _ => Results.Conflict(new { errorCode = result.Error })
        };
    }

    private static bool ValidPage(int? page, int? size) => (page ?? 1) is >= 1 and <= 1000000 &&
        (size ?? 20) is >= 1 and <= 50;

    private static async Task<IResult> Mine(int? page, int? pageSize, ClaimsPrincipal user, SquadQueries queries,
        CancellationToken ct) => ValidPage(page, pageSize)
        ? Results.Ok(await queries.MineAsync(Actor(user), page ?? 1, pageSize ?? 20, ct))
        : Results.BadRequest(new { errorCode = "invalid_page" });

    private static async Task<IResult> Detail(Guid squadId, ClaimsPrincipal user, SquadQueries queries,
        CancellationToken ct) =>
        await queries.FindAsync(Actor(user), squadId, ct) is { } squad ? Results.Ok(squad) : Missing();

    private static async Task<IResult> Members(Guid squadId, int? page, int? pageSize, ClaimsPrincipal user,
        SquadQueries queries, CancellationToken ct)
    {
        if (!ValidPage(page, pageSize)) return Results.BadRequest(new { errorCode = "invalid_page" });
        var members = await queries.MembersAsync(Actor(user), squadId, page ?? 1, pageSize ?? 20, ct);
        return members is null ? Missing() : Results.Ok(members);
    }

    private static async Task<IResult> Edit(Guid squadId, SquadSettings input, ClaimsPrincipal user,
        SquadManagement service, CancellationToken ct)
    {
        if (!input.IsValid()) return Results.BadRequest(new { errorCode = "invalid_squad_settings" });
        return Response(await service.UpdateAsync(Actor(user), squadId, input.ExpectedVersion, input, ct));
    }

    private static async Task<IResult> Disband(Guid squadId, DisbandRequest input, ClaimsPrincipal user,
        SquadManagement service, CancellationToken ct)
    {
        if (!input.Confirmed || input.ExpectedVersion < 1)
            return Results.BadRequest(new { errorCode = "confirmation_required" });
        return Response(await service.UpdateAsync(Actor(user), squadId, input.ExpectedVersion, null, ct));
    }

    private static IResult Missing() => Results.NotFound(new { errorCode = "squad_not_found" });

    private static async Task<IResult> ManageMembership(Guid squadId, MembershipRequest input, ClaimsPrincipal user,
        SquadManagement service, MembershipAction action, CancellationToken ct)
    {
        var errorCode = await service.ChangeMembershipAsync(Actor(user), squadId, input.MembershipId, action, ct);
        return errorCode switch
        {
            null => Results.NoContent(),
            "invalid_membership_id" => Results.BadRequest(new { errorCode }),
            "squad_not_found" => Missing(),
            "membership_not_found" => Results.NotFound(new { errorCode }),
            "leader_required" => Results.Json(new { errorCode }, statusCode: 403),
            _ => Results.Conflict(new { errorCode })
        };
    }

    private static IResult Response(SquadChange change) => change.Error switch
    {
        null => Results.Ok(change.View),
        "squad_not_found" => Missing(),
        "leader_required" => Results.Json(new { errorCode = change.Error }, statusCode: 403),
        _ => Results.Conflict(new { errorCode = change.Error })
    };
}
