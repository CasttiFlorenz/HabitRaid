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
        var clock = new TestClock();
        var store = new LoginStore(account, clock);
        var login = new LoginService(store, passwords, store, clock);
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

        var initial = clock.Now;
        var deadline = new DateTimeOffset(fresh.SessionExpiresAtUtc);
        Check.That(deadline == initial.AddDays(30), "The session ends exactly 30 days after login");
        Check.That(IdentityEndpoints.AccessExpiresAt(initial, deadline) == initial.AddHours(2),
            "An access token expires after two hours");
        Check.That(IdentityEndpoints.AccessExpiresAt(deadline.AddMinutes(-1), deadline) == deadline,
            "An access token cannot outlive its device session");

        clock.Now += TimeSpan.FromDays(3);
        var requestId = Guid.NewGuid();
        var rotated = await login.RefreshAsync(fresh.RefreshToken, requestId, ct)
            ?? throw new InvalidOperationException("Expected refresh after three days");
        Check.That(rotated.RefreshToken != fresh.RefreshToken && rotated.SessionExpiresAtUtc == fresh.SessionExpiresAtUtc,
            "Rotation changes the refresh secret without changing the deadline");
        Check.That(await login.RefreshAsync(fresh.RefreshToken, requestId, ct) == rotated,
            "An identical retry returns the same replacement secret");
        Check.That(await login.RefreshAsync(fresh.RefreshToken, Guid.NewGuid(), ct) is null,
            "An old secret with a new request ID cannot refresh");
        clock.Now += LoginService.RefreshRetryWindow;
        Check.That(await login.RefreshAsync(fresh.RefreshToken, requestId, ct) is null,
            "The recovery window is closed at its exact boundary");
        Check.That(await login.RefreshAsync(result.RefreshToken, Guid.NewGuid(), ct) is null,
            "A revoked session cannot refresh");
        clock.Now = deadline.AddSeconds(-1);
        Check.That(await CanAccessAsync(store, account.Id, fresh.SessionId), "Session is active just before its cutoff");
        clock.Now = deadline;
        Check.That(!await CanAccessAsync(store, account.Id, fresh.SessionId), "Session closes at the exact cutoff");
        Check.That(await login.RefreshAsync(rotated.RefreshToken, Guid.NewGuid(), ct) is null,
            "The current refresh secret also expires at the exact cutoff");
        Console.WriteLine("Login, refresh and logout session unit checks passed.");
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

    private sealed class TestClock : TimeProvider
    {
        public DateTimeOffset Now { get; set; } = new(2026, 12, 10, 0, 0, 0, TimeSpan.Zero);
        public override DateTimeOffset GetUtcNow() => Now;
    }

    private sealed class LoginStore(Account account, TimeProvider clock) : IAccountRepository, ILoginSessionRepository
    {
        public Dictionary<Guid, LoginSession> Sessions { get; } = [];

        public Task<Account?> FindAsync(string email, CancellationToken ct) =>
            Task.FromResult<Account?>(email == account.Email ? account : null);

        public Task<Account?> FindByIdAsync(Guid id, CancellationToken ct) =>
            Task.FromResult<Account?>(id == account.Id ? account : null);

        public Task<bool> TryCreateAsync(Account account, CancellationToken ct) =>
            throw new NotSupportedException();

        public Task<bool> TryCreateAsync(LoginSession session, string verifiedPasswordHash, CancellationToken ct)
        {
            Sessions.Add(session.Id, session);
            return Task.FromResult(true);
        }

        public Task<bool> IsActiveAsync(Guid sessionId, Guid accountId, CancellationToken ct) =>
            Task.FromResult(Sessions.TryGetValue(sessionId, out var session) &&
                session.AccountId == accountId && IsActive(session, clock.GetUtcNow().UtcDateTime));

        public Task<LoginSession?> RotateAsync(RefreshRotation rotation, CancellationToken ct)
        {
            if (!Sessions.TryGetValue(rotation.SessionId, out var session) || !IsActive(session, rotation.NowUtc))
                return Task.FromResult<LoginSession?>(null);
            if (session.RefreshTokenHash == rotation.CurrentHash)
            {
                session.RefreshTokenHash = rotation.NextHash;
                session.RefreshRotatedAtUtc = rotation.NowUtc;
            }
            return Task.FromResult<LoginSession?>(session.RefreshTokenHash == rotation.NextHash &&
                session.RefreshRotatedAtUtc > rotation.NowUtc - LoginService.RefreshRetryWindow ? session : null);
        }

        private static bool IsActive(LoginSession session, DateTime nowUtc) =>
            session.EndedAtUtc is null && nowUtc < session.StartedAtUtc + LoginService.SessionLifetime;

        public Task EndAsync(Guid sessionId, Guid accountId, DateTime endedAtUtc, CancellationToken ct)
        {
            if (Sessions.TryGetValue(sessionId, out var session) && session.AccountId == accountId)
                session.EndedAtUtc ??= endedAtUtc;
            return Task.CompletedTask;
        }
    }
}
