using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class AddAccountAgentGateway : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.AddColumn<string>(
                name: "BaseUrl",
                table: "AgentSettings",
                type: "character varying(512)",
                maxLength: 512,
                nullable: false,
                defaultValue: "https://agi.tongji.edu.cn/v1");
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropColumn(
                name: "BaseUrl",
                table: "AgentSettings");
        }
    }
}
