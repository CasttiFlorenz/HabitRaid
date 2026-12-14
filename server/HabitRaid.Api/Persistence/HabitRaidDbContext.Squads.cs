using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Modules.Squads.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Persistence;

public sealed partial class HabitRaidDbContext
{
    public DbSet<Squad> Squads => Set<Squad>();
    public DbSet<SquadMembership> SquadMemberships => Set<SquadMembership>();
    public DbSet<SquadInvitation> SquadInvitations => Set<SquadInvitation>();

    private static void ConfigureSquads(ModelBuilder model)
    {
        model.Entity<SquadCreationRequest>(request =>
        {
            request.ToTable("SquadCreationRequests");
            request.HasKey(value => new { value.AccountId, value.RequestId });
            request.Property(value => value.InputHash).HasMaxLength(64);
            request.HasOne<Account>().WithMany().HasForeignKey(value => value.AccountId)
                .OnDelete(DeleteBehavior.Cascade);
            request.HasOne<Squad>().WithMany().HasForeignKey(value => value.SquadId)
                .OnDelete(DeleteBehavior.Restrict);
        });

        model.Entity<SquadJoinRequest>(request =>
        {
            request.ToTable("SquadJoinRequests");
            request.HasKey(value => new { value.AccountId, value.RequestId });
            request.Property(value => value.CodeHash).HasMaxLength(64);
            request.HasOne<Account>().WithMany().HasForeignKey(value => value.AccountId)
                .OnDelete(DeleteBehavior.Cascade);
            request.HasOne<SquadMembership>().WithOne().HasForeignKey<SquadJoinRequest>(value => value.MembershipId)
                .OnDelete(DeleteBehavior.Restrict);
        });

        model.Entity<Squad>(squad =>
        {
            squad.ToTable("Squads", table =>
            {
                table.HasCheckConstraint("CK_Squads_Settings", """
                    "Name" = trim("Name") AND length("Name") BETWEEN 2 AND 30
                    AND length("Description") <= 300 AND "Visibility" IN ('public', 'private')
                    AND "MemberLimit" BETWEEN 2 AND 50 AND "Version" > 0
                    """);
                table.HasCheckConstraint("CK_Squads_Status", """
                    ("Status" = 'Active' AND "DisbandedAtUtc" IS NULL) OR
                    ("Status" = 'Disbanded' AND "DisbandedAtUtc" IS NOT NULL AND "DisbandedAtUtc" >= "CreatedAtUtc")
                    """);
            });
            squad.HasKey(s => s.Id);
            squad.Property(s => s.Id).ValueGeneratedNever();
            squad.Property(s => s.Name).HasMaxLength(30);
            squad.Property(s => s.Description).HasMaxLength(300);
            squad.Property(s => s.Visibility).HasMaxLength(16);
            squad.Property(s => s.Status).HasMaxLength(16);
            squad.Property(s => s.Version).IsConcurrencyToken();
        });

        model.Entity<SquadMembership>(member =>
        {
            member.ToTable("SquadMemberships", table =>
            {
                table.HasCheckConstraint("CK_SquadMemberships_Role", """ "Role" IN ('Leader','Member') """);
                table.HasCheckConstraint("CK_SquadMemberships_Lifetime", """
                    ("EndedAtUtc" IS NULL AND "EndReason" IS NULL AND "AccountId" IS NOT NULL) OR
                    ("EndedAtUtc" IS NOT NULL AND "EndedAtUtc" >= "JoinedAtUtc" AND "EndReason" IS NOT NULL
                     AND "EndReason" IN ('Left','Removed','Disbanded','AccountDeleted'))
                    """);
            });
            member.HasKey(m => m.Id);
            member.Property(m => m.Id).ValueGeneratedNever();
            member.Property(m => m.Role).HasMaxLength(16);
            member.Property(m => m.EndReason).HasMaxLength(24);
            member.HasOne<Squad>().WithMany().HasForeignKey(m => m.SquadId).OnDelete(DeleteBehavior.Restrict);
            member.HasOne<Account>().WithMany().HasForeignKey(m => m.AccountId).OnDelete(DeleteBehavior.SetNull);
            member.HasIndex(m => new { m.SquadId, m.AccountId }).IsUnique()
                .HasFilter(""" "EndedAtUtc" IS NULL """);
            member.HasIndex(m => m.SquadId).HasDatabaseName("IX_SquadMemberships_OneLeader").IsUnique()
                .HasFilter(""" "EndedAtUtc" IS NULL AND "Role" = 'Leader' """);
            member.HasIndex(m => new { m.SquadId, m.JoinedAtUtc, m.Id });
            member.HasIndex(m => new { m.AccountId, m.EndedAtUtc });
        });

        model.Entity<SquadInvitation>(invite =>
        {
            invite.ToTable("SquadInvitations");
            invite.HasKey(i => i.Id);
            invite.Property(i => i.Id).ValueGeneratedNever();
            invite.Property(i => i.CodeHash).HasMaxLength(64);
            invite.HasIndex(i => i.CodeHash).IsUnique();
            invite.HasIndex(i => new { i.SquadId, i.RequestId }).IsUnique();
            invite.HasOne<Account>().WithMany().HasForeignKey(i => i.CreatedByAccountId)
                .OnDelete(DeleteBehavior.SetNull);
            invite.HasOne<Squad>().WithMany().HasForeignKey(i => i.SquadId).OnDelete(DeleteBehavior.Restrict);
        });
    }
}
