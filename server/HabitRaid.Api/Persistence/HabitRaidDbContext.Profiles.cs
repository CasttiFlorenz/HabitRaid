using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Modules.Rewards.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Persistence;

public sealed partial class HabitRaidDbContext
{
    public DbSet<UserProgress> UserProgresses => Set<UserProgress>();
    public DbSet<UserItem> UserItems => Set<UserItem>();

    private void ConfigureProfiles(ModelBuilder model)
    {
        var postgres = Database.IsNpgsql();
        model.Entity<Account>(account =>
        {
            account.ToTable("Accounts", table =>
            {
                table.HasCheckConstraint("CK_Accounts_Nickname", """
                    "Nickname" IS NULL OR ("Nickname" = trim("Nickname") AND length("Nickname") BETWEEN 2 AND 20)
                    """);
                if (postgres)
                {
                    table.HasCheckConstraint("CK_Accounts_Avatar",
                        """ "Avatar" IS NULL OR "Avatar" ~ '^[a-z][a-z0-9_]{0,63}$' """);
                    table.HasCheckConstraint("CK_Accounts_TimeZone",
                        """ "TimeZone" = 'UTC' OR "TimeZone" ~ '^[A-Za-z]+(/[A-Za-z0-9_+-]+)+$' """);
                }
            });
            account.Property(a => a.Nickname).HasMaxLength(20);
            account.Property<string>("NormalizedNickname")
                .HasComputedColumnSql("""lower(trim("Nickname"))""", stored: true);
            account.HasIndex("NormalizedNickname").IsUnique();
            account.Property(a => a.Avatar).HasMaxLength(64);
            account.Property(a => a.TimeZone).HasMaxLength(100).HasDefaultValue("UTC");
        });

        model.Entity<UserItem>(item =>
        {
            item.ToTable("UserItems", table => table.HasCheckConstraint("CK_UserItems_ItemId",
                """ "ItemId" IN ('tide', 'leaf', 'first', 'streak') """));
            item.HasKey(i => new { i.AccountId, i.ItemId });
            item.Property(i => i.ItemId).HasMaxLength(40);
            item.HasOne<Account>().WithMany().HasForeignKey(i => i.AccountId).OnDelete(DeleteBehavior.Cascade);
        });
        model.Entity<UserProgress>(progress =>
        {
            progress.ToTable("UserProgresses", table =>
            {
                table.HasCheckConstraint("CK_UserProgresses_Progress", """ "Level" >= 1 AND "Experience" >= 0 """);
                table.HasCheckConstraint("CK_UserProgresses_Frame",
                    """ "EquippedFrameId" IS NULL OR "EquippedFrameId" IN ('tide', 'leaf') """);
            });
            progress.HasKey(p => p.AccountId);
            progress.Property(p => p.Level).HasDefaultValue(1);
            progress.Property(p => p.Experience).HasDefaultValue(0L);
            progress.Property(p => p.EquippedFrameId).HasMaxLength(40);
            progress.HasOne<Account>().WithOne().HasForeignKey<UserProgress>(p => p.AccountId)
                .OnDelete(DeleteBehavior.Cascade);
            progress.HasOne<UserItem>().WithMany().HasForeignKey(p => new { p.AccountId, p.EquippedFrameId })
                .OnDelete(DeleteBehavior.NoAction);
        });
    }
}
