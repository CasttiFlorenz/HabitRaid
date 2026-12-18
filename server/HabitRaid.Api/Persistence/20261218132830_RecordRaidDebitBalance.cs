using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class RecordRaidDebitBalance : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.AddColumn<long>(
                name: "RaidBalanceAfter",
                table: "ActionPointLedgerEntries",
                type: "bigint",
                nullable: true);

            migrationBuilder.AddCheckConstraint(
                name: "CK_ActionPointLedgerEntries_RaidBalance",
                table: "ActionPointLedgerEntries",
                sql: " \"RaidBalanceAfter\" IS NULL OR (\"Reason\" = 'RaidAction' AND \"RaidBalanceAfter\" >= 0) ");
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropCheckConstraint(
                name: "CK_ActionPointLedgerEntries_RaidBalance",
                table: "ActionPointLedgerEntries");

            migrationBuilder.DropColumn(
                name: "RaidBalanceAfter",
                table: "ActionPointLedgerEntries");
        }
    }
}
