using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class RetireSharingSettings : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropCheckConstraint(
                name: "CK_Squads_Settings",
                table: "Squads");

            migrationBuilder.DropCheckConstraint(
                name: "CK_Habits_Visibility",
                table: "Habits");

            migrationBuilder.DropCheckConstraint(
                name: "CK_DailyCheckIns_Visibility",
                table: "DailyCheckIns");

            // Old tap snapshots are serialized independently of DailyCheckIns.
            migrationBuilder.Sql("""
                UPDATE "CountIncrements" SET "ResponseJson" = ("ResponseJson"::jsonb - 'Visibility')::text
                WHERE "ResponseJson"::jsonb ? 'Visibility'
                """);

            migrationBuilder.DropColumn(
                name: "Visibility",
                table: "Squads");

            migrationBuilder.DropColumn(
                name: "Visibility",
                table: "Habits");

            migrationBuilder.DropColumn(
                name: "Visibility",
                table: "DailyCheckIns");

            migrationBuilder.AddCheckConstraint(
                name: "CK_Squads_Settings",
                table: "Squads",
                sql: "\"Name\" = trim(\"Name\") AND length(\"Name\") BETWEEN 2 AND 30\nAND length(\"Description\") <= 300\nAND \"MemberLimit\" BETWEEN 2 AND 50 AND \"Version\" > 0");
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropCheckConstraint(
                name: "CK_Squads_Settings",
                table: "Squads");

            migrationBuilder.AddColumn<string>(
                name: "Visibility",
                table: "Squads",
                type: "character varying(16)",
                maxLength: 16,
                nullable: false,
                defaultValue: "private");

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
                name: "CK_Squads_Settings",
                table: "Squads",
                sql: "\"Name\" = trim(\"Name\") AND length(\"Name\") BETWEEN 2 AND 30\r\nAND length(\"Description\") <= 300 AND \"Visibility\" IN ('public', 'private')\r\nAND \"MemberLimit\" BETWEEN 2 AND 50 AND \"Version\" > 0");

            migrationBuilder.AddCheckConstraint(
                name: "CK_Habits_Visibility",
                table: "Habits",
                sql: "\"Visibility\" IN ('Private', 'Summary', 'Detail')");

            migrationBuilder.AddCheckConstraint(
                name: "CK_DailyCheckIns_Visibility",
                table: "DailyCheckIns",
                sql: "\"Visibility\" IN ('Private', 'Summary', 'Detail')");
        }
    }
}
