using HabitRaid.Api.Modules.Raids.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Persistence;

public sealed partial class HabitRaidDbContext
{
    internal DbSet<RaidTemplate> RaidTemplates => Set<RaidTemplate>();
    internal DbSet<RaidBossRule> RaidBossRules => Set<RaidBossRule>();
    internal DbSet<RaidRuleVersion> RaidRuleVersions => Set<RaidRuleVersion>();

    private static void ConfigureRaids(ModelBuilder model)
    {
        ConfigureRaidPreparation(model);
        var templateId = Guid.Parse("98da0fa9-22bf-47fe-8b73-735b3165dd31");
        var bossId = Guid.Parse("88a9cbb7-51ff-4c93-9411-ac3603d92d25");
        model.Entity<RaidTemplate>(e =>
        {
            e.ToTable("RaidTemplates", t => t.HasCheckConstraint("CK_RaidTemplates_Identity",
                """trim("Code") <> '' AND trim("Name") <> ''"""));
            e.HasIndex(x => x.Code).IsUnique();
            e.Property(x => x.Code).HasMaxLength(64);
            e.Property(x => x.Name).HasMaxLength(80);
            e.HasData(new RaidTemplate
            {
                Id = templateId, Code = "habits-guardian", Name = "Habits守护者", Enabled = true
            });
        });
        model.Entity<RaidBossRule>(e =>
        {
            e.ToTable("RaidBossRules", t => t.HasCheckConstraint("CK_RaidBossRules_Stats",
                """
                "MaxHp" > 0 AND "Defense" >= 0 AND "DamagePerMiss" > 0 AND "NightDamageCap" > 0
                """));
            e.HasData(new RaidBossRule
            {
                Id = bossId, MaxHp = 12, Defense = 1, DamagePerMiss = 2, NightDamageCap = 20
            });
        });
        model.Entity<RaidRuleVersion>(e =>
        {
            e.ToTable("RaidRuleVersions", t => t.HasCheckConstraint("CK_RaidRuleVersions_Settings",
                """
                "Version" > 0 AND "DurationMinutes" > 0 AND "MinimumPlayers" >= 2 AND "MinimumLevel" >= 1
                AND "AttackCost" > 0 AND "DefenseCost" > 0 AND "SupportCost" > 0 AND "RescueCost" > 0
                AND "VictoryExperience" >= 0 AND trim("VictoryItemId") <> ''
                """));
            e.Property(x => x.VictoryItemId).HasMaxLength(64);
            e.HasIndex(x => new { x.RaidTemplateId, x.Version }).IsUnique();
            e.HasOne<RaidTemplate>().WithMany().HasForeignKey(x => x.RaidTemplateId).OnDelete(DeleteBehavior.Restrict);
            e.HasOne<RaidBossRule>().WithMany().HasForeignKey(x => x.RaidBossRuleId).OnDelete(DeleteBehavior.Restrict);
            e.HasData(new RaidRuleVersion
            {
                Id = Guid.Parse("ca343007-c697-42a0-bb37-bac64f761705"),
                RaidTemplateId = templateId, RaidBossRuleId = bossId, Version = 1,
                DurationMinutes = 1440, MinimumPlayers = 2, MinimumLevel = 1,
                AttackCost = 1, DefenseCost = 1, SupportCost = 1, RescueCost = 1,
                VictoryExperience = 10, VictoryItemId = "leaf"
            });
        });
    }
}
