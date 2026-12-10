using HabitRaid.Api.Modules.Identity.Application;
using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Identity.Infrastructure;

internal sealed class LoginSessionRepository(HabitRaidDbContext db) : ILoginSessionRepository
{
    public async Task CreateAsync(LoginSession session, CancellationToken ct)
    {
        db.LoginSessions.Add(session);
        // The new session and any password hash upgrade share the same commit.
        await db.SaveChangesAsync(ct);
    }

    public Task<bool> IsActiveAsync(Guid sessionId, Guid accountId, CancellationToken ct) =>
        db.LoginSessions.AnyAsync(session =>
            session.Id == sessionId && session.AccountId == accountId && session.EndedAtUtc == null, ct);

    public Task EndAsync(Guid sessionId, Guid accountId, DateTime endedAtUtc, CancellationToken ct) =>
        db.LoginSessions
            .Where(session => session.Id == sessionId && session.AccountId == accountId && session.EndedAtUtc == null)
            .ExecuteUpdateAsync(setters => setters.SetProperty(session => session.EndedAtUtc, endedAtUtc), ct);
}
