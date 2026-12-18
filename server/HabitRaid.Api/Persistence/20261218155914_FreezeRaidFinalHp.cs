using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class FreezeRaidFinalHp : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropCheckConstraint(
                name: "CK_RaidSettlementContributions_Value",
                table: "RaidSettlementContributions");

            migrationBuilder.AddColumn<int>(
                name: "FinalHp",
                table: "RaidSettlementContributions",
                type: "integer",
                nullable: true);

            migrationBuilder.AddCheckConstraint(
                name: "CK_RaidSettlementContributions_Value",
                table: "RaidSettlementContributions",
                sql: " \"Contribution\" >= 0 AND (\"FinalHp\" IS NULL OR \"FinalHp\" >= 0) ");
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropCheckConstraint(
                name: "CK_RaidSettlementContributions_Value",
                table: "RaidSettlementContributions");

            migrationBuilder.DropColumn(
                name: "FinalHp",
                table: "RaidSettlementContributions");

            migrationBuilder.AddCheckConstraint(
                name: "CK_RaidSettlementContributions_Value",
                table: "RaidSettlementContributions",
                sql: " \"Contribution\" >= 0 ");
        }
    }
}
