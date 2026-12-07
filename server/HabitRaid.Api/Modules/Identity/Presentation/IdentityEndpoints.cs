using HabitRaid.Api.Modules.Identity.Application;
using System.Security.Claims;
using Microsoft.AspNetCore.Authentication.BearerToken;

namespace HabitRaid.Api.Modules.Identity.Presentation;

internal static class IdentityEndpoints
{
    internal static void MapIdentityEndpoints(this WebApplication app)
    {
        var auth = app.MapGroup("/api/v1/auth");
        auth.MapPost("/register", Register).RequireRateLimiting("identity");
        auth.MapPost("/login", Login).RequireRateLimiting("identity");
        auth.MapGet("/me", (ClaimsPrincipal user) => Results.Ok(new AccountResponse(user.FindFirstValue(ClaimTypes.NameIdentifier), user.FindFirstValue(ClaimTypes.Email)))).RequireAuthorization();
    }

    private static async Task<IResult> Register(Credentials input, IdentityService service, CancellationToken ct)
    {
        var result = await service.RegisterAsync(input.Email, input.Password, ct);
        if (result.Account is { } account)
            return Results.Created((string?)null, new AccountResponse(account.Id.ToString(), account.Email));
        if (result.Duplicate)
            return Results.Conflict(new { message = "This email address is already registered." });
        return Results.BadRequest(new { message = "Enter a valid email and a password of 8–128 characters." });
    }

    private static async Task<IResult> Login(Credentials input, IdentityService service, CancellationToken ct)
    {
        var account = await service.AuthenticateAsync(input.Email, input.Password, ct);
        if (account is null)
            return Results.Unauthorized();

        var identity = new ClaimsIdentity(
            [new(ClaimTypes.NameIdentifier, account.Id.ToString()), new(ClaimTypes.Email, account.Email)],
            BearerTokenDefaults.AuthenticationScheme);
        return Results.SignIn(new ClaimsPrincipal(identity));
    }

    internal sealed record AccountResponse(string? Id, string? Email);

    internal sealed record Credentials(string? Email, string? Password);
}
