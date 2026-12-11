using HabitRaid.Api.Modules.Identity.Application;
using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;
using Npgsql;

namespace HabitRaid.Api.Modules.Identity.Infrastructure;

internal sealed class AccountRepository(HabitRaidDbContext db) : IAccountRepository
{
    public Task<Account?> FindAsync(string email, CancellationToken ct) =>
        db.Accounts.SingleOrDefaultAsync(account => account.Email == email, ct);

    public Task<Account?> FindByIdAsync(Guid id, CancellationToken ct) =>
        db.Accounts.SingleOrDefaultAsync(account => account.Id == id, ct);

    public async Task<bool> TryCreateAsync(Account account, CancellationToken ct)
    {
        db.Accounts.Add(account);
        try
        {
            await db.SaveChangesAsync(ct);
        }
        catch (DbUpdateException error) when (error.InnerException is PostgresException
            { SqlState: PostgresErrorCodes.UniqueViolation, ConstraintName: "IX_Accounts_Email" })
        {
            return false;
        }

        return true;
    }
}
