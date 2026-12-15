using HabitRaid.Api.Modules.CheckIns.Domain;
using HabitRaid.Api.Modules.Identity.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Persistence;

public sealed partial class HabitRaidDbContext
{
    internal DbSet<HabitTargetRevision> HabitTargetRevisions => Set<HabitTargetRevision>();
    internal DbSet<RaidDayTargets> RaidDayTargets => Set<RaidDayTargets>();

    private static void ConfigureRaidTargets(ModelBuilder model)
    {
        model.Entity<HabitTargetRevision>(e =>
        {
            e.ToTable("HabitTargetRevisions", t => t.HasCheckConstraint("CK_HabitTargetRevisions_Target", """
                ("PlanVersion" IS NULL) = ("WeeklyTargetDays" IS NULL)
                AND "PlanVersion" > 0 AND "WeeklyTargetDays" BETWEEN 1 AND 7
                """));
            e.HasKey(x => x.Id);
            e.HasIndex(x => new { x.AccountId, x.HabitId, x.EffectiveAtUtc, x.Id });
            e.HasOne<Account>().WithMany().HasForeignKey(x => x.AccountId).OnDelete(DeleteBehavior.Cascade);
        });
        model.Entity<RaidDayTargets>(e =>
        {
            e.ToTable("RaidDayTargets");
            e.HasKey(x => new { x.AccountId, x.StartedAtUtc, x.BusinessDate });
            e.Property(x => x.Targets).HasColumnType("jsonb");
            e.HasOne<Account>().WithMany().HasForeignKey(x => x.AccountId).OnDelete(DeleteBehavior.Cascade);
        });
    }
}
