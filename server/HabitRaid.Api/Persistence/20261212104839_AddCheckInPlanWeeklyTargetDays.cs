using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class AddCheckInPlanWeeklyTargetDays : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.AddColumn<int>(
                name: "WeeklyTargetDays",
                table: "CheckInPlans",
                type: "integer",
                nullable: true);

            migrationBuilder.AddCheckConstraint(
                name: "CK_CheckInPlans_WeeklyTargetDays",
                table: "CheckInPlans",
                sql: "\"WeeklyTargetDays\" BETWEEN 1 AND 7");
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropCheckConstraint(
                name: "CK_CheckInPlans_WeeklyTargetDays",
                table: "CheckInPlans");

            migrationBuilder.DropColumn(
                name: "WeeklyTargetDays",
                table: "CheckInPlans");
        }
    }
}
