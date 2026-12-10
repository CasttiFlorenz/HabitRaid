using HabitRaid.Api.Modules.Identity.Domain;
using System.Net.Mail;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;
using Microsoft.AspNetCore.Identity;

namespace HabitRaid.Api.Modules.Identity.Application;

internal sealed record AccountSummary(Guid Id, string Email);

internal sealed record RegistrationResult(AccountSummary? Account, bool Duplicate = false, bool InvalidCode = false);

internal sealed class IdentityService(IAccountRepository accounts, IPasswordHasher<Account> passwords,
    HabitRaidDbContext db, RegistrationCodeService codes)
{
    public async Task<RegistrationResult> RegisterAsync(string? rawEmail, string? password, string? code, CancellationToken cancellationToken)
    {
        var email = NormalizeEmail(rawEmail);
        if (email is null || !IsValidRegistrationPassword(password))
            return new(null);

        if (await accounts.FindAsync(email, cancellationToken) is not null)
            return new(null, Duplicate: true);

        await using var transaction = await db.Database.BeginTransactionAsync(cancellationToken);
        if (!await codes.ConsumeAsync(email, code, cancellationToken))
        {
            await transaction.CommitAsync(cancellationToken);
            return new(null, InvalidCode: true);
        }

        var account = new Account { Id = Guid.NewGuid(), Email = email };
        account.PasswordHash = passwords.HashPassword(account, password!);
        if (!await accounts.TryCreateAsync(account, cancellationToken))
            return new(null, Duplicate: true);

        await transaction.CommitAsync(cancellationToken);
        return new(new AccountSummary(account.Id, account.Email));
    }

    internal static bool IsValidRegistrationPassword(string? password) =>
        password is { Length: >= 8 and <= 128 } &&
        password.Any(char.IsLetter) && password.Any(char.IsDigit);

    internal static string? NormalizeEmail(string? rawEmail)
    {
        var email = rawEmail?.Trim().ToLowerInvariant();
        return email is { Length: <= 254 } &&
            MailAddress.TryCreate(email, out var address) && address.Address == email ? email : null;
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
