using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class AddHabitManagementVisibility : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.AddColumn<string>(
                name: "Visibility",
                table: "Habits",
                type: "character varying(16)",
                maxLength: 16,
                nullable: false,
                defaultValue: "Private");

            migrationBuilder.AddColumn<string>(
                name: "Visibility",
                table: "DailyCheckIns",
                type: "character varying(16)",
                maxLength: 16,
                nullable: false,
                defaultValue: "Private");

            migrationBuilder.AddCheckConstraint(
                name: "CK_Habits_Visibility",
                table: "Habits",
                sql: "\"Visibility\" IN ('Private', 'Summary', 'Detail')");

            migrationBuilder.AddCheckConstraint(
                name: "CK_DailyCheckIns_Visibility",
                table: "DailyCheckIns",
                sql: "\"Visibility\" IN ('Private', 'Summary', 'Detail')");
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropCheckConstraint(
                name: "CK_Habits_Visibility",
                table: "Habits");

            migrationBuilder.DropCheckConstraint(
                name: "CK_DailyCheckIns_Visibility",
                table: "DailyCheckIns");

            migrationBuilder.DropColumn(
                name: "Visibility",
                table: "Habits");

            migrationBuilder.DropColumn(
                name: "Visibility",
                table: "DailyCheckIns");
        }
    }
}
