using HabitRaid.Api.Modules.CheckIns.Domain;
using HabitRaid.Api.Modules.Habits.Domain;
using HabitRaid.Api.Modules.Identity.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Persistence;

public sealed partial class HabitRaidDbContext
{
    internal DbSet<ReviewSubmission> ReviewSubmissions => Set<ReviewSubmission>();
    internal DbSet<ReviewInvitation> ReviewInvitations => Set<ReviewInvitation>();
    internal DbSet<EvidenceImage> EvidenceImages => Set<EvidenceImage>();

    private void ConfigureReviews(ModelBuilder model)
    {
        model.Entity<ReviewSubmission>(submission =>
        {
            submission.ToTable("ReviewSubmissions", table =>
            {
                if (!Database.IsNpgsql())
                {
                    table.HasCheckConstraint("CK_ReviewSubmissions_Week", """
                        strftime('%w', "WeekStart") = '1' AND "EndExclusive" = date("WeekStart", '+7 days')
                        AND date("SubmittedAt", '+8 hours') >= "WeekStart"
                        AND date("SubmittedAt", '+8 hours') < "EndExclusive"
                        """);
                    table.HasCheckConstraint("CK_ReviewSubmissions_Status", """
                        "Status" IN ('Pending','Approved','Rejected','Expired','Invalidated')
                        AND ("Status" = 'Approved') = ("ApprovedAt" IS NOT NULL)
                        AND ("ApprovedAt" IS NULL OR (julianday("ApprovedAt") >= julianday("SubmittedAt")
                            AND date("ApprovedAt", '+8 hours') < "EndExclusive"))
                        """);
                    return;
                }
                table.HasCheckConstraint("CK_ReviewSubmissions_Week", """
                    EXTRACT(ISODOW FROM "WeekStart") = 1 AND "EndExclusive" = "WeekStart" + 7
                    AND ("SubmittedAt" AT TIME ZONE 'Asia/Shanghai')::date >= "WeekStart"
                    AND ("SubmittedAt" AT TIME ZONE 'Asia/Shanghai')::date < "EndExclusive"
                    """);
                table.HasCheckConstraint("CK_ReviewSubmissions_Status", """
                    "Status" IN ('Pending','Approved','Rejected','Expired','Invalidated')
                    AND ("Status" = 'Approved') = ("ApprovedAt" IS NOT NULL)
                    AND ("ApprovedAt" IS NULL OR ("ApprovedAt" >= "SubmittedAt"
                        AND ("ApprovedAt" AT TIME ZONE 'Asia/Shanghai')::date < "EndExclusive"))
                    """);
            });
            // API limits grapheme clusters. One visible character can contain several code points.
            submission.Property(s => s.Status).HasConversion<string>().HasMaxLength(16);
            submission.HasAlternateKey(s => new { s.Id, s.AccountId });
            submission.HasIndex(s => new { s.AccountId, s.RequestId }).IsUnique();
            submission.HasIndex(s => new { s.AccountId, s.WeekStart, s.SubmittedAt });
            submission.HasOne<Habit>().WithMany().HasForeignKey(s => new { s.HabitId, s.AccountId })
                .HasPrincipalKey(h => new { h.Id, h.AccountId }).OnDelete(DeleteBehavior.Cascade);
            submission.HasOne<CheckInPlan>().WithMany().HasForeignKey(s => new { s.HabitId, s.PlanVersion })
                .HasPrincipalKey(p => new { p.HabitId, p.Version }).OnDelete(DeleteBehavior.Cascade);
        });
        // Keep the original membership identifiers even after a member leaves or rejoins.
        model.Entity<ReviewInvitation>(invitation =>
        {
            invitation.HasKey(i => new { i.SubmissionId, i.ReviewerId });
            invitation.HasIndex(i => new { i.ReviewerId, i.SubmissionId });
            invitation.HasOne<ReviewSubmission>().WithMany(s => s.Reviewers).HasForeignKey(i => i.SubmissionId);
            invitation.Property(i => i.Vote).HasConversion<string>().HasMaxLength(12);
            invitation.ToTable("ReviewInvitations", table => table.HasCheckConstraint("CK_ReviewInvitations_Vote",
                """ ("Vote" IS NULL) = ("DecidedAt" IS NULL) AND "Vote" IN ('Approve','Reject') """));
        });
        model.Entity<EvidenceImage>(image =>
        {
            image.Property(i => i.ContentType).HasMaxLength(32);
            image.HasOne<Account>().WithMany().HasForeignKey(i => i.AccountId).OnDelete(DeleteBehavior.Cascade);
            image.HasOne<ReviewSubmission>().WithMany().HasForeignKey(i => new { i.SubmissionId, i.AccountId })
                .HasPrincipalKey(s => new { s.Id, s.AccountId }).OnDelete(DeleteBehavior.Cascade);
            image.HasIndex(i => new { i.SubmissionId, i.Position }).IsUnique();
            image.HasIndex(i => i.ExpiresAt).HasFilter(""" "SubmissionId" IS NULL """);
            image.ToTable("EvidenceImages", table => table.HasCheckConstraint("CK_EvidenceImages_Position",
                """ ("SubmissionId" IS NULL) = ("Position" IS NULL) AND "Position" BETWEEN 0 AND 4 """));
        });
    }
}
