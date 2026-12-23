using HabitRaid.Api.Modules.Raids.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Persistence;

public sealed partial class HabitRaidDbContext
{
    internal DbSet<RaidNight> RaidNights => Set<RaidNight>();
    internal DbSet<RaidNightResult> RaidNightResults => Set<RaidNightResult>();

    private static void ConfigureRaidNights(ModelBuilder model)
    {
        model.Entity<RaidNight>(night =>
        {
            night.HasKey(n => new { n.RaidRunId, n.BusinessDate });
            night.HasOne<RaidRun>().WithMany().HasForeignKey(n => n.RaidRunId).OnDelete(DeleteBehavior.Restrict);
        });
        model.Entity<RaidNightResult>(result =>
        {
            result.HasKey(r => new { r.RaidRunId, r.BusinessDate, r.AccountId });
            result.HasOne<RaidNight>().WithMany(n => n.Results)
                .HasForeignKey(r => new { r.RaidRunId, r.BusinessDate }).OnDelete(DeleteBehavior.Restrict);
            result.HasOne<RaidCharacter>().WithMany()
                .HasForeignKey(r => new { r.RaidRunId, r.AccountId }).OnDelete(DeleteBehavior.Restrict);
            result.ToTable("RaidNightResults", t =>
            {
                t.HasCheckConstraint("CK_RaidNightResults_Attendance", """
                    "RuleVersion" > 0 AND "Missed" >= 0 AND "WeeklyExempt" >= 0
                    AND ("ChallengeVersion" IS NOT NULL OR "Missed" > 0 OR "RawDamage" = 0)
                    """);
                t.HasCheckConstraint("CK_RaidNightResults_Damage", """
                    "Mitigated" BETWEEN 0 AND "RawDamage" AND "HpBefore" >= 0
                    AND "HpAfter" = CASE WHEN "RawDamage" - "Mitigated" >= "HpBefore" THEN 0 ELSE "HpBefore" - ("RawDamage" - "Mitigated") END
                    """);
            });
        });
    }
}
