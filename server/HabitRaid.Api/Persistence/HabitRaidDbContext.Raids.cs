using HabitRaid.Api.Modules.Raids.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Persistence;

public sealed partial class HabitRaidDbContext
{
    internal DbSet<RaidChallenge> RaidChallenges => Set<RaidChallenge>();
    internal DbSet<RaidTemplate> RaidTemplates => Set<RaidTemplate>();
    internal DbSet<RaidBossRule> RaidBossRules => Set<RaidBossRule>();
    internal DbSet<RaidBossDifficulty> RaidBossDifficulties => Set<RaidBossDifficulty>();
    internal DbSet<RaidRuleVersion> RaidRuleVersions => Set<RaidRuleVersion>();

    private static void ConfigureRaids(ModelBuilder model)
    {
        model.Entity<RaidChallenge>(challenge =>
        {
            challenge.HasKey(c => new { c.Version, c.Difficulty });
            challenge.ToTable("RaidChallenges", t => t.HasCheckConstraint("CK_RaidChallenges_Settings", """
                "Version" >= 2 AND "Difficulty" IN ('normal','hard') AND "NightDamage" > 0
                AND "ExperiencePercent" > 0 AND "InspirationPercent" >= 0 AND "MaxStacks" >= 0
                """));
            challenge.HasData(new RaidChallenge(2, "normal", 3, 100, 10, 5),
                new RaidChallenge(2, "hard", 8, 200, 10, 5));
        });
        ConfigureRaidPreparation(model);
        ConfigureSettlements(model);
        var templateId = Guid.Parse("98da0fa9-22bf-47fe-8b73-735b3165dd31");
        var bossId = Guid.Parse("88a9cbb7-51ff-4c93-9411-ac3603d92d25");
        model.Entity<RaidTemplate>(e =>
        {
            e.ToTable("RaidTemplates", t =>
            {
                t.HasCheckConstraint("CK_RaidTemplates_Identity", """trim("Code") <> '' AND trim("Name") <> ''""");
                t.HasCheckConstraint("CK_RaidTemplates_Guardian", """ "Code" = 'habits-guardian' """);
            });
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
            e.ToTable("RaidBossRules", t =>
            {
                t.HasCheckConstraint("CK_RaidBossRules_Stats", """
                    "MaxHp" > 0 AND "Defense" >= 0 AND "DamagePerMiss" > 0 AND "NightDamageCap" > 0
                    """);
                t.HasCheckConstraint("CK_RaidBossRules_Profile", """
                    trim("AssetKey") <> '' AND "NightFormula" = 'capped-linear-v1' AND "BalanceVersion" = 1
                    """);
            });
            e.Property(x => x.AssetKey).HasMaxLength(64);
            e.Property(x => x.NightFormula).HasMaxLength(32);
            e.HasData(RaidBalance.InitialBoss(bossId));
        });
        model.Entity<RaidBossDifficulty>(e =>
        {
            e.ToTable("RaidBossDifficulties", t => t.HasCheckConstraint("CK_RaidBossDifficulties_Modifiers", """
                "Code" IN ('normal', 'hard') AND "BaseHpBonus" >= 0 AND "HpPerExtraPlayer" >= 0 AND "DefenseBonus" >= 0
                """));
            e.HasKey(x => new { x.RaidBossRuleId, x.Code });
            e.Property(x => x.Code).HasMaxLength(16);
            e.HasOne<RaidBossRule>().WithMany(x => x.Difficulties).HasForeignKey(x => x.RaidBossRuleId)
                .OnDelete(DeleteBehavior.Restrict);
            e.HasData(RaidBalance.InitialDifficulties(bossId));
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
