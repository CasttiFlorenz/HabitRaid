using HabitRaid.Api.Modules.Raids.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Persistence;

public sealed partial class HabitRaidDbContext
{
    internal DbSet<PlayerGrowth> PlayerGrowthProfiles => Set<PlayerGrowth>();
    internal DbSet<RaidCharacter> RaidCharacters => Set<RaidCharacter>();

    private static void ConfigureCharacters(ModelBuilder model)
    {
        model.Entity<PlayerGrowth>(e =>
        {
            e.ToTable("PlayerGrowthProfiles", t => t.HasCheckConstraint("CK_PlayerGrowthProfiles_Range", """
                "Version" > 0 AND "BaseHp" > 0 AND "BaseAttack" > 0 AND "BaseDefense" >= 0
                AND "HpPerLevel" >= 0 AND "AttackPerLevel" >= 0 AND "DefensePerLevels" > 0
                AND "RescuesPerPlayer" >= 0
                """));
            e.HasKey(x => x.Version);
            e.Property(x => x.Version).ValueGeneratedNever();
            e.HasAlternateKey(x => new { x.Version, x.RescuesPerPlayer });
            e.HasData(RaidBalance.InitialGrowth);
        });
        model.Entity<RaidCharacter>(e =>
        {
            e.ToTable("RaidCharacters", t =>
            {
                t.HasCheckConstraint("CK_RaidCharacters_Health", """
                    "MaxHp" > 0 AND "CurrentHp" BETWEEN 0 AND "MaxHp" AND "Alive" = ("CurrentHp" > 0)
                    """);
                t.HasCheckConstraint("CK_RaidCharacters_Stats", """
                    trim("DisplayName") <> '' AND "Level" > 0 AND "Attack" > 0 AND "Defense" >= 0
                    AND "RescuesUsed" BETWEEN 0 AND "RescueLimit"
                    """);
            });
            e.HasKey(x => new { x.RaidRunId, x.AccountId });
            e.HasOne<RaidRunParticipant>().WithOne().HasForeignKey<RaidCharacter>(x => new { x.RaidRunId, x.AccountId })
                .OnDelete(DeleteBehavior.Restrict);
            e.HasOne<PlayerGrowth>().WithMany().HasForeignKey(x => new { x.GrowthVersion, x.RescueLimit })
                .HasPrincipalKey(x => new { x.Version, x.RescuesPerPlayer }).OnDelete(DeleteBehavior.Restrict);
        });
    }
}
