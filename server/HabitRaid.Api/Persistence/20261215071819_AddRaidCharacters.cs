using System;
using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class AddRaidCharacters : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.CreateTable(
                name: "PlayerGrowthProfiles",
                columns: table => new
                {
                    Version = table.Column<int>(type: "integer", nullable: false),
                    BaseHp = table.Column<int>(type: "integer", nullable: false),
                    BaseAttack = table.Column<int>(type: "integer", nullable: false),
                    BaseDefense = table.Column<int>(type: "integer", nullable: false),
                    HpPerLevel = table.Column<int>(type: "integer", nullable: false),
                    AttackPerLevel = table.Column<int>(type: "integer", nullable: false),
                    DefensePerLevels = table.Column<int>(type: "integer", nullable: false),
                    RescuesPerPlayer = table.Column<int>(type: "integer", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_PlayerGrowthProfiles", x => x.Version);
                    table.UniqueConstraint("AK_PlayerGrowthProfiles_Version_RescuesPerPlayer", x => new { x.Version, x.RescuesPerPlayer });
                    table.CheckConstraint("CK_PlayerGrowthProfiles_Range", "\"Version\" > 0 AND \"BaseHp\" > 0 AND \"BaseAttack\" > 0 AND \"BaseDefense\" >= 0\nAND \"HpPerLevel\" >= 0 AND \"AttackPerLevel\" >= 0 AND \"DefensePerLevels\" > 0\nAND \"RescuesPerPlayer\" >= 0");
                });

            migrationBuilder.CreateTable(
                name: "RaidCharacters",
                columns: table => new
                {
                    RaidRunId = table.Column<Guid>(type: "uuid", nullable: false),
                    AccountId = table.Column<Guid>(type: "uuid", nullable: false),
                    DisplayName = table.Column<string>(type: "text", nullable: false),
                    GrowthVersion = table.Column<int>(type: "integer", nullable: false),
                    Level = table.Column<int>(type: "integer", nullable: false),
                    MaxHp = table.Column<int>(type: "integer", nullable: false),
                    CurrentHp = table.Column<int>(type: "integer", nullable: false),
                    Attack = table.Column<int>(type: "integer", nullable: false),
                    Defense = table.Column<int>(type: "integer", nullable: false),
                    Alive = table.Column<bool>(type: "boolean", nullable: false),
                    RescuesUsed = table.Column<int>(type: "integer", nullable: false),
                    RescueLimit = table.Column<int>(type: "integer", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_RaidCharacters", x => new { x.RaidRunId, x.AccountId });
                    table.CheckConstraint("CK_RaidCharacters_Health", "\"MaxHp\" > 0 AND \"CurrentHp\" BETWEEN 0 AND \"MaxHp\" AND \"Alive\" = (\"CurrentHp\" > 0)");
                    table.CheckConstraint("CK_RaidCharacters_Stats", "trim(\"DisplayName\") <> '' AND \"Level\" > 0 AND \"Attack\" > 0 AND \"Defense\" >= 0\nAND \"RescuesUsed\" BETWEEN 0 AND \"RescueLimit\"");
                    table.ForeignKey(
                        name: "FK_RaidCharacters_PlayerGrowthProfiles_GrowthVersion_RescueLim~",
                        columns: x => new { x.GrowthVersion, x.RescueLimit },
                        principalTable: "PlayerGrowthProfiles",
                        principalColumns: new[] { "Version", "RescuesPerPlayer" },
                        onDelete: ReferentialAction.Restrict);
                    table.ForeignKey(
                        name: "FK_RaidCharacters_RaidRunParticipants_RaidRunId_AccountId",
                        columns: x => new { x.RaidRunId, x.AccountId },
                        principalTable: "RaidRunParticipants",
                        principalColumns: new[] { "RaidRunId", "AccountId" },
                        onDelete: ReferentialAction.Restrict);
                });

            migrationBuilder.InsertData(
                table: "PlayerGrowthProfiles",
                columns: new[] { "Version", "AttackPerLevel", "BaseAttack", "BaseDefense", "BaseHp", "DefensePerLevels", "HpPerLevel", "RescuesPerPlayer" },
                values: new object[] { 1, 1, 6, 4, 16, 3, 2, 1 });

            migrationBuilder.CreateIndex(
                name: "IX_RaidCharacters_GrowthVersion_RescueLimit",
                table: "RaidCharacters",
                columns: new[] { "GrowthVersion", "RescueLimit" });
            migrationBuilder.Sql("""
                -- Before characters existed there was no player combat state to restore.
                -- Initialize existing rosters with the best available upgrade-time profile.
                WITH roster AS (
                    SELECT p."RaidRunId", p."AccountId", coalesce(a."Nickname", '冒险者') AS nickname,
                        coalesce(u."Level", 1) AS lvl
                    FROM "RaidRunParticipants" p
                    LEFT JOIN "Accounts" a ON a."Id" = p."AccountId"
                    LEFT JOIN "UserProgresses" u ON u."AccountId" = p."AccountId"
                )
                INSERT INTO "RaidCharacters"
                    ("RaidRunId","AccountId","DisplayName","GrowthVersion","Level","MaxHp","CurrentHp",
                     "Attack","Defense","Alive","RescueLimit","RescuesUsed")
                SELECT r."RaidRunId", r."AccountId", r.nickname, g."Version", r.lvl,
                    g."BaseHp" + (r.lvl - 1) * g."HpPerLevel", g."BaseHp" + (r.lvl - 1) * g."HpPerLevel",
                    g."BaseAttack" + (r.lvl - 1) * g."AttackPerLevel",
                    g."BaseDefense" + (r.lvl - 1) / g."DefensePerLevels", true, g."RescuesPerPlayer", 0
                FROM roster r CROSS JOIN "PlayerGrowthProfiles" g WHERE g."Version" = 1;
                CREATE TRIGGER immutable_player_growth BEFORE UPDATE OR DELETE ON "PlayerGrowthProfiles"
                    FOR EACH ROW EXECUTE FUNCTION reject_raid_rule_edit();
                """);
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropTable(
                name: "RaidCharacters");

            migrationBuilder.DropTable(
                name: "PlayerGrowthProfiles");
        }
    }
}
