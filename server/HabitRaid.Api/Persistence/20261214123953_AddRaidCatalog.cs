using System;
using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class AddRaidCatalog : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.CreateTable(
                name: "RaidBossRules",
                columns: table => new
                {
                    Id = table.Column<Guid>(type: "uuid", nullable: false),
                    MaxHp = table.Column<int>(type: "integer", nullable: false),
                    Defense = table.Column<int>(type: "integer", nullable: false),
                    DamagePerMiss = table.Column<int>(type: "integer", nullable: false),
                    NightDamageCap = table.Column<int>(type: "integer", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_RaidBossRules", x => x.Id);
                    table.CheckConstraint("CK_RaidBossRules_Stats", "\"MaxHp\" > 0 AND \"Defense\" >= 0 AND \"DamagePerMiss\" > 0 AND \"NightDamageCap\" > 0");
                });

            migrationBuilder.CreateTable(
                name: "RaidTemplates",
                columns: table => new
                {
                    Id = table.Column<Guid>(type: "uuid", nullable: false),
                    Code = table.Column<string>(type: "character varying(64)", maxLength: 64, nullable: false),
                    Name = table.Column<string>(type: "character varying(80)", maxLength: 80, nullable: false),
                    Enabled = table.Column<bool>(type: "boolean", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_RaidTemplates", x => x.Id);
                    table.CheckConstraint("CK_RaidTemplates_Identity", "btrim(\"Code\") <> '' AND btrim(\"Name\") <> ''");
                });

            migrationBuilder.CreateTable(
                name: "RaidRuleVersions",
                columns: table => new
                {
                    Id = table.Column<Guid>(type: "uuid", nullable: false),
                    RaidTemplateId = table.Column<Guid>(type: "uuid", nullable: false),
                    RaidBossRuleId = table.Column<Guid>(type: "uuid", nullable: false),
                    Version = table.Column<int>(type: "integer", nullable: false),
                    DurationMinutes = table.Column<int>(type: "integer", nullable: false),
                    MinimumPlayers = table.Column<int>(type: "integer", nullable: false),
                    MinimumLevel = table.Column<int>(type: "integer", nullable: false),
                    AttackCost = table.Column<int>(type: "integer", nullable: false),
                    DefenseCost = table.Column<int>(type: "integer", nullable: false),
                    SupportCost = table.Column<int>(type: "integer", nullable: false),
                    RescueCost = table.Column<int>(type: "integer", nullable: false),
                    VictoryExperience = table.Column<int>(type: "integer", nullable: false),
                    VictoryItemId = table.Column<string>(type: "character varying(64)", maxLength: 64, nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_RaidRuleVersions", x => x.Id);
                    table.CheckConstraint("CK_RaidRuleVersions_Settings", "\"Version\" > 0 AND \"DurationMinutes\" > 0 AND \"MinimumPlayers\" >= 2 AND \"MinimumLevel\" >= 1\nAND \"AttackCost\" > 0 AND \"DefenseCost\" > 0 AND \"SupportCost\" > 0 AND \"RescueCost\" > 0\nAND \"VictoryExperience\" >= 0 AND btrim(\"VictoryItemId\") <> ''");
                    table.ForeignKey(
                        name: "FK_RaidRuleVersions_RaidBossRules_RaidBossRuleId",
                        column: x => x.RaidBossRuleId,
                        principalTable: "RaidBossRules",
                        principalColumn: "Id",
                        onDelete: ReferentialAction.Restrict);
                    table.ForeignKey(
                        name: "FK_RaidRuleVersions_RaidTemplates_RaidTemplateId",
                        column: x => x.RaidTemplateId,
                        principalTable: "RaidTemplates",
                        principalColumn: "Id",
                        onDelete: ReferentialAction.Restrict);
                });

            migrationBuilder.InsertData(
                table: "RaidBossRules",
                columns: new[] { "Id", "DamagePerMiss", "Defense", "MaxHp", "NightDamageCap" },
                values: new object[] { new Guid("88a9cbb7-51ff-4c93-9411-ac3603d92d25"), 2, 1, 12, 20 });

            migrationBuilder.InsertData(
                table: "RaidTemplates",
                columns: new[] { "Id", "Code", "Enabled", "Name" },
                values: new object[] { new Guid("98da0fa9-22bf-47fe-8b73-735b3165dd31"), "habits-guardian", true, "Habits守护者" });

            migrationBuilder.InsertData(
                table: "RaidRuleVersions",
                columns: new[] { "Id", "AttackCost", "DefenseCost", "DurationMinutes", "MinimumLevel", "MinimumPlayers", "RaidBossRuleId", "RaidTemplateId", "RescueCost", "SupportCost", "Version", "VictoryExperience", "VictoryItemId" },
                values: new object[] { new Guid("ca343007-c697-42a0-bb37-bac64f761705"), 1, 1, 1440, 1, 2, new Guid("88a9cbb7-51ff-4c93-9411-ac3603d92d25"), new Guid("98da0fa9-22bf-47fe-8b73-735b3165dd31"), 1, 1, 1, 10, "leaf" });

            migrationBuilder.CreateIndex(
                name: "IX_RaidRuleVersions_RaidBossRuleId",
                table: "RaidRuleVersions",
                column: "RaidBossRuleId");

            migrationBuilder.CreateIndex(
                name: "IX_RaidRuleVersions_RaidTemplateId_Version",
                table: "RaidRuleVersions",
                columns: new[] { "RaidTemplateId", "Version" },
                unique: true);

            migrationBuilder.CreateIndex(
                name: "IX_RaidTemplates_Code",
                table: "RaidTemplates",
                column: "Code",
                unique: true);

            migrationBuilder.Sql("""
                CREATE FUNCTION reject_raid_rule_edit() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    RAISE EXCEPTION 'Published raid rules are immutable. Insert a new version.'
                        USING ERRCODE = '23514';
                END $$;
                CREATE TRIGGER immutable_raid_rule BEFORE UPDATE OR DELETE ON "RaidRuleVersions"
                    FOR EACH ROW EXECUTE FUNCTION reject_raid_rule_edit();
                CREATE TRIGGER immutable_boss_rule BEFORE UPDATE OR DELETE ON "RaidBossRules"
                    FOR EACH ROW EXECUTE FUNCTION reject_raid_rule_edit();
                """);
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropTable(
                name: "RaidRuleVersions");

            migrationBuilder.DropTable(
                name: "RaidBossRules");

            migrationBuilder.DropTable(
                name: "RaidTemplates");
            migrationBuilder.Sql("DROP FUNCTION reject_raid_rule_edit();");
        }
    }
}
