using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Identity.Infrastructure;

internal static class AccountLock
{
    // Keep the transaction open until the account mutation and its side effects commit.
    public static async Task<Account?> AcquireAsync(HabitRaidDbContext db, Guid id, CancellationToken ct)
    {
        var rows = await db.Accounts.FromSqlInterpolated($"""
            SELECT * FROM "Accounts" WHERE "Id" = {id} FOR UPDATE
            """).AsNoTracking().ToListAsync(ct);
        return rows.SingleOrDefault();
    }
}
