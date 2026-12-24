using HabitRaid.Api.Modules.Raids.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Persistence;

public sealed partial class HabitRaidDbContext
{
    internal DbSet<RaidSettlement> RaidSettlements => Set<RaidSettlement>();

    private static void ConfigureSettlements(ModelBuilder model)
    {
        model.Entity<RaidSettlement>(e =>
        {
            e.ToTable("RaidSettlements", t =>
            {
                t.HasCheckConstraint("CK_RaidSettlements_Result", """
                    "Reason" IN ('Victory', 'Wipe', 'Timeout') AND "FinalBossHp" >= 0
                    """);
                t.HasCheckConstraint("CK_RaidSettlements_ExperiencePercent", """
                    "ExperiencePercent" IS NULL OR "ExperiencePercent" > 0
                    """);
                t.HasCheckConstraint("CK_RaidSettlements_Phase", """
                    ("Phase" IN ('Pending', 'Processing', 'Failed') AND "CompletedAtUtc" IS NULL)
                    OR ("Phase" = 'Completed' AND "CompletedAtUtc" IS NOT NULL AND "CompletedAtUtc" >= "EndedAtUtc")
                    """);
            });
            e.HasKey(s => s.RaidRunId);
            e.HasOne<RaidRun>().WithOne().HasForeignKey<RaidSettlement>(s => s.RaidRunId).OnDelete(DeleteBehavior.Restrict);
            e.Property(s => s.Reason).HasConversion<string>().HasMaxLength(16);
            e.Property(s => s.Phase).HasConversion<string>().HasMaxLength(16).IsConcurrencyToken();
            e.HasIndex(s => new { s.EndedAtUtc, s.RaidRunId }).HasFilter(""" "CompletedAtUtc" IS NULL """);
        });
        model.Entity<RaidSettlementContribution>(e =>
        {
            e.ToTable("RaidSettlementContributions", t => t.HasCheckConstraint(
                "CK_RaidSettlementContributions_Value", """ "Contribution" >= 0 AND ("FinalHp" IS NULL OR "FinalHp" >= 0) """));
            e.HasKey(c => new { c.RaidRunId, c.AccountId });
            e.HasOne<RaidSettlement>().WithMany(s => s.Contributions).HasForeignKey(c => c.RaidRunId)
                .OnDelete(DeleteBehavior.Restrict);
            e.HasOne<RaidRunParticipant>().WithMany().HasForeignKey(c => new { c.RaidRunId, c.AccountId })
                .OnDelete(DeleteBehavior.Restrict);
        });
    }
}
