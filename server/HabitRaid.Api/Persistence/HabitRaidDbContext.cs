using HabitRaid.Api.Modules.Identity.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Persistence;

public sealed class HabitRaidDbContext(DbContextOptions<HabitRaidDbContext> options)
    : DbContext(options)
{
    public DbSet<Account> Accounts => Set<Account>();

    protected override void OnModelCreating(ModelBuilder model)
    {
        model.Entity<Account>().HasIndex(account => account.Email).IsUnique();
        model.Entity<Account>().Property(account => account.Email).HasMaxLength(254);
    }
}
