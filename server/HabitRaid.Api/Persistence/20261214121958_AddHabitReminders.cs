using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class AddHabitReminders : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.AddColumn<bool>(
                name: "ReminderEnabled",
                table: "Habits",
                type: "boolean",
                nullable: false,
                defaultValue: false);

            migrationBuilder.AddColumn<string>(
                name: "ReminderTime",
                table: "Habits",
                type: "character varying(5)",
                maxLength: 5,
                nullable: true);

            migrationBuilder.AddCheckConstraint(
                name: "CK_Habits_Reminder",
                table: "Habits",
                sql: "(NOT \"ReminderEnabled\" OR \"ReminderTime\" IS NOT NULL) AND (\"ReminderTime\" IS NULL OR \"ReminderTime\" ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$')");
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropCheckConstraint(
                name: "CK_Habits_Reminder",
                table: "Habits");

            migrationBuilder.DropColumn(
                name: "ReminderEnabled",
                table: "Habits");

            migrationBuilder.DropColumn(
                name: "ReminderTime",
                table: "Habits");
        }
    }
}
