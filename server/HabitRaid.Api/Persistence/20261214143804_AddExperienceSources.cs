using System;
using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

#pragma warning disable CA1814 // Prefer jagged arrays over multidimensional

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class AddExperienceSources : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.CreateTable(
                name: "ExperienceRuleSets",
                columns: table => new
                {
                    Version = table.Column<int>(type: "integer", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_ExperienceRuleSets", x => x.Version);
                    table.CheckConstraint("CK_ExperienceRuleSets_Version", " \"Version\" > 0 ");
                });

            migrationBuilder.CreateTable(
                name: "ExperienceEntries",
                columns: table => new
                {
                    AccountId = table.Column<Guid>(type: "uuid", nullable: false),
                    SourceId = table.Column<Guid>(type: "uuid", nullable: false),
                    Amount = table.Column<long>(type: "bigint", nullable: false),
                    RuleVersion = table.Column<int>(type: "integer", nullable: false),
                    PostedAtUtc = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_ExperienceEntries", x => new { x.AccountId, x.SourceId });
                    table.CheckConstraint("CK_ExperienceEntries_Posting", "\"Amount\" > 0 AND \"SourceId\" <> '00000000-0000-0000-0000-000000000000'");
                    table.ForeignKey(
                        name: "FK_ExperienceEntries_ExperienceRuleSets_RuleVersion",
                        column: x => x.RuleVersion,
                        principalTable: "ExperienceRuleSets",
                        principalColumn: "Version",
                        onDelete: ReferentialAction.Restrict);
                    table.ForeignKey(
                        name: "FK_ExperienceEntries_UserProgresses_AccountId",
                        column: x => x.AccountId,
                        principalTable: "UserProgresses",
                        principalColumn: "AccountId",
                        onDelete: ReferentialAction.Cascade);
                });

            migrationBuilder.CreateTable(
                name: "LevelThresholds",
                columns: table => new
                {
                    RuleVersion = table.Column<int>(type: "integer", nullable: false),
                    Level = table.Column<int>(type: "integer", nullable: false),
                    MinimumExperience = table.Column<long>(type: "bigint", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_LevelThresholds", x => new { x.RuleVersion, x.Level });
                    table.CheckConstraint("CK_LevelThresholds_Range", "(\"Level\" = 1 AND \"MinimumExperience\" = 0) OR (\"Level\" > 1 AND \"MinimumExperience\" > 0)");
                    table.ForeignKey(
                        name: "FK_LevelThresholds_ExperienceRuleSets_RuleVersion",
                        column: x => x.RuleVersion,
                        principalTable: "ExperienceRuleSets",
                        principalColumn: "Version",
                        onDelete: ReferentialAction.Restrict);
                });

            migrationBuilder.InsertData(
                table: "ExperienceRuleSets",
                column: "Version",
                value: 1);

            migrationBuilder.InsertData(
                table: "LevelThresholds",
                columns: new[] { "Level", "RuleVersion", "MinimumExperience" },
                values: new object[,]
                {
                    { 1, 1, 0L },
                    { 2, 1, 10L },
                    { 3, 1, 30L },
                    { 4, 1, 60L },
                    { 5, 1, 100L }
                });

            migrationBuilder.CreateIndex(
                name: "IX_ExperienceEntries_RuleVersion",
                table: "ExperienceEntries",
                column: "RuleVersion");

            migrationBuilder.CreateIndex(
                name: "IX_LevelThresholds_RuleVersion_MinimumExperience",
                table: "LevelThresholds",
                columns: new[] { "RuleVersion", "MinimumExperience" },
                unique: true);
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropTable(
                name: "ExperienceEntries");

            migrationBuilder.DropTable(
                name: "LevelThresholds");

            migrationBuilder.DropTable(
                name: "ExperienceRuleSets");
        }
    }
}
