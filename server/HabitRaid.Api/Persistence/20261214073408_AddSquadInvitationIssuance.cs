using System;
using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class AddSquadInvitationIssuance : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropIndex(
                name: "IX_SquadInvitations_SquadId",
                table: "SquadInvitations");

            migrationBuilder.AddColumn<DateTime>(
                name: "CreatedAtUtc",
                table: "SquadInvitations",
                type: "timestamp with time zone",
                nullable: true);

            migrationBuilder.AddColumn<Guid>(
                name: "CreatedByAccountId",
                table: "SquadInvitations",
                type: "uuid",
                nullable: true);

            migrationBuilder.AddColumn<string>(
                name: "ProtectedCode",
                table: "SquadInvitations",
                type: "text",
                nullable: true);

            migrationBuilder.AddColumn<Guid>(
                name: "RequestId",
                table: "SquadInvitations",
                type: "uuid",
                nullable: true);

            migrationBuilder.CreateIndex(
                name: "IX_SquadInvitations_CreatedByAccountId",
                table: "SquadInvitations",
                column: "CreatedByAccountId");

            migrationBuilder.CreateIndex(
                name: "IX_SquadInvitations_SquadId_RequestId",
                table: "SquadInvitations",
                columns: new[] { "SquadId", "RequestId" },
                unique: true);

            migrationBuilder.AddForeignKey(
                name: "FK_SquadInvitations_Accounts_CreatedByAccountId",
                table: "SquadInvitations",
                column: "CreatedByAccountId",
                principalTable: "Accounts",
                principalColumn: "Id",
                onDelete: ReferentialAction.SetNull);
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropForeignKey(
                name: "FK_SquadInvitations_Accounts_CreatedByAccountId",
                table: "SquadInvitations");

            migrationBuilder.DropIndex(
                name: "IX_SquadInvitations_CreatedByAccountId",
                table: "SquadInvitations");

            migrationBuilder.DropIndex(
                name: "IX_SquadInvitations_SquadId_RequestId",
                table: "SquadInvitations");

            migrationBuilder.DropColumn(
                name: "CreatedAtUtc",
                table: "SquadInvitations");

            migrationBuilder.DropColumn(
                name: "CreatedByAccountId",
                table: "SquadInvitations");

            migrationBuilder.DropColumn(
                name: "ProtectedCode",
                table: "SquadInvitations");

            migrationBuilder.DropColumn(
                name: "RequestId",
                table: "SquadInvitations");

            migrationBuilder.CreateIndex(
                name: "IX_SquadInvitations_SquadId",
                table: "SquadInvitations",
                column: "SquadId");
        }
    }
}
