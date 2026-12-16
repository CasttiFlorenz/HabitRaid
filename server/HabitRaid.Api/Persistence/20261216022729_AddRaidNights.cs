using System;
using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class AddRaidNights : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.CreateTable(
                name: "RaidNights",
                columns: table => new
                {
                    RaidRunId = table.Column<Guid>(type: "uuid", nullable: false),
                    BusinessDate = table.Column<DateOnly>(type: "date", nullable: false),
                    RecordedAtUtc = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_RaidNights", x => new { x.RaidRunId, x.BusinessDate });
                    table.ForeignKey(
                        name: "FK_RaidNights_RaidRuns_RaidRunId",
                        column: x => x.RaidRunId,
                        principalTable: "RaidRuns",
                        principalColumn: "Id",
                        onDelete: ReferentialAction.Restrict);
                });

            migrationBuilder.CreateTable(
                name: "RaidNightResults",
                columns: table => new
                {
                    RaidRunId = table.Column<Guid>(type: "uuid", nullable: false),
                    BusinessDate = table.Column<DateOnly>(type: "date", nullable: false),
                    AccountId = table.Column<Guid>(type: "uuid", nullable: false),
                    RuleVersion = table.Column<int>(type: "integer", nullable: false),
                    Missed = table.Column<int>(type: "integer", nullable: false),
                    WeeklyExempt = table.Column<int>(type: "integer", nullable: false),
                    RawDamage = table.Column<int>(type: "integer", nullable: false),
                    Mitigated = table.Column<int>(type: "integer", nullable: false),
                    HpBefore = table.Column<int>(type: "integer", nullable: false),
                    HpAfter = table.Column<int>(type: "integer", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_RaidNightResults", x => new { x.RaidRunId, x.BusinessDate, x.AccountId });
                    table.CheckConstraint("CK_RaidNightResults_Attendance", "\"RuleVersion\" > 0 AND \"Missed\" >= 0 AND \"WeeklyExempt\" >= 0\nAND (\"Missed\" > 0 OR \"RawDamage\" = 0)");
                    table.CheckConstraint("CK_RaidNightResults_Damage", "\"Mitigated\" BETWEEN 0 AND \"RawDamage\" AND \"HpBefore\" >= 0\nAND \"HpAfter\" = CASE WHEN \"RawDamage\" - \"Mitigated\" >= \"HpBefore\" THEN 0 ELSE \"HpBefore\" - (\"RawDamage\" - \"Mitigated\") END");
                    table.ForeignKey(
                        name: "FK_RaidNightResults_RaidCharacters_RaidRunId_AccountId",
                        columns: x => new { x.RaidRunId, x.AccountId },
                        principalTable: "RaidCharacters",
                        principalColumns: new[] { "RaidRunId", "AccountId" },
                        onDelete: ReferentialAction.Restrict);
                    table.ForeignKey(
                        name: "FK_RaidNightResults_RaidNights_RaidRunId_BusinessDate",
                        columns: x => new { x.RaidRunId, x.BusinessDate },
                        principalTable: "RaidNights",
                        principalColumns: new[] { "RaidRunId", "BusinessDate" },
                        onDelete: ReferentialAction.Restrict);
                });

            migrationBuilder.CreateIndex(
                name: "IX_RaidNightResults_RaidRunId_AccountId",
                table: "RaidNightResults",
                columns: new[] { "RaidRunId", "AccountId" });
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropTable(
                name: "RaidNightResults");

            migrationBuilder.DropTable(
                name: "RaidNights");
        }
    }
}
