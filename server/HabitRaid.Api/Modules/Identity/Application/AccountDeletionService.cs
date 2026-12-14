using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Modules.Identity.Infrastructure;
using HabitRaid.Api.Modules.Squads.Application;
using HabitRaid.Api.Persistence;
using Microsoft.AspNetCore.Identity;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Identity.Application;

internal sealed record AccountDeletionStatus(string Status, DateTimeOffset? DeadlineUtc, bool CanCancel);

internal sealed record AccountDeletionResult(AccountDeletionStatus? Status, bool DeadlinePassed = false);

internal sealed class AccountDeletionService(
    HabitRaidDbContext db, IPasswordHasher<Account> passwords, TimeProvider clock)
{
    private static readonly TimeSpan GracePeriod = TimeSpan.FromDays(30);

    public async Task<AccountDeletionStatus> ReadAsync(Guid accountId, CancellationToken ct)
    {
        var request = await db.Set<AccountDeletionRequest>().AsNoTracking()
            .SingleOrDefaultAsync(value => value.AccountId == accountId, ct);
        return Describe(request, clock.GetUtcNow());
    }

    public async Task<AccountDeletionResult> ChangeAsync(
        Guid accountId, string? password, bool cancel, CancellationToken ct)
    {
        if (password is not { Length: >= 8 and <= 128 })
            return new(null);

        await using var transaction = await db.Database.BeginTransactionAsync(ct);
        var account = await AccountLock.AcquireAsync(db, accountId, ct);
        if (account is null ||
            passwords.VerifyHashedPassword(account, account.PasswordHash, password) == PasswordVerificationResult.Failed)
            return new(null);

        var now = clock.GetUtcNow();
        var requestedAt = now.AddTicks(-(now.Ticks % TimeSpan.TicksPerMicrosecond));
        var requests = db.Set<AccountDeletionRequest>();
        var request = await requests.FindAsync([accountId], ct);
        if (request is { CancelledAtUtc: null } && request.DeadlineUtc <= now)
            return new(Describe(request, now), DeadlinePassed: true);

        if (cancel)
        {
            if (request is { CancelledAtUtc: null })
                request.CancelledAtUtc = now;
        }
        else if (request is null)
        {
            request = new AccountDeletionRequest
            {
                AccountId = accountId,
                RequestedAtUtc = requestedAt,
                DeadlineUtc = requestedAt + GracePeriod
            };
            requests.Add(request);
        }
        else if (request.CancelledAtUtc is not null)
        {
            request.RequestedAtUtc = requestedAt;
            request.DeadlineUtc = requestedAt + GracePeriod;
            request.CancelledAtUtc = null;
        }

        await db.SaveChangesAsync(ct);
        await transaction.CommitAsync(ct);
        return new(Describe(request, now));
    }

    public async Task<Guid[]> FindDueAccountsAsync(CancellationToken ct)
    {
        var now = clock.GetUtcNow();
        return await db.Set<AccountDeletionRequest>()
            .Where(request => request.CancelledAtUtc == null && request.DeadlineUtc <= now)
            .OrderBy(request => request.DeadlineUtc).Select(request => request.AccountId).ToArrayAsync(ct);
    }

    public async Task PurgeAsync(Guid accountId, CancellationToken ct)
    {
        await using var transaction = await db.Database.BeginTransactionAsync(ct);
        var account = await AccountLock.AcquireAsync(db, accountId, ct);
        var now = clock.GetUtcNow();
        if (account is null || !await db.Set<AccountDeletionRequest>().AnyAsync(request =>
                request.AccountId == accountId && request.CancelledAtUtc == null && request.DeadlineUtc <= now, ct))
            return;

        await SquadManagement.LeaveOnPurgeAsync(db, accountId, now.UtcDateTime, ct);
        var habitIds = db.Habits.Where(habit => habit.AccountId == accountId).Select(habit => habit.Id);
        await db.ActionPointLedgerEntries.Where(entry => entry.AccountId == accountId).ExecuteDeleteAsync(ct);
        await db.ActionPointAccounts.Where(balance => balance.AccountId == accountId).ExecuteDeleteAsync(ct);
        await db.DailyCheckIns.Where(checkIn => checkIn.AccountId == accountId).ExecuteDeleteAsync(ct);
        await db.CheckInTimers.Where(timer => timer.AccountId == accountId).ExecuteDeleteAsync(ct);
        await db.AgentTasks.Where(task => task.AccountId == accountId || habitIds.Contains(task.HabitId)).ExecuteDeleteAsync(ct);
        await db.AgentDrafts.Where(draft => draft.AccountId == accountId || habitIds.Contains(draft.HabitId)).ExecuteDeleteAsync(ct);
        await db.CheckInPlans.Where(plan => habitIds.Contains(plan.HabitId)).ExecuteDeleteAsync(ct);
        // Some upgraded development databases retain account-owned schedules from #59.
        var schedulesExist = await db.Database.SqlQuery<bool>($"""
            SELECT to_regclass('public."HabitSchedules"') IS NOT NULL AS "Value"
            """).SingleAsync(ct);
        if (schedulesExist)
            await db.Database.ExecuteSqlInterpolatedAsync($"""
                DELETE FROM "HabitSchedules" WHERE "HabitId" IN
                    (SELECT "Id" FROM "Habits" WHERE "AccountId" = {accountId})
                """, ct);
        await db.Habits.Where(habit => habit.AccountId == accountId).ExecuteDeleteAsync(ct);
        await db.LoginSessions.Where(session => session.AccountId == accountId).ExecuteDeleteAsync(ct);
        await db.RegistrationCodes.Where(code => code.Email == account.Email).ExecuteDeleteAsync(ct);
        await db.Accounts.Where(value => value.Id == accountId).ExecuteDeleteAsync(ct);
        db.Add(new AccountDeletionAudit { Id = Guid.NewGuid(), CompletedOnUtc = DateOnly.FromDateTime(now.UtcDateTime) });
        await db.SaveChangesAsync(ct);
        await transaction.CommitAsync(ct);
    }

    private static AccountDeletionStatus Describe(AccountDeletionRequest? request, DateTimeOffset now) =>
        request switch
        {
            null => new("none", null, false),
            { CancelledAtUtc: not null } => new("cancelled", null, false),
            _ when request.DeadlineUtc <= now => new("due", request.DeadlineUtc, false),
            _ => new("pending", request.DeadlineUtc, true)
        };
}
