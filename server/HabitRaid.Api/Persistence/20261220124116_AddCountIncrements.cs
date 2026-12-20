using System;
using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class AddCountIncrements : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.CreateTable(
                name: "CountIncrements",
                columns: table => new
                {
                    AccountId = table.Column<Guid>(type: "uuid", nullable: false),
                    RequestId = table.Column<Guid>(type: "uuid", nullable: false),
                    HabitId = table.Column<Guid>(type: "uuid", nullable: false),
                    PlanVersion = table.Column<int>(type: "integer", nullable: false),
                    CheckInDate = table.Column<DateOnly>(type: "date", nullable: false),
                    ActualValue = table.Column<int>(type: "integer", nullable: false),
                    Open = table.Column<bool>(type: "boolean", nullable: false),
                    ResponseJson = table.Column<string>(type: "text", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_CountIncrements", x => new { x.AccountId, x.RequestId });
                    table.CheckConstraint("CK_CountIncrements_ActualValue", " \"ActualValue\" BETWEEN 1 AND 100000 ");
                    table.ForeignKey(
                        name: "FK_CountIncrements_CheckInPlans_HabitId_PlanVersion",
                        columns: x => new { x.HabitId, x.PlanVersion },
                        principalTable: "CheckInPlans",
                        principalColumns: new[] { "HabitId", "Version" },
                        onDelete: ReferentialAction.Cascade);
                    table.ForeignKey(
                        name: "FK_CountIncrements_Habits_HabitId_AccountId",
                        columns: x => new { x.HabitId, x.AccountId },
                        principalTable: "Habits",
                        principalColumns: new[] { "Id", "AccountId" },
                        onDelete: ReferentialAction.Cascade);
                });

            migrationBuilder.CreateIndex(
                name: "IX_CountIncrements_HabitId_AccountId",
                table: "CountIncrements",
                columns: new[] { "HabitId", "AccountId" });

            migrationBuilder.CreateIndex(
                name: "IX_CountIncrements_HabitId_PlanVersion_CheckInDate_ActualValue",
                table: "CountIncrements",
                columns: new[] { "HabitId", "PlanVersion", "CheckInDate", "ActualValue" },
                unique: true,
                filter: " \"Open\" ");
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropTable(
                name: "CountIncrements");
        }
    }
}
