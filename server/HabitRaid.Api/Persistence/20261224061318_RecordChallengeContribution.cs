using System;
using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class RecordChallengeContribution : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.AddColumn<int>(
                name: "ExperiencePercent",
                table: "RaidSettlements",
                type: "integer",
                nullable: true);

            migrationBuilder.AddColumn<int>(
                name: "InspirationStacks",
                table: "RaidActions",
                type: "integer",
                nullable: true);

            migrationBuilder.AddUniqueConstraint(
                name: "AK_RaidActions_RaidRunId_Id",
                table: "RaidActions",
                columns: new[] { "RaidRunId", "Id" });

            migrationBuilder.CreateTable(
                name: "RaidNightShieldCredits",
                columns: table => new
                {
                    ActionId = table.Column<Guid>(type: "uuid", nullable: false),
                    RaidRunId = table.Column<Guid>(type: "uuid", nullable: false),
                    BusinessDate = table.Column<DateOnly>(type: "date", nullable: false),
                    TargetAccountId = table.Column<Guid>(type: "uuid", nullable: false),
                    Amount = table.Column<int>(type: "integer", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_RaidNightShieldCredits", x => x.ActionId);
                    table.CheckConstraint("CK_RaidNightShieldCredits_Amount", " \"Amount\" > 0 ");
                    table.ForeignKey(
                        name: "FK_RaidNightShieldCredits_RaidActions_RaidRunId_ActionId",
                        columns: x => new { x.RaidRunId, x.ActionId },
                        principalTable: "RaidActions",
                        principalColumns: new[] { "RaidRunId", "Id" },
                        onDelete: ReferentialAction.Restrict);
                    table.ForeignKey(
                        name: "FK_RaidNightShieldCredits_RaidNightResults_RaidRunId_BusinessD~",
                        columns: x => new { x.RaidRunId, x.BusinessDate, x.TargetAccountId },
                        principalTable: "RaidNightResults",
                        principalColumns: new[] { "RaidRunId", "BusinessDate", "AccountId" },
                        onDelete: ReferentialAction.Restrict);
                });

            migrationBuilder.AddCheckConstraint(
                name: "CK_RaidSettlements_ExperiencePercent",
                table: "RaidSettlements",
                sql: "\"ExperiencePercent\" IS NULL OR \"ExperiencePercent\" > 0");

            migrationBuilder.AddCheckConstraint(
                name: "CK_RaidActions_Inspiration",
                table: "RaidActions",
                sql: "\"InspirationStacks\" IS NULL OR (\"Kind\" = 'attack' AND \"InspirationStacks\" >= 0)");

            migrationBuilder.CreateIndex(
                name: "IX_RaidNightShieldCredits_RaidRunId_ActionId",
                table: "RaidNightShieldCredits",
                columns: new[] { "RaidRunId", "ActionId" },
                unique: true);

            migrationBuilder.CreateIndex(
                name: "IX_RaidNightShieldCredits_RaidRunId_BusinessDate_TargetAccount~",
                table: "RaidNightShieldCredits",
                columns: new[] { "RaidRunId", "BusinessDate", "TargetAccountId" });
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropTable(
                name: "RaidNightShieldCredits");

            migrationBuilder.DropCheckConstraint(
                name: "CK_RaidSettlements_ExperiencePercent",
                table: "RaidSettlements");

            migrationBuilder.DropUniqueConstraint(
                name: "AK_RaidActions_RaidRunId_Id",
                table: "RaidActions");

            migrationBuilder.DropCheckConstraint(
                name: "CK_RaidActions_Inspiration",
                table: "RaidActions");

            migrationBuilder.DropColumn(
                name: "ExperiencePercent",
                table: "RaidSettlements");

            migrationBuilder.DropColumn(
                name: "InspirationStacks",
                table: "RaidActions");
        }
    }
}
