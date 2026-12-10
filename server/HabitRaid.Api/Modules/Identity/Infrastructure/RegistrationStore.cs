using HabitRaid.Api.Modules.Identity.Application;
using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Identity.Infrastructure;

internal sealed class RegistrationStore(
    HabitRaidDbContext db, IAccountRepository accounts, RegistrationCodeService codes) : IRegistrationStore
{
    public async Task<RegistrationResult> CreateVerifiedAccountAsync(
        string email, string? code, Func<Account> createAccount, CancellationToken ct)
    {
        if (await accounts.FindAsync(email, ct) is not null)
            return new(null, Duplicate: true);

        await using var transaction = await db.Database.BeginTransactionAsync(ct);
        if (!await codes.ConsumeAsync(email, code, ct))
        {
            // A failed verification can decrement the number of remaining attempts.
            await transaction.CommitAsync(ct);
            return new(null, InvalidCode: true);
        }

        var account = createAccount();
        if (!await accounts.TryCreateAsync(account, ct))
            return new(null, Duplicate: true);

        await transaction.CommitAsync(ct);
        return new(new AccountSummary(account.Id, account.Email));
    }
}
