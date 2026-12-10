using System.Security.Claims;
using HabitRaid.Api.Modules.Identity.Application;
using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Modules.Identity.Presentation;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Identity;

namespace HabitRaid.Identity.Tests;

internal static class LoginSessionTests
{
    public static async Task RunAsync()
    {
        const string password = "ValidPassword123";
        var account = new Account { Id = Guid.NewGuid(), Email = "reader@example.test" };
        var passwords = new PasswordHasher<Account>();
        account.PasswordHash = passwords.HashPassword(account, password);
        var store = new LoginStore(account);
        var login = new LoginService(store, passwords, store);
        var ct = CancellationToken.None;

        Check.That(await login.SignInAsync(account.Email, "WrongPassword123", ct) is null, "Reject an incorrect password");
        Check.That(await login.SignInAsync("other@example.test", password, ct) is null, "Reject an unknown account");
        Check.That(store.Sessions.Count == 0, "Failed login does not create a session");

        var result = await login.SignInAsync(" READER@EXAMPLE.TEST ", password, ct)
            ?? throw new InvalidOperationException("Expected valid credentials to sign in");
        Check.That(result.Account == new AccountSummary(account.Id, account.Email), "Sign-in returns the account identity");
        Check.That(store.Sessions[result.SessionId].AccountId == account.Id, "The session belongs to the account");
        Check.That(await CanAccessAsync(store, account.Id, result.SessionId), "Allow an active session");
        Check.That(!await CanAccessAsync(store, Guid.NewGuid(), result.SessionId), "Reject a different account");
        Check.That(!await CanAccessAsync(store, account.Id, Guid.NewGuid()), "Reject an unknown session");
        Check.That(!await CanAccessAsync(store, account.Id, null), "Reject old tokens without a session");
        Check.That(!await CanAccessAsync(store, account.Id, result.SessionId, authenticated: false), "Reject unauthenticated claims");

        var parallel = await login.SignInAsync(account.Email, password, ct)
            ?? throw new InvalidOperationException("Expected a second active session");
        await login.SignOutAsync(result.SessionId, account.Id, ct);
        Check.That(!await CanAccessAsync(store, account.Id, result.SessionId), "Logout invalidates the original session");
        Check.That(await CanAccessAsync(store, account.Id, parallel.SessionId), "Logout preserves other active sessions");
        var fresh = await login.SignInAsync(account.Email, password, ct)
            ?? throw new InvalidOperationException("Expected to sign in again after logout");
        Check.That(fresh.SessionId != result.SessionId && await CanAccessAsync(store, account.Id, fresh.SessionId),
            "A fresh login issues a usable session");
        Console.WriteLine("Login and logout session unit checks passed.");
    }

    private static async Task<bool> CanAccessAsync(
        LoginStore store, Guid accountId, Guid? sessionId, bool authenticated = true)
    {
        var claims = new List<Claim> { new(ClaimTypes.NameIdentifier, accountId.ToString()) };
        if (sessionId is { } id)
            claims.Add(new(ActiveLoginSessionRequirement.SessionIdClaim, id.ToString()));

        var user = new ClaimsPrincipal(new ClaimsIdentity(claims, authenticated ? "test" : null));
        var context = new AuthorizationHandlerContext([new ActiveLoginSessionRequirement()], user, null);
        await new ActiveLoginSessionHandler(store).HandleAsync(context);
        return context.HasSucceeded;
    }

    private sealed class LoginStore(Account account) : IAccountRepository, ILoginSessionRepository
    {
        public Dictionary<Guid, LoginSession> Sessions { get; } = [];

        public Task<Account?> FindAsync(string email, CancellationToken ct) =>
            Task.FromResult<Account?>(email == account.Email ? account : null);

        public Task<bool> TryCreateAsync(Account account, CancellationToken ct) =>
            throw new NotSupportedException();

        public Task CreateAsync(LoginSession session, CancellationToken ct)
        {
            Sessions.Add(session.Id, session);
            return Task.CompletedTask;
        }

        public Task<bool> IsActiveAsync(Guid sessionId, Guid accountId, CancellationToken ct) =>
            Task.FromResult(Sessions.TryGetValue(sessionId, out var session) &&
                session.AccountId == accountId && session.EndedAtUtc is null);

        public Task EndAsync(Guid sessionId, Guid accountId, DateTime endedAtUtc, CancellationToken ct)
        {
            if (Sessions.TryGetValue(sessionId, out var session) && session.AccountId == accountId)
                session.EndedAtUtc ??= endedAtUtc;
            return Task.CompletedTask;
        }
    }
}
