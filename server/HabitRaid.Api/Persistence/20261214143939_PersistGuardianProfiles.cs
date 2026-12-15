using System;
using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class PersistGuardianProfiles : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.AddColumn<string>(
                name: "AssetKey",
                table: "RaidBossRules",
                type: "character varying(64)",
                maxLength: 64,
                nullable: false,
                defaultValue: "habits-guardian");

            migrationBuilder.AddColumn<int>(
                name: "BalanceVersion",
                table: "RaidBossRules",
                type: "integer",
                nullable: false,
                defaultValue: 1);

            migrationBuilder.AddColumn<string>(
                name: "NightFormula",
                table: "RaidBossRules",
                type: "character varying(32)",
                maxLength: 32,
                nullable: false,
                defaultValue: "capped-linear-v1");

            migrationBuilder.CreateTable(
                name: "RaidBossDifficulties",
                columns: table => new
                {
                    RaidBossRuleId = table.Column<Guid>(type: "uuid", nullable: false),
                    Code = table.Column<string>(type: "character varying(16)", maxLength: 16, nullable: false),
                    BaseHpBonus = table.Column<int>(type: "integer", nullable: false),
                    HpPerExtraPlayer = table.Column<int>(type: "integer", nullable: false),
                    DefenseBonus = table.Column<int>(type: "integer", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_RaidBossDifficulties", x => new { x.RaidBossRuleId, x.Code });
                    table.CheckConstraint("CK_RaidBossDifficulties_Modifiers", "\"Code\" IN ('normal', 'hard') AND \"BaseHpBonus\" >= 0 AND \"HpPerExtraPlayer\" >= 0 AND \"DefenseBonus\" >= 0");
                    table.ForeignKey(
                        name: "FK_RaidBossDifficulties_RaidBossRules_RaidBossRuleId",
                        column: x => x.RaidBossRuleId,
                        principalTable: "RaidBossRules",
                        principalColumn: "Id",
                        onDelete: ReferentialAction.Restrict);
                });

            // Existing rules are immutable. Backfill via ADD COLUMN defaults, without firing UPDATE.
            migrationBuilder.Sql("""
                ALTER TABLE "RaidBossRules"
                    ALTER COLUMN "AssetKey" DROP DEFAULT,
                    ALTER COLUMN "BalanceVersion" DROP DEFAULT,
                    ALTER COLUMN "NightFormula" DROP DEFAULT;
                INSERT INTO "RaidBossDifficulties"
                    ("RaidBossRuleId", "Code", "BaseHpBonus", "HpPerExtraPlayer", "DefenseBonus")
                SELECT b."Id", d.* FROM "RaidBossRules" b
                CROSS JOIN (VALUES ('normal', 4, 8, 0), ('hard', 12, 12, 1)) d;
                CREATE TRIGGER immutable_boss_difficulty BEFORE UPDATE OR DELETE ON "RaidBossDifficulties"
                    FOR EACH ROW EXECUTE FUNCTION reject_raid_rule_edit();
                """);

            migrationBuilder.AddCheckConstraint(
                name: "CK_RaidTemplates_Guardian",
                table: "RaidTemplates",
                sql: " \"Code\" = 'habits-guardian' ");

            migrationBuilder.AddCheckConstraint(
                name: "CK_RaidBossRules_Profile",
                table: "RaidBossRules",
                sql: "trim(\"AssetKey\") <> '' AND \"NightFormula\" = 'capped-linear-v1' AND \"BalanceVersion\" = 1");
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropTable(
                name: "RaidBossDifficulties");

            migrationBuilder.DropCheckConstraint(
                name: "CK_RaidTemplates_Guardian",
                table: "RaidTemplates");

            migrationBuilder.DropCheckConstraint(
                name: "CK_RaidBossRules_Profile",
                table: "RaidBossRules");

            migrationBuilder.DropColumn(
                name: "AssetKey",
                table: "RaidBossRules");

            migrationBuilder.DropColumn(
                name: "BalanceVersion",
                table: "RaidBossRules");

            migrationBuilder.DropColumn(
                name: "NightFormula",
                table: "RaidBossRules");
        }
    }
}
