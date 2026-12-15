using System;
using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class AddRaidLedgerSources : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.AlterColumn<Guid>(
                name: "CheckInId",
                table: "ActionPointLedgerEntries",
                type: "uuid",
                nullable: true,
                oldClrType: typeof(Guid),
                oldType: "uuid");

            migrationBuilder.AddColumn<Guid>(
                name: "RaidActionId",
                table: "ActionPointLedgerEntries",
                type: "uuid",
                nullable: true);

            migrationBuilder.AddColumn<Guid>(
                name: "RaidRunId",
                table: "ActionPointLedgerEntries",
                type: "uuid",
                nullable: true);

            migrationBuilder.CreateIndex(
                name: "IX_ActionPointLedgerEntries_RaidActionId",
                table: "ActionPointLedgerEntries",
                column: "RaidActionId",
                unique: true,
                filter: " \"RaidActionId\" IS NOT NULL ");

            migrationBuilder.CreateIndex(
                name: "IX_ActionPointLedgerEntries_RaidRunId_AccountId",
                table: "ActionPointLedgerEntries",
                columns: new[] { "RaidRunId", "AccountId" });

            migrationBuilder.AddCheckConstraint(
                name: "CK_ActionPointLedgerEntries_Source",
                table: "ActionPointLedgerEntries",
                sql: "(\"CheckInId\" IS NOT NULL AND \"RaidRunId\" IS NULL AND \"RaidActionId\" IS NULL AND\n    ((\"Direction\" = 'Credit' AND \"Reason\" = 'CheckInCompleted') OR\n     (\"Direction\" = 'Debit' AND \"Reason\" = 'CheckInWithdrawn')))\nOR (\"CheckInId\" IS NULL AND \"RaidRunId\" IS NOT NULL AND \"RaidActionId\" IS NOT NULL\n    AND \"RaidActionId\" <> '00000000-0000-0000-0000-000000000000'\n    AND \"Direction\" = 'Debit' AND \"Reason\" = 'RaidAction')");

            migrationBuilder.AddForeignKey(
                name: "FK_ActionPointLedgerEntries_RaidRunParticipants_RaidRunId_Acco~",
                table: "ActionPointLedgerEntries",
                columns: new[] { "RaidRunId", "AccountId" },
                principalTable: "RaidRunParticipants",
                principalColumns: new[] { "RaidRunId", "AccountId" },
                onDelete: ReferentialAction.Restrict);
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.Sql("""
                DO $guard$
                BEGIN
                    IF EXISTS (SELECT 1 FROM "ActionPointLedgerEntries" WHERE "CheckInId" IS NULL) THEN
                        RAISE EXCEPTION 'Cannot downgrade a ledger containing raid spending';
                    END IF;
                END $guard$;
                """);
            migrationBuilder.DropForeignKey(
                name: "FK_ActionPointLedgerEntries_RaidRunParticipants_RaidRunId_Acco~",
                table: "ActionPointLedgerEntries");

            migrationBuilder.DropIndex(
                name: "IX_ActionPointLedgerEntries_RaidActionId",
                table: "ActionPointLedgerEntries");

            migrationBuilder.DropIndex(
                name: "IX_ActionPointLedgerEntries_RaidRunId_AccountId",
                table: "ActionPointLedgerEntries");

            migrationBuilder.DropCheckConstraint(
                name: "CK_ActionPointLedgerEntries_Source",
                table: "ActionPointLedgerEntries");

            migrationBuilder.DropColumn(
                name: "RaidActionId",
                table: "ActionPointLedgerEntries");

            migrationBuilder.DropColumn(
                name: "RaidRunId",
                table: "ActionPointLedgerEntries");

            migrationBuilder.AlterColumn<Guid>(
                name: "CheckInId",
                table: "ActionPointLedgerEntries",
                type: "uuid",
                nullable: false,
                oldClrType: typeof(Guid),
                oldType: "uuid",
                oldNullable: true);
        }
    }
}
