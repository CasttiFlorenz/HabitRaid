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
            // Some existing local databases already have Habit.Visibility from an
            // earlier schema. Preserve that column and its values during upgrade.
            migrationBuilder.Sql("""
                ALTER TABLE "Habits" ADD COLUMN IF NOT EXISTS "Visibility"
                    character varying(16) NOT NULL DEFAULT 'Private';
                ALTER TABLE "Habits" DROP CONSTRAINT IF EXISTS "CK_Habits_Visibility";
                UPDATE "Habits" SET "Visibility" = 'Detail' WHERE "Visibility" = 'Detailed';
                ALTER TABLE "Habits" ADD CONSTRAINT "CK_Habits_Visibility"
                    CHECK ("Visibility" IN ('Private', 'Summary', 'Detail'));
                """);

            migrationBuilder.AddColumn<string>(
                name: "Visibility",
                table: "DailyCheckIns",
                type: "character varying(16)",
                maxLength: 16,
                nullable: false,
                defaultValue: "Private");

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
