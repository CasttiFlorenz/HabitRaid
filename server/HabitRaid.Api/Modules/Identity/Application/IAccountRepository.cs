using HabitRaid.Api.Modules.Identity.Domain;

namespace HabitRaid.Api.Modules.Identity.Application;

internal interface IAccountRepository
{
    Task<Account?> FindAsync(string email, CancellationToken ct);
    Task<Account?> FindByIdAsync(Guid id, CancellationToken ct);
    Task<bool> TryCreateAsync(Account account, CancellationToken ct);
}
