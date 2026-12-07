using HabitRaid.Api.Modules.Identity.Domain;
using System.Net.Mail;
using Microsoft.AspNetCore.Identity;

namespace HabitRaid.Api.Modules.Identity.Application;

internal sealed record AccountSummary(Guid Id, string Email);

internal sealed record RegistrationResult(AccountSummary? Account, bool Duplicate = false);

internal sealed class IdentityService(IAccountRepository accounts, IPasswordHasher<Account> passwords)
{
    public async Task<RegistrationResult> RegisterAsync(string? rawEmail, string? password, CancellationToken cancellationToken)
    {
        var email = rawEmail?.Trim().ToLowerInvariant();
        if (email is null || email.Length > 254 ||
            !MailAddress.TryCreate(email, out var address) || address.Address != email ||
            password is not { Length: >= 8 and <= 128 })
            return new(null);

        var account = new Account { Id = Guid.NewGuid(), Email = email };
        account.PasswordHash = passwords.HashPassword(account, password);
        return await accounts.TryCreateAsync(account, cancellationToken)
            ? new(new AccountSummary(account.Id, account.Email))
            : new(null, Duplicate: true);
    }

    public async Task<AccountSummary?> AuthenticateAsync(string? rawEmail, string? password, CancellationToken cancellationToken)
    {
        if (rawEmail is not { Length: <= 254 } || password is not { Length: >= 8 and <= 128 })
            return null;

        var email = rawEmail.Trim().ToLowerInvariant();
        var account = await accounts.FindAsync(email, cancellationToken);
        if (account is null)
            return null;

        var verification = passwords.VerifyHashedPassword(account, account.PasswordHash, password);
        if (verification == PasswordVerificationResult.Failed)
            return null;

        if (verification == PasswordVerificationResult.SuccessRehashNeeded)
        {
            account.PasswordHash = passwords.HashPassword(account, password);
            await accounts.SaveAsync(cancellationToken);
        }

        return new AccountSummary(account.Id, account.Email);
    }
}
