using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class AddExperienceProgressSnapshots : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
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

            migrationBuilder.AddCheckConstraint(
                name: "CK_ExperienceEntries_ProgressSnapshot",
                table: "ExperienceEntries",
                sql: "(\"ExperienceBefore\" IS NULL AND \"LevelBefore\" IS NULL AND \"LevelAfter\" IS NULL)\nOR (\"ExperienceBefore\" IS NOT NULL AND \"LevelBefore\" IS NOT NULL AND \"LevelAfter\" IS NOT NULL\n    AND \"ExperienceBefore\" >= 0 AND \"LevelBefore\" >= 1 AND \"LevelAfter\" >= \"LevelBefore\"\n    AND \"ExperienceBefore\" <= 9223372036854775807 - \"Amount\")");
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropCheckConstraint(
                name: "CK_ExperienceEntries_ProgressSnapshot",
                table: "ExperienceEntries");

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
