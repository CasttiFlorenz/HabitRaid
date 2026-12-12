using HabitRaid.Api.Modules.Identity.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Identity.Infrastructure;

internal static class AccountLifecycleMappings
{
    public static void ConfigureAccountLifecycle(this ModelBuilder model)
    {
        model.Entity<PasswordReset>(reset =>
        {
            reset.ToTable("PasswordResets");
            reset.HasKey(value => value.AccountId);
            reset.HasOne<Account>().WithOne().HasForeignKey<PasswordReset>(value => value.AccountId)
                .OnDelete(DeleteBehavior.Cascade);
            reset.Property(value => value.TokenDigest).HasMaxLength(64);
            reset.HasIndex(value => value.TokenDigest).IsUnique();
        });
        model.Entity<AccountDeletionRequest>(request =>
        {
            request.ToTable("AccountDeletionRequests");
            request.HasKey(value => value.AccountId);
            request.HasOne<Account>().WithOne().HasForeignKey<AccountDeletionRequest>(value => value.AccountId)
                .OnDelete(DeleteBehavior.Cascade);
            request.HasIndex(value => value.DeadlineUtc).HasFilter("\"CancelledAtUtc\" IS NULL");
        });
        model.Entity<AccountDeletionAudit>(audit =>
        {
            audit.ToTable("AccountDeletionAudits");
            audit.HasKey(value => value.Id);
            audit.Property(value => value.Id).ValueGeneratedNever();
        });
    }
}
