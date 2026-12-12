using System.Security.Claims;
using HabitRaid.Api.Modules.Identity.Application;
using HabitRaid.Api.Modules.Identity.Infrastructure;
using Microsoft.AspNetCore.RateLimiting;

namespace HabitRaid.Api.Modules.Identity.Presentation;

internal static class AccountLifecycleEndpoints
{
    private const string RecoveryPolicy = "password-recovery";

    public static void AddAccountLifecycle(this IServiceCollection services)
    {
        services.AddScoped<PasswordRecoveryService>();
        services.AddScoped<AccountDeletionService>();
        services.AddSingleton<PasswordRecoveryQueue>();
        services.AddHostedService(provider => provider.GetRequiredService<PasswordRecoveryQueue>());
        services.AddHostedService<AccountDeletionWorker>();
        services.Configure<RateLimiterOptions>(options =>
            options.AddFixedWindowLimiter(RecoveryPolicy, limiter =>
            {
                limiter.PermitLimit = 60;
                limiter.Window = TimeSpan.FromMinutes(1);
            }));
    }

    public static void MapAccountLifecycle(this RouteGroupBuilder auth)
    {
        auth.MapPost("/password-reset-requests", (ResetLinkRequest input, PasswordRecoveryQueue queue) =>
        {
            if (IdentityService.NormalizeEmail(input.Email) is { } email)
                queue.Enqueue(email);
            return Results.Accepted();
        }).RequireRateLimiting(RecoveryPolicy);

        auth.MapPost("/password-resets", async (ResetPasswordRequest input, PasswordRecoveryService service, CancellationToken ct) =>
            await service.ResetAsync(input.Token, input.NewPassword, ct)
                ? Results.NoContent()
                : Results.BadRequest(new { errorCode = "invalid_password_reset" }))
            .RequireRateLimiting(RecoveryPolicy);

        var deletion = auth.MapGroup("/account-deletion").RequireAuthorization();
        deletion.MapGet("", async (ClaimsPrincipal user, AccountDeletionService service, CancellationToken ct) =>
        {
            if (ActiveLoginSessionRequirement.ReadSession(user) is not { } session)
                return Results.Unauthorized();
            return Results.Ok(await service.ReadAsync(session.AccountId, ct));
        });
        deletion.MapPost("", (ConfirmPasswordRequest input, ClaimsPrincipal user, AccountDeletionService service,
            CancellationToken ct) => ChangeAsync(input, user, service, cancel: false, ct)).RequireRateLimiting(RecoveryPolicy);
        deletion.MapPost("/cancel", (ConfirmPasswordRequest input, ClaimsPrincipal user, AccountDeletionService service,
            CancellationToken ct) => ChangeAsync(input, user, service, cancel: true, ct)).RequireRateLimiting(RecoveryPolicy);
    }

    private static async Task<IResult> ChangeAsync(ConfirmPasswordRequest input, ClaimsPrincipal user,
        AccountDeletionService service, bool cancel, CancellationToken ct)
    {
        if (ActiveLoginSessionRequirement.ReadSession(user) is not { } session)
            return Results.Unauthorized();

        var result = await service.ChangeAsync(session.AccountId, input.Password, cancel, ct);
        if (result.Status is null)
            return Results.Json(new { errorCode = "invalid_credentials" }, statusCode: 401);
        return result.DeadlinePassed ? Results.Conflict(result.Status) : Results.Ok(result.Status);
    }

    private sealed record ResetLinkRequest(string? Email);
    private sealed record ResetPasswordRequest(string? Token, string? NewPassword);
    private sealed record ConfirmPasswordRequest(string? Password);
}
