using HabitRaid.Api.Modules.Raids.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Persistence;

public sealed partial class HabitRaidDbContext
{
    internal DbSet<RaidAction> RaidActions => Set<RaidAction>();

    private static void ConfigureRaidActions(ModelBuilder model)
    {
        model.Entity<RaidRun>(run =>
        {
            run.Property(x => x.StateVersion).HasDefaultValue(0).IsConcurrencyToken();
            run.ToTable("RaidRuns", table => table.HasCheckConstraint("CK_RaidRuns_StateVersion",
                """ "StateVersion" >= 0 """));
        });

        model.Entity<RaidAction>(action =>
        {
            action.ToTable("RaidActions", table =>
            {
                table.HasCheckConstraint("CK_RaidActions_Version",
                    """ "VersionBefore" >= 0 AND "VersionAfter" - 1 = "VersionBefore" """);
                table.HasCheckConstraint("CK_RaidActions_Effects", """
                    "BossHpBefore" >= 0 AND "BossHpAfter" >= 0
                    AND "ContributionBefore" >= 0 AND "ContributionAfter" >= 0 AND "EffectAmount" >= 0
                    """);
                table.HasCheckConstraint("CK_RaidActions_Posting", """
                    "PointCost" > 0 AND "Id" <> '00000000-0000-0000-0000-000000000000'
                    AND "RequestId" <> '00000000-0000-0000-0000-000000000000'
                    AND "LedgerEntryId" <> '00000000-0000-0000-0000-000000000000'
                    AND trim("Kind") <> ''
                    """);
                table.HasCheckConstraint("CK_RaidActions_Inspiration", """
                    "InspirationStacks" IS NULL OR ("Kind" = 'attack' AND "InspirationStacks" >= 0)
                    """);
            });
            action.Property(x => x.Id).ValueGeneratedNever();
            action.Property(x => x.Kind).HasMaxLength(16);
            action.HasOne<RaidRunParticipant>().WithMany()
                .HasForeignKey(x => new { x.RaidRunId, x.AccountId }).OnDelete(DeleteBehavior.Restrict);
            action.HasOne<RaidRunParticipant>().WithMany()
                .HasForeignKey(x => new { x.RaidRunId, x.TargetAccountId }).OnDelete(DeleteBehavior.Restrict);
            action.HasIndex(x => new { x.RaidRunId, x.AccountId, x.RequestId }).IsUnique();
            action.HasIndex(x => new { x.RaidRunId, x.VersionAfter }).IsUnique();
            action.HasAlternateKey(x => new { x.RaidRunId, x.Id });

            // The ledger ID remains usable in the audit history after account erasure removes the posting.
            action.HasIndex(x => x.LedgerEntryId).IsUnique();
        });
    }
}
