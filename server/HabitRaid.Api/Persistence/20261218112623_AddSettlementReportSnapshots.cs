using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class AddSettlementReportSnapshots : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.AddColumn<int>(
                name: "FinalHp",
                table: "RaidSettlementContributions",
                type: "integer",
                nullable: true);

            migrationBuilder.AddColumn<long>(
                name: "ExperienceBefore",
                table: "ExperienceEntries",
                type: "bigint",
                nullable: true);

            migrationBuilder.AddColumn<int>(
                name: "LevelAfter",
                table: "ExperienceEntries",
                type: "integer",
                nullable: true);

            migrationBuilder.AddColumn<int>(
                name: "LevelBefore",
                table: "ExperienceEntries",
                type: "integer",
                nullable: true);
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropColumn(
                name: "FinalHp",
                table: "RaidSettlementContributions");

            migrationBuilder.DropColumn(
                name: "ExperienceBefore",
                table: "ExperienceEntries");

            migrationBuilder.DropColumn(
                name: "LevelAfter",
                table: "ExperienceEntries");

            migrationBuilder.DropColumn(
                name: "LevelBefore",
                table: "ExperienceEntries");
        }
    }
}
