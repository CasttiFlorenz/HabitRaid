using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Modules.Notifications.Domain;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Rewards.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Persistence;

public sealed partial class HabitRaidDbContext
{
    internal DbSet<SettlementReward> SettlementRewards => Set<SettlementReward>();
    internal DbSet<SettlementNotification> SettlementNotifications => Set<SettlementNotification>();

    private static void ConfigureSettlementOutputs(ModelBuilder model)
    {
        model.Entity<SettlementReward>(e =>
        {
            e.ToTable("SettlementRewards", t => t.HasCheckConstraint("CK_SettlementRewards_Source", """
                ("RewardKey" = 'experience' AND "Amount" > 0 AND "ItemId" IS NULL
                    AND "ExperienceSourceId" IS NOT NULL AND "ExperienceSourceId" = "RaidRunId")
                OR ("RewardKey" <> 'experience' AND "Amount" = 1 AND "ExperienceSourceId" IS NULL
                    AND "ItemId" IS NOT NULL AND "ItemId" = "RewardKey")
                """));
            e.HasKey(x => new { x.RaidRunId, x.AccountId, x.RewardKey });
            e.Property(x => x.RewardKey).HasMaxLength(40);
            e.Property(x => x.ItemId).HasMaxLength(40);
            e.HasOne<RaidSettlementContribution>().WithMany().HasForeignKey(x => new { x.RaidRunId, x.AccountId })
                .OnDelete(DeleteBehavior.Restrict);
            e.HasOne<Account>().WithMany().HasForeignKey(x => x.AccountId).OnDelete(DeleteBehavior.Cascade);
            // Deferred in PostgreSQL so the unique grant can be reserved before posting the source.
            e.HasOne<ExperienceEntry>().WithMany()
                .HasForeignKey(x => new { x.AccountId, x.ExperienceSourceId, x.Amount })
                .HasPrincipalKey(x => new { x.AccountId, x.SourceId, x.Amount })
                .HasConstraintName("FK_SettlementRewards_Experience").OnDelete(DeleteBehavior.NoAction);
            e.HasOne<UserItem>().WithMany().HasForeignKey(x => new { x.AccountId, x.ItemId })
                .HasConstraintName("FK_SettlementRewards_Item").OnDelete(DeleteBehavior.NoAction);
        });

        model.Entity<SettlementNotification>(e =>
        {
            e.ToTable("SettlementNotifications", t =>
            {
                t.HasCheckConstraint("CK_SettlementNotifications_Target", """ "Target" = 'raid-report' """);
                t.HasCheckConstraint("CK_SettlementNotifications_State", """
                    ("Status" = 'Pending' AND "Attempts" = 0 AND "LastAttemptAtUtc" IS NULL
                        AND "NextAttemptAtUtc" IS NOT NULL)
                    OR ("Status" = 'Retry' AND "Attempts" > 0 AND "LastAttemptAtUtc" IS NOT NULL
                        AND "NextAttemptAtUtc" IS NOT NULL AND "NextAttemptAtUtc" > "LastAttemptAtUtc")
                    OR ("Status" = 'Delivered' AND "Attempts" > 0 AND "LastAttemptAtUtc" IS NOT NULL
                        AND "NextAttemptAtUtc" IS NULL)
                    """);
            });
            e.HasKey(x => x.Id);
            e.Property(x => x.Id).ValueGeneratedNever();
            e.Property(x => x.Target).HasMaxLength(32);
            e.Property(x => x.Status).HasConversion<string>().HasMaxLength(16);
            e.HasIndex(x => new { x.RaidRunId, x.AccountId }).IsUnique();
            e.HasIndex(x => new { x.NextAttemptAtUtc, x.Id }).HasFilter(""" "NextAttemptAtUtc" IS NOT NULL """);
            e.HasOne<RaidSettlementContribution>().WithMany().HasForeignKey(x => new { x.RaidRunId, x.AccountId })
                .OnDelete(DeleteBehavior.Restrict);
            e.HasOne<Account>().WithMany().HasForeignKey(x => x.AccountId).OnDelete(DeleteBehavior.Cascade);
        });
    }
}
