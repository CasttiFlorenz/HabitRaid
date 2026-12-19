using HabitRaid.Api.Modules.Rewards.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Persistence;

public sealed partial class HabitRaidDbContext
{
    internal DbSet<ExperienceRuleSet> ExperienceRuleSets => Set<ExperienceRuleSet>();
    internal DbSet<LevelThreshold> LevelThresholds => Set<LevelThreshold>();
    internal DbSet<ExperienceEntry> ExperienceEntries => Set<ExperienceEntry>();

    internal Task<LevelThreshold[]> ReadThresholdsAsync(int version, CancellationToken ct) =>
        LevelThresholds.AsNoTracking().Where(t => t.RuleVersion == version).OrderBy(t => t.Level).ToArrayAsync(ct);

    private static void ConfigureExperience(ModelBuilder model)
    {
        model.Entity<ExperienceRuleSet>(e =>
        {
            e.ToTable("ExperienceRuleSets", t => t.HasCheckConstraint("CK_ExperienceRuleSets_Version",
                """ "Version" > 0 """));
            e.HasKey(x => x.Version);
            e.Property(x => x.Version).ValueGeneratedNever();
            e.HasData(new ExperienceRuleSet { Version = 1 });
        });
        model.Entity<LevelThreshold>(e =>
        {
            e.ToTable("LevelThresholds", t => t.HasCheckConstraint("CK_LevelThresholds_Range", """
                ("Level" = 1 AND "MinimumExperience" = 0) OR ("Level" > 1 AND "MinimumExperience" > 0)
                """));
            e.HasKey(x => new { x.RuleVersion, x.Level });
            e.HasIndex(x => new { x.RuleVersion, x.MinimumExperience }).IsUnique();
            e.HasOne<ExperienceRuleSet>().WithMany().HasForeignKey(x => x.RuleVersion).OnDelete(DeleteBehavior.Restrict);
            // Demonstration curve. Publish a new version to change the thresholds.
            e.HasData(new long[] { 0, 10, 30, 60, 100 }.Select((minimum, index) =>
                new LevelThreshold { RuleVersion = 1, Level = index + 1, MinimumExperience = minimum }));
        });
        model.Entity<ExperienceEntry>(e =>
        {
            e.ToTable("ExperienceEntries", t =>
            {
                t.HasCheckConstraint("CK_ExperienceEntries_Posting", """
                    "Amount" > 0 AND "SourceId" <> '00000000-0000-0000-0000-000000000000'
                    """);
                t.HasCheckConstraint("CK_ExperienceEntries_ProgressSnapshot", """
                    ("ExperienceBefore" IS NULL AND "LevelBefore" IS NULL AND "LevelAfter" IS NULL)
                    OR ("ExperienceBefore" IS NOT NULL AND "LevelBefore" IS NOT NULL AND "LevelAfter" IS NOT NULL
                        AND "ExperienceBefore" >= 0 AND "LevelBefore" >= 1 AND "LevelAfter" >= "LevelBefore"
                        AND "ExperienceBefore" <= 9223372036854775807 - "Amount")
                    """);
            });
            e.HasKey(x => new { x.AccountId, x.SourceId });
            e.HasOne<UserProgress>().WithMany().HasForeignKey(x => x.AccountId).OnDelete(DeleteBehavior.Cascade);
            e.HasOne<ExperienceRuleSet>().WithMany().HasForeignKey(x => x.RuleVersion).OnDelete(DeleteBehavior.Restrict);
        });
    }
}
