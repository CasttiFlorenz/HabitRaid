using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Squads.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Persistence;

public sealed partial class HabitRaidDbContext
{
    internal DbSet<RaidPreparation> RaidPreparations => Set<RaidPreparation>();
    internal DbSet<RaidPreparationVersion> RaidPreparationVersions => Set<RaidPreparationVersion>();
    internal DbSet<RaidPreparationMember> RaidPreparationMembers => Set<RaidPreparationMember>();
    internal DbSet<RaidRun> RaidRuns => Set<RaidRun>();

    private static void ConfigureRaidPreparation(ModelBuilder model)
    {
        model.Entity<RaidPreparation>(e =>
        {
            e.ToTable("RaidPreparations", t => t.HasCheckConstraint("CK_RaidPreparations_Version",
                """ "CurrentVersion" > 0 """));
            e.Property(x => x.CurrentVersion).IsConcurrencyToken();
            e.Property(x => x.IsClosed).IsConcurrencyToken();
            e.HasIndex(x => x.SquadId).IsUnique().HasFilter(""" NOT "IsClosed" """);
            e.HasOne<Squad>().WithMany().HasForeignKey(x => x.SquadId).OnDelete(DeleteBehavior.Restrict);
        });
        model.Entity<RaidPreparationVersion>(e =>
        {
            e.ToTable("RaidPreparationVersions", t =>
            {
                t.HasCheckConstraint("CK_RaidPreparationVersions_History", """
                    ("Version" = 1 AND "PreviousVersion" IS NULL)
                    OR ("Version" > 1 AND "PreviousVersion" IS NOT NULL AND "PreviousVersion" = "Version" - 1)
                    """);
                t.HasCheckConstraint("CK_RaidPreparationVersions_Settings", """
                    "DurationMinutes" > 0 AND trim("Difficulty") <> ''
                    """);
            });
            e.HasKey(x => new { x.RaidPreparationId, x.Version });
            e.HasOne<RaidPreparation>().WithMany().HasForeignKey(x => x.RaidPreparationId)
                .OnDelete(DeleteBehavior.Restrict);
            e.HasOne<RaidPreparationVersion>().WithMany().HasForeignKey(x => new { x.RaidPreparationId, x.PreviousVersion })
                .OnDelete(DeleteBehavior.Restrict);
            e.HasOne<RaidRuleVersion>().WithMany().HasForeignKey(x => x.RaidRuleVersionId)
                .OnDelete(DeleteBehavior.Restrict);
        });
        model.Entity<RaidPreparationMember>(e =>
        {
            e.ToTable("RaidPreparationMembers", t => t.HasCheckConstraint("CK_RaidPreparationMembers_Confirmation",
                """ ("Participating" IS NULL) = ("ConfirmedAt" IS NULL) """));
            e.HasKey(x => new { x.RaidPreparationId, x.Version, x.AccountId });
            e.HasIndex(x => new { x.RaidPreparationId, x.Version, x.MembershipId }).IsUnique();
            e.HasOne<RaidPreparationVersion>().WithMany().HasForeignKey(x => new { x.RaidPreparationId, x.Version })
                .OnDelete(DeleteBehavior.Restrict);
            e.HasOne<SquadMembership>().WithMany().HasForeignKey(x => x.MembershipId).OnDelete(DeleteBehavior.Restrict);
        });
        model.Entity<RaidRun>(e =>
        {
            e.ToTable("RaidRuns", t => t.HasCheckConstraint("CK_RaidRuns_InitialState",
                """ "EndsAt" > "StartedAt" AND "BossHp" >= 0 """));
            e.HasIndex(x => x.RaidPreparationId).IsUnique();
            e.HasOne<RaidPreparationVersion>().WithMany()
                .HasForeignKey(x => new { x.RaidPreparationId, x.PreparationVersion }).OnDelete(DeleteBehavior.Restrict);
            e.Property(x => x.Status).HasMaxLength(16);
            e.ComplexProperty(x => x.Rules, rule => rule.ToJson());
        });
        model.Entity<RaidRunParticipant>(e =>
        {
            e.ToTable("RaidRunParticipants", t => t.HasCheckConstraint("CK_RaidRunParticipants_Contribution",
                """ "Contribution" >= 0 """));
            e.HasKey(x => new { x.RaidRunId, x.AccountId });
            e.HasIndex(x => new { x.RaidRunId, x.MembershipId }).IsUnique();
            e.HasOne<RaidRun>().WithMany(x => x.Participants).HasForeignKey(x => x.RaidRunId)
                .OnDelete(DeleteBehavior.Restrict);
        });
    }
}
