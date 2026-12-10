using HabitRaid.Api.Modules.Identity.Application;
using HabitRaid.Api.Modules.Identity.Domain;
using Microsoft.AspNetCore.Identity;

namespace HabitRaid.Identity.Tests;

internal static class RegistrationTests
{
    public static async Task RunAsync()
    {
        const string email = "reader@example.test";
        const string password = "ValidPassword123";
        const string code = "042731";
        var ct = CancellationToken.None;
        var store = new RegistrationStub(email, code);
        var passwords = new PasswordHasher<Account>();
        var registration = new IdentityService(store, passwords);

        foreach (var invalid in new[] { "Short1", "12345678", "lettersOnly", new string('a', 128) + "1" })
        {
            var rejected = await registration.RegisterAsync(email, invalid, code, ct);
            Check.That(rejected is { Account: null, Duplicate: false, InvalidCode: false },
                "Reject a password that violates the registration rules");
        }

        var invalidEmail = await registration.RegisterAsync("invalid-email", password, code, ct);
        Check.That(invalidEmail.Account is null && store.Calls == 0, "Invalid input never reaches persistence");
        var wrongCode = await registration.RegisterAsync(email, password, "111111", ct);
        Check.That(wrongCode.InvalidCode && store.Account is null, "Rejected challenge produces no account");

        var result = await registration.RegisterAsync(" READER@EXAMPLE.TEST ", password, code, ct);
        var account = store.Account ?? throw new InvalidOperationException("Registration did not create an account");
        Check.That(result.Account == new AccountSummary(account.Id, email) && account.Id != Guid.Empty,
            "Valid registration creates an account with a normalized email");
        Check.That(passwords.VerifyHashedPassword(account, account.PasswordHash, password) ==
            PasswordVerificationResult.Success, "The saved hash can verify the password");
        var duplicate = await registration.RegisterAsync(email, "Different123", code, ct);
        Check.That(duplicate.Duplicate && ReferenceEquals(account, store.Account), "A duplicate leaves the original account intact");
        Console.WriteLine("Registration unit checks passed.");
    }

    private sealed class RegistrationStub(string expectedEmail, string expectedCode) : IRegistrationStore
    {
        public int Calls { get; private set; }
        public Account? Account { get; private set; }

        public Task<RegistrationResult> CreateVerifiedAccountAsync(
            string email, string? code, Func<Account> createAccount, CancellationToken ct)
        {
            Calls++;
            if (Account is not null)
                return Task.FromResult(new RegistrationResult(null, Duplicate: true));
            if (email != expectedEmail || code != expectedCode)
                return Task.FromResult(new RegistrationResult(null, InvalidCode: true));

            Account = createAccount();
            return Task.FromResult(new RegistrationResult(new(Account.Id, Account.Email)));
        }
    }
}
