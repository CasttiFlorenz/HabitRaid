using System.Security.Claims;
using HabitRaid.Api.Modules.CheckIns.Application;

namespace HabitRaid.Api.Modules.CheckIns.Presentation;

internal static partial class CheckInEndpoints
{
    private static void MapCheckInQueries(this WebApplication app)
    {
        var records = app.MapGroup("/api/v1/check-ins").RequireAuthorization();
        records.MapGet("/{checkInId:guid}", DetailAsync);
        records.MapGet("", HistoryAsync);
        records.MapGet("/records", async (DateOnly? from, DateOnly? to, HttpContext http,
            CheckInService service, CancellationToken ct) =>
        {
            http.Response.Headers.CacheControl = "private, no-store";
            return TryAccountId(http.User, out var accountId)
                ? Write(await service.RecordsAsync(accountId, from, to, ct)) : Results.Unauthorized();
        });
        records.MapGet("/today", async (ClaimsPrincipal user, CheckInService service, CancellationToken ct) =>
            TryAccountId(user, out var accountId)
                ? Results.Ok(await service.TodayAsync(accountId, ct)) : Results.Unauthorized());
        var points = app.MapGroup("/api/v1/action-points").RequireAuthorization();
        points.MapGet("/balance", BalanceAsync);
        points.MapGet("/ledger", LedgerAsync);
    }

    private static async Task<IResult> DetailAsync(Guid checkInId, ClaimsPrincipal user,
        CheckInService service, CancellationToken ct) =>
        TryAccountId(user, out var accountId)
            ? Write(await service.DetailAsync(accountId, checkInId, ct)) : Results.Unauthorized();

    private static async Task<IResult> HistoryAsync(Guid? habitId, int? page, int? pageSize,
        ClaimsPrincipal user, CheckInService service, CancellationToken ct) =>
        TryAccountId(user, out var accountId)
            ? Write(await service.HistoryAsync(accountId, habitId, page ?? 1, pageSize ?? 20, ct))
            : Results.Unauthorized();

    private static async Task<IResult> BalanceAsync(ClaimsPrincipal user, CheckInService service,
        CancellationToken ct) =>
        TryAccountId(user, out var accountId)
            ? Results.Ok(await service.BalanceAsync(accountId, ct)) : Results.Unauthorized();

    private static async Task<IResult> LedgerAsync(int? page, int? pageSize, ClaimsPrincipal user,
        CheckInService service, CancellationToken ct) =>
        TryAccountId(user, out var accountId)
            ? Write(await service.LedgerAsync(accountId, page ?? 1, pageSize ?? 20, ct))
            : Results.Unauthorized();
}
