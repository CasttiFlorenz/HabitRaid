using HabitRaid.Api.Modules.Identity.Application;
using System.Security.Claims;
using Microsoft.AspNetCore.Authentication;
using Microsoft.AspNetCore.Authentication.BearerToken;
using Microsoft.Extensions.Options;

namespace HabitRaid.Api.Modules.Identity.Presentation;

internal static class IdentityEndpoints
{
    internal static void MapIdentityEndpoints(this WebApplication app)
    {
        var auth = app.MapGroup("/api/v1/auth");
        auth.MapAccountLifecycle();
        auth.MapPost("/registration-codes", SendRegistrationCode).RequireRateLimiting("identity");
        auth.MapPost("/register", Register).RequireRateLimiting("identity");
        auth.MapPost("/login", Login).RequireRateLimiting("identity");
        auth.MapPost("/refresh", Refresh).RequireRateLimiting("identity-refresh");
        auth.MapPost("/logout", LogoutAsync).RequireAuthorization();
        auth.MapGet("/me", MeAsync).RequireAuthorization();
        auth.MapGet("/me/items", ItemsAsync).RequireAuthorization();
        auth.MapPut("/me/avatar-frame", UpdateAvatarFrameAsync).RequireAuthorization();
        auth.MapPut("/me", UpdateProfileAsync).RequireAuthorization();
    }

    private static async Task<IResult> UpdateAvatarFrameAsync(UpdateAvatarFrameRequest input,
        ClaimsPrincipal user, ProfileService profiles, CancellationToken ct)
    {
        if (ActiveLoginSessionRequirement.ReadSession(user) is not { } session)
            return Results.Unauthorized();
        var error = await profiles.SetAvatarFrameAsync(session.AccountId, input, ct);
        return error switch
        {
            null => Results.NoContent(),
            "avatar_frame_not_owned" => Results.Json(new { errorCode = error }, statusCode: 403),
            _ => Results.BadRequest(new { errorCode = error })
        };
    }

    private static async Task<IResult> ItemsAsync(ClaimsPrincipal user, ProfileService profiles,
        HttpContext context, CancellationToken ct)
    {
        if (ActiveLoginSessionRequirement.ReadSession(user) is not { } session)
            return Results.Unauthorized();
        context.Response.Headers.CacheControl = "no-store";
        return Results.Ok(new { items = await profiles.ReadItemsAsync(session.AccountId, ct) });
    }

    private static async Task<IResult> UpdateProfileAsync(UpdateProfileRequest input, ClaimsPrincipal user,
        ProfileService profiles, CancellationToken ct)
    {
        if (ActiveLoginSessionRequirement.ReadSession(user) is not { } session)
            return Results.Unauthorized();
        var error = await profiles.UpdateAsync(session.AccountId, input, ct);
        return error switch
        {
            null => Results.NoContent(),
            "account_not_found" => Results.Unauthorized(),
            "nickname_taken" => Results.Conflict(new { errorCode = error }),
            _ => Results.BadRequest(new { errorCode = error })
        };
    }

    private static async Task<IResult> MeAsync(ClaimsPrincipal user, ProfileService profiles,
        HttpContext context, CancellationToken ct)
    {
        if (ActiveLoginSessionRequirement.ReadSession(user) is not { } session)
            return Results.Unauthorized();
        context.Response.Headers.CacheControl = "no-store";
        var profile = await profiles.ReadAsync(session.AccountId, ct);
        return profile is null ? Results.Unauthorized() : Results.Ok(profile);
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

    private static async Task<IResult> Login(Credentials input, LoginService service, HttpContext context,
        IOptionsMonitor<BearerTokenOptions> options, TimeProvider clock, CancellationToken ct)
    {
        var login = await service.SignInAsync(input.Email, input.Password, ct);
        if (login is null)
            return Results.Unauthorized();

        return IssueTokens(login, context, options, clock);
    }

    private static async Task<IResult> Refresh(RefreshRequest input, LoginService service, HttpContext context,
        IOptionsMonitor<BearerTokenOptions> options, TimeProvider clock, CancellationToken ct)
    {
        if (input.RequestId is not { } requestId || requestId == Guid.Empty)
            return Results.BadRequest(new { errorCode = "invalid_request_id", message = "Provide a non-empty requestId UUID." });

        var login = await service.RefreshAsync(input.RefreshToken, requestId, ct);
        if (login is null)
            return Results.Json(new { errorCode = "invalid_refresh_token", message = "Sign in again." }, statusCode: 401);

        return IssueTokens(login, context, options, clock);
    }

    private static IResult IssueTokens(LoginResult login, HttpContext context,
        IOptionsMonitor<BearerTokenOptions> options, TimeProvider clock)
    {
        // AuthenticationProperties serializes ticket timestamps at whole-second precision.
        var now = DateTimeOffset.FromUnixTimeSeconds(clock.GetUtcNow().ToUnixTimeSeconds());
        var sessionExpiry = new DateTimeOffset(login.SessionExpiresAtUtc);
        var expiry = AccessExpiresAt(now, sessionExpiry);
        if (expiry <= now)
            return Results.Unauthorized();

        const string scheme = BearerTokenDefaults.AuthenticationScheme;
        var identity = new ClaimsIdentity(
            [
                new(ClaimTypes.NameIdentifier, login.Account.Id.ToString()),
                new(ClaimTypes.Email, login.Account.Email),
                new(ActiveLoginSessionRequirement.SessionIdClaim, login.SessionId.ToString())
            ],
            scheme);
        var ticket = new AuthenticationTicket(new ClaimsPrincipal(identity),
            new AuthenticationProperties { IssuedUtc = now, ExpiresUtc = expiry }, scheme);
        var accessToken = options.Get(scheme).BearerTokenProtector.Protect(ticket);
        context.Response.Headers.CacheControl = "no-store";
        return Results.Ok(new
        {
            tokenType = "Bearer",
            accessToken,
            expiresIn = (long)(expiry - now).TotalSeconds,
            accessExpiresAt = expiry.UtcDateTime,
            sessionExpiresAt = sessionExpiry.UtcDateTime,
            refreshToken = login.RefreshToken
        });
    }

    internal static DateTimeOffset AccessExpiresAt(DateTimeOffset now, DateTimeOffset sessionExpiry) =>
        now + LoginService.AccessLifetime < sessionExpiry ? now + LoginService.AccessLifetime : sessionExpiry;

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
    internal sealed record RefreshRequest(string? RefreshToken, Guid? RequestId);
}
