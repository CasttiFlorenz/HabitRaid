using HabitRaid.Api.Modules.Identity.Application;
using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Identity.Infrastructure;

internal sealed class LoginSessionRepository(HabitRaidDbContext db, TimeProvider clock) : ILoginSessionRepository
{
    public async Task<bool> TryCreateAsync(LoginSession session, string verifiedPasswordHash, CancellationToken ct)
    {
        await using var transaction = await db.Database.BeginTransactionAsync(ct);
        var account = await AccountLock.AcquireAsync(db, session.AccountId, ct);
        if (account?.PasswordHash != verifiedPasswordHash)
            return false;

        db.LoginSessions.Add(session);
        // The new session and any password hash upgrade share the same commit.
        await db.SaveChangesAsync(ct);
        await transaction.CommitAsync(ct);
        return true;
    }

    public Task<bool> IsActiveAsync(Guid sessionId, Guid accountId, CancellationToken ct) =>
        ActiveAt(sessionId, clock.GetUtcNow().UtcDateTime).AnyAsync(session => session.AccountId == accountId, ct);

    public async Task<LoginSession?> RotateAsync(RefreshRotation rotation, CancellationToken ct)
    {
        var active = ActiveAt(rotation.SessionId, rotation.NowUtc);
        await active.Where(session => session.RefreshTokenHash == rotation.CurrentHash)
            .ExecuteUpdateAsync(setters => setters
                .SetProperty(session => session.RefreshTokenHash, rotation.NextHash)
                .SetProperty(session => session.RefreshRotatedAtUtc, rotation.NowUtc), ct);

        var retryCutoff = rotation.NowUtc - LoginService.RefreshRetryWindow;
        return await active.AsNoTracking().SingleOrDefaultAsync(session =>
            session.RefreshTokenHash == rotation.NextHash && session.RefreshRotatedAtUtc > retryCutoff, ct);
    }

    public Task EndAsync(Guid sessionId, Guid accountId, DateTime endedAtUtc, CancellationToken ct) =>
        db.LoginSessions
            .Where(session => session.Id == sessionId && session.AccountId == accountId && session.EndedAtUtc == null)
            .ExecuteUpdateAsync(setters => setters.SetProperty(session => session.EndedAtUtc, endedAtUtc), ct);

    private IQueryable<LoginSession> ActiveAt(Guid sessionId, DateTime nowUtc)
    {
        var cutoff = nowUtc - LoginService.SessionLifetime;
        return db.LoginSessions.Where(session =>
            session.Id == sessionId && session.EndedAtUtc == null && session.StartedAtUtc > cutoff);
    }
}
