using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class RecordReviewCheckIns : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropIndex(
                name: "IX_DailyCheckIns_HabitId_CheckInDate",
                table: "DailyCheckIns");

            migrationBuilder.DropCheckConstraint(
                name: "CK_DailyCheckIns_Measurement",
                table: "DailyCheckIns");

            migrationBuilder.DropCheckConstraint(
                name: "CK_DailyCheckIns_Submission",
                table: "DailyCheckIns");

            migrationBuilder.AlterColumn<string>(
                name: "Note",
                table: "ReviewSubmissions",
                type: "text",
                nullable: true,
                oldClrType: typeof(string),
                oldType: "character varying(200)",
                oldMaxLength: 200,
                oldNullable: true);

            migrationBuilder.CreateIndex(
                name: "IX_DailyCheckIns_HabitId_CheckInDate",
                table: "DailyCheckIns",
                columns: new[] { "HabitId", "CheckInDate" },
                unique: true,
                filter: " \"Status\" = 'Valid' AND \"Method\" <> 'Review' ");

            migrationBuilder.CreateIndex(
                name: "IX_DailyCheckIns_HabitId_CheckInDate_PointsAwarded",
                table: "DailyCheckIns",
                columns: new[] { "HabitId", "CheckInDate", "PointsAwarded" },
                unique: true,
                filter: " \"Status\" = 'Valid' AND \"PointsAwarded\" > 0 ");

            migrationBuilder.AddCheckConstraint(
                name: "CK_DailyCheckIns_Measurement",
                table: "DailyCheckIns",
                sql: "\"ActualValue\" >= \"TargetValue\" AND \"TargetValue\" > 0\r\nAND ((\"Method\" = 'Count' AND \"Unit\" IS NOT NULL AND \"TimerId\" IS NULL)\r\n  OR (\"Method\" = 'Review' AND \"Unit\" = '次' AND \"TimerId\" IS NULL AND \"Status\" = 'Valid')\r\n  OR (\"Method\" = 'Timer' AND \"Unit\" IS NULL AND \"TimerId\" IS NOT NULL))");

            migrationBuilder.AddCheckConstraint(
                name: "CK_DailyCheckIns_Submission",
                table: "DailyCheckIns",
                sql: "\"BalanceAfterSubmit\" >= 0 AND \"RuleVersion\" > 0 AND (\r\n    (\"Method\" <> 'Review' AND \"WeeklyTargetDays\" BETWEEN 1 AND 7\r\n        AND \"AchievedDaysAfterSubmit\" BETWEEN 1 AND 7 AND \"PointsAwarded\" > 0)\r\n    OR (\"Method\" = 'Review' AND \"WeeklyTargetDays\" > 0\r\n        AND \"AchievedDaysAfterSubmit\" > 0 AND \"PointsAwarded\" IN (0, 1)))");
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropIndex(
                name: "IX_DailyCheckIns_HabitId_CheckInDate",
                table: "DailyCheckIns");

            migrationBuilder.DropIndex(
                name: "IX_DailyCheckIns_HabitId_CheckInDate_PointsAwarded",
                table: "DailyCheckIns");

            migrationBuilder.DropCheckConstraint(
                name: "CK_DailyCheckIns_Measurement",
                table: "DailyCheckIns");

            migrationBuilder.DropCheckConstraint(
                name: "CK_DailyCheckIns_Submission",
                table: "DailyCheckIns");

            migrationBuilder.AlterColumn<string>(
                name: "Note",
                table: "ReviewSubmissions",
                type: "character varying(200)",
                maxLength: 200,
                nullable: true,
                oldClrType: typeof(string),
                oldType: "text",
                oldNullable: true);

            migrationBuilder.CreateIndex(
                name: "IX_DailyCheckIns_HabitId_CheckInDate",
                table: "DailyCheckIns",
                columns: new[] { "HabitId", "CheckInDate" },
                unique: true,
                filter: " \"Status\" = 'Valid' ");

            migrationBuilder.AddCheckConstraint(
                name: "CK_DailyCheckIns_Measurement",
                table: "DailyCheckIns",
                sql: "\"ActualValue\" >= \"TargetValue\" AND \"TargetValue\" > 0\r\nAND ((\"Method\" = 'Count' AND \"Unit\" IS NOT NULL AND \"TimerId\" IS NULL)\r\n  OR (\"Method\" = 'Timer' AND \"Unit\" IS NULL AND \"TimerId\" IS NOT NULL))");

            migrationBuilder.AddCheckConstraint(
                name: "CK_DailyCheckIns_Submission",
                table: "DailyCheckIns",
                sql: "\"WeeklyTargetDays\" BETWEEN 1 AND 7 AND \"AchievedDaysAfterSubmit\" BETWEEN 1 AND 7\r\nAND \"BalanceAfterSubmit\" >= 0 AND \"PointsAwarded\" > 0 AND \"RuleVersion\" > 0");
        }
    }
}
