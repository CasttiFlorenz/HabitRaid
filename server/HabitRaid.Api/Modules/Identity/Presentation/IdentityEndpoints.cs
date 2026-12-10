using HabitRaid.Api.Modules.Identity.Application;
using System.Security.Claims;
using Microsoft.AspNetCore.Authentication.BearerToken;

namespace HabitRaid.Api.Modules.Identity.Presentation;

internal static class IdentityEndpoints
{
    internal static void MapIdentityEndpoints(this WebApplication app)
    {
        var auth = app.MapGroup("/api/v1/auth");
        auth.MapPost("/registration-codes", SendRegistrationCode).RequireRateLimiting("identity");
        auth.MapPost("/register", Register).RequireRateLimiting("identity");
        auth.MapPost("/login", Login).RequireRateLimiting("identity");
        auth.MapPost("/logout", LogoutAsync).RequireAuthorization();
        auth.MapGet("/me", (ClaimsPrincipal user) => Results.Ok(new AccountResponse(user.FindFirstValue(ClaimTypes.NameIdentifier), user.FindFirstValue(ClaimTypes.Email)))).RequireAuthorization();
    }

    private static async Task<IResult> SendRegistrationCode(
        RegistrationCodeRequest input, RegistrationCodeService service, CancellationToken ct)
    {
        return await service.SendAsync(input.Email, ct) switch
        {
            CodeResult.Success => Results.NoContent(),
            CodeResult.Invalid => Results.BadRequest(new { errorCode = "invalid_email", message = "Enter a valid email." }),
            CodeResult.Limited => Results.StatusCode(429),
            _ => Results.StatusCode(503)
        };
    }

    private static async Task<IResult> Register(RegistrationRequest input, IdentityService service, CancellationToken ct)
    {
        var result = await service.RegisterAsync(input.Email, input.Password, input.Code, ct);
        if (result.Account is { } account)
            return Results.Created((string?)null, new AccountResponse(account.Id.ToString(), account.Email));
        if (result.Duplicate)
            return Results.Conflict(new { message = "This email address is already registered." });
        if (result.InvalidCode)
            return Results.BadRequest(new { errorCode = "invalid_registration_code", message = "The verification code is invalid or expired." });
        return Results.BadRequest(new { errorCode = "invalid_registration", message = "Enter a valid email and an 8–128 character password containing letters and digits." });
    }

    private static async Task<IResult> Login(Credentials input, LoginService service, CancellationToken ct)
    {
        var login = await service.SignInAsync(input.Email, input.Password, ct);
        if (login is null)
            return Results.Unauthorized();

        var identity = new ClaimsIdentity(
            [
                new(ClaimTypes.NameIdentifier, login.Account.Id.ToString()),
                new(ClaimTypes.Email, login.Account.Email),
                new(ActiveLoginSessionRequirement.SessionIdClaim, login.SessionId.ToString())
            ],
            BearerTokenDefaults.AuthenticationScheme);
        return Results.SignIn(new ClaimsPrincipal(identity));
    }

    private static async Task<IResult> LogoutAsync(ClaimsPrincipal user, LoginService service, CancellationToken ct)
    {
        if (ActiveLoginSessionRequirement.ReadSession(user) is not { } session)
            return Results.Unauthorized();

        await service.SignOutAsync(session.SessionId, session.AccountId, ct);
        return Results.NoContent();
    }

    internal sealed record AccountResponse(string? Id, string? Email);

    internal sealed record RegistrationCodeRequest(string? Email);
    internal sealed record RegistrationRequest(string? Email, string? Password, string? Code);

    internal sealed record Credentials(string? Email, string? Password);
}
