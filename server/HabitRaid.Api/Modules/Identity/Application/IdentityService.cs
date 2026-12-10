using HabitRaid.Api.Modules.Identity.Domain;
using System.Net.Mail;
using Microsoft.AspNetCore.Identity;

namespace HabitRaid.Api.Modules.Identity.Application;

internal sealed record AccountSummary(Guid Id, string Email);

internal sealed record RegistrationResult(AccountSummary? Account, bool Duplicate = false, bool InvalidCode = false);

internal interface IRegistrationStore
{
    Task<RegistrationResult> CreateVerifiedAccountAsync(
        string email, string? code, Func<Account> createAccount, CancellationToken ct);
}

internal sealed class IdentityService(IRegistrationStore registrations, IPasswordHasher<Account> passwords)
{
    public async Task<RegistrationResult> RegisterAsync(string? rawEmail, string? password, string? code, CancellationToken cancellationToken)
    {
        var email = NormalizeEmail(rawEmail);
        if (email is null || !IsValidRegistrationPassword(password))
            return new(null);

        return await registrations.CreateVerifiedAccountAsync(email, code, () =>
        {
            var account = new Account { Id = Guid.NewGuid(), Email = email };
            account.PasswordHash = passwords.HashPassword(account, password!);
            return account;
        }, cancellationToken);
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
}
