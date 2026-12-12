using System.Security.Cryptography;
using HabitRaid.Api.Modules.Identity.Domain;
using Microsoft.AspNetCore.Identity;

namespace HabitRaid.Api.Modules.Identity.Application;

internal sealed record LoginResult(AccountSummary Account, Guid SessionId, string RefreshToken, DateTime SessionExpiresAtUtc);

internal sealed record RefreshRotation(Guid SessionId, string CurrentHash, string NextHash, DateTime NowUtc);

internal interface ILoginSessionRepository
{
    Task<bool> TryCreateAsync(LoginSession session, string verifiedPasswordHash, CancellationToken ct);
    Task<bool> IsActiveAsync(Guid sessionId, Guid accountId, CancellationToken ct);
    Task<LoginSession?> RotateAsync(RefreshRotation rotation, CancellationToken ct);
    Task EndAsync(Guid sessionId, Guid accountId, DateTime endedAtUtc, CancellationToken ct);
}

internal sealed class LoginService(
    IAccountRepository accounts, IPasswordHasher<Account> passwords, ILoginSessionRepository sessions, TimeProvider clock)
{
    internal static readonly TimeSpan SessionLifetime = TimeSpan.FromDays(30);
    internal static readonly TimeSpan AccessLifetime = TimeSpan.FromHours(2);
    internal static readonly TimeSpan RefreshRetryWindow = TimeSpan.FromMinutes(2);

    public async Task<LoginResult?> SignInAsync(string? rawEmail, string? password, CancellationToken ct)
    {
        if (rawEmail is not { Length: <= 254 } || password is not { Length: >= 8 and <= 128 })
            return null;

        var account = await accounts.FindAsync(rawEmail.Trim().ToLowerInvariant(), ct);
        if (account is null)
            return null;

        var verifiedPasswordHash = account.PasswordHash;
        var verification = passwords.VerifyHashedPassword(account, verifiedPasswordHash, password);
        if (verification == PasswordVerificationResult.Failed)
            return null;

        if (verification == PasswordVerificationResult.SuccessRehashNeeded)
            account.PasswordHash = passwords.HashPassword(account, password);

        var secret = RandomNumberGenerator.GetBytes(32);
        var now = DateTimeOffset.FromUnixTimeSeconds(clock.GetUtcNow().ToUnixTimeSeconds()).UtcDateTime;
        var session = new LoginSession
        {
            Id = Guid.NewGuid(),
            AccountId = account.Id,
            StartedAtUtc = now,
            RefreshTokenHash = Hash(secret)
        };
        if (!await sessions.TryCreateAsync(session, verifiedPasswordHash, ct))
            return null;
        return new(new(account.Id, account.Email), session.Id, FormatToken(session.Id, secret),
            session.StartedAtUtc + SessionLifetime);
    }

    public async Task<LoginResult?> RefreshAsync(string? token, Guid requestId, CancellationToken ct)
    {
        if (requestId == Guid.Empty || token is not { Length: 97 } || token[32] != '.' ||
            !Guid.TryParseExact(token[..32], "N", out var sessionId))
            return null;

        byte[] secret;
        try
        {
            secret = Convert.FromHexString(token.AsSpan(33));
        }
        catch (FormatException)
        {
            return null;
        }

        // Derive the same replacement for a retry without persisting either plaintext credential.
        var next = HMACSHA256.HashData(secret, requestId.ToByteArray());
        var rotation = new RefreshRotation(sessionId, Hash(secret), Hash(next), clock.GetUtcNow().UtcDateTime);
        var session = await sessions.RotateAsync(rotation, ct);
        if (session is null || await accounts.FindByIdAsync(session.AccountId, ct) is not { } account)
            return null;

        return new(new(account.Id, account.Email), session.Id, FormatToken(session.Id, next),
            session.StartedAtUtc + SessionLifetime);
    }

    public Task SignOutAsync(Guid sessionId, Guid accountId, CancellationToken ct) =>
        sessions.EndAsync(sessionId, accountId, clock.GetUtcNow().UtcDateTime, ct);

    private static string Hash(byte[] secret) => Convert.ToHexString(SHA256.HashData(secret));

    private static string FormatToken(Guid sessionId, byte[] secret) => $"{sessionId:N}.{Convert.ToHexString(secret)}";
}
