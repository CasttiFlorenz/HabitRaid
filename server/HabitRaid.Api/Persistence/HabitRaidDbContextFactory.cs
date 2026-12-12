using Microsoft.EntityFrameworkCore;
using Microsoft.EntityFrameworkCore.Design;

namespace HabitRaid.Api.Persistence;

public sealed class HabitRaidDbContextFactory : IDesignTimeDbContextFactory<HabitRaidDbContext>
{
    public HabitRaidDbContext CreateDbContext(string[] args) =>
        new(new DbContextOptionsBuilder<HabitRaidDbContext>().UseNpgsql().Options);
}
