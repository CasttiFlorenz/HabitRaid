using Microsoft.EntityFrameworkCore.Migrations;

namespace HabitRaid.Api.Persistence;

public partial class EstablishModelBaseline : Migration
{
    protected override void Up(MigrationBuilder migrationBuilder)
    {
        migrationBuilder.CreateIndex(
            name: "IX_AgentTasks_HabitId", table: "AgentTasks", column: "HabitId");
    }

    protected override void Down(MigrationBuilder migrationBuilder)
    {
        migrationBuilder.DropIndex(name: "IX_AgentTasks_HabitId", table: "AgentTasks");
    }
}
