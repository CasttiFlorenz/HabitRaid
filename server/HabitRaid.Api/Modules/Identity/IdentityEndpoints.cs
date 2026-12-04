using System.Net.Mail;
using System.Security.Claims;
using HabitRaid.Api.Persistence;
using Microsoft.AspNetCore.Authentication.BearerToken;
using Microsoft.AspNetCore.Identity;
using Microsoft.EntityFrameworkCore;
using Npgsql;

namespace HabitRaid.Api.Modules.Identity;

internal static class IdentityEndpoints
{
    internal static void MapIdentityEndpoints(this WebApplication app)
    {
        var auth = app.MapGroup("/api/v1/auth");
        auth.MapPost("/register", Register).RequireRateLimiting("identity");
        auth.MapPost("/login", Login).RequireRateLimiting("identity");
        auth.MapGet("/me", (ClaimsPrincipal user) => Results.Ok(new
        {
            id = user.FindFirstValue(ClaimTypes.NameIdentifier),
            email = user.FindFirstValue(ClaimTypes.Email)
        })).RequireAuthorization();
    }

    private static async Task<IResult> Register(
        Credentials input, HabitRaidDbContext db, IPasswordHasher<Account> passwords,
        CancellationToken cancellationToken)
    {
        var email = input.Email?.Trim().ToLowerInvariant();
        if (email is null || email.Length > 254 ||
            !MailAddress.TryCreate(email, out var address) || address.Address != email ||
            input.Password is not { Length: >= 8 and <= 128 })
            return Results.BadRequest(new { message = "Enter a valid email and a password of 8–128 characters." });

        var account = new Account { Id = Guid.NewGuid(), Email = email };
        account.PasswordHash = passwords.HashPassword(account, input.Password);
        db.Accounts.Add(account);
        try
        {
            await db.SaveChangesAsync(cancellationToken);
        }
        catch (DbUpdateException error) when (error.InnerException is PostgresException
            { SqlState: PostgresErrorCodes.UniqueViolation, ConstraintName: "IX_Accounts_Email" })
        {
            return Results.Conflict(new { message = "This email address is already registered." });
        }

        return Results.Created((string?)null, new { account.Id, account.Email });
    }

    private static async Task<IResult> Login(
        Credentials input, HabitRaidDbContext db, IPasswordHasher<Account> passwords,
        CancellationToken cancellationToken)
    {
        if (input.Email is not { Length: <= 254 } || input.Password is not { Length: >= 8 and <= 128 })
            return Results.Unauthorized();

        var email = input.Email.Trim().ToLowerInvariant();
        var account = await db.Accounts.SingleOrDefaultAsync(
            candidate => candidate.Email == email, cancellationToken);
        if (account is null)
            return Results.Unauthorized();

        var verification = passwords.VerifyHashedPassword(account, account.PasswordHash, input.Password);
        if (verification == PasswordVerificationResult.Failed)
            return Results.Unauthorized();

        if (verification == PasswordVerificationResult.SuccessRehashNeeded)
        {
            account.PasswordHash = passwords.HashPassword(account, input.Password);
            await db.SaveChangesAsync(cancellationToken);
        }

        var identity = new ClaimsIdentity(
            [new(ClaimTypes.NameIdentifier, account.Id.ToString()), new(ClaimTypes.Email, account.Email)],
            BearerTokenDefaults.AuthenticationScheme);
        return Results.SignIn(new ClaimsPrincipal(identity));
    }

    internal sealed record Credentials(string? Email, string? Password);
}
