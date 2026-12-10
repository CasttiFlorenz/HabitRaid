using HabitRaid.Api.Modules.Identity.Domain;
using Microsoft.AspNetCore.Identity;

namespace HabitRaid.Api.Modules.Identity.Application;

internal sealed record LoginResult(AccountSummary Account, Guid SessionId);

internal interface ILoginSessionRepository
{
    Task CreateAsync(LoginSession session, CancellationToken ct);
    Task<bool> IsActiveAsync(Guid sessionId, Guid accountId, CancellationToken ct);
    Task EndAsync(Guid sessionId, Guid accountId, DateTime endedAtUtc, CancellationToken ct);
}

internal sealed class LoginService(
    IAccountRepository accounts, IPasswordHasher<Account> passwords, ILoginSessionRepository sessions)
{
    public async Task<LoginResult?> SignInAsync(string? rawEmail, string? password, CancellationToken ct)
    {
        if (rawEmail is not { Length: <= 254 } || password is not { Length: >= 8 and <= 128 })
            return null;

        var account = await accounts.FindAsync(rawEmail.Trim().ToLowerInvariant(), ct);
        if (account is null)
            return null;

        var verification = passwords.VerifyHashedPassword(account, account.PasswordHash, password);
        if (verification == PasswordVerificationResult.Failed)
            return null;

        if (verification == PasswordVerificationResult.SuccessRehashNeeded)
            account.PasswordHash = passwords.HashPassword(account, password);

        var session = new LoginSession
        {
            Id = Guid.NewGuid(),
            AccountId = account.Id,
            StartedAtUtc = DateTime.UtcNow
        };
        await sessions.CreateAsync(session, ct);
        return new(new(account.Id, account.Email), session.Id);
    }

    public Task SignOutAsync(Guid sessionId, Guid accountId, CancellationToken ct) =>
        sessions.EndAsync(sessionId, accountId, DateTime.UtcNow, ct);
}
