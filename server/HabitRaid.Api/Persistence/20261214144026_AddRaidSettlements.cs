using System;
using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class AddRaidSettlements : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.CreateTable(
                name: "RaidSettlements",
                columns: table => new
                {
                    RaidRunId = table.Column<Guid>(type: "uuid", nullable: false),
                    Reason = table.Column<string>(type: "character varying(16)", maxLength: 16, nullable: false),
                    EndedAtUtc = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: false),
                    FinalBossHp = table.Column<int>(type: "integer", nullable: false),
                    Phase = table.Column<string>(type: "character varying(16)", maxLength: 16, nullable: false),
                    CompletedAtUtc = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: true)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_RaidSettlements", x => x.RaidRunId);
                    table.CheckConstraint("CK_RaidSettlements_Phase", "(\"Phase\" IN ('Pending', 'Processing', 'Failed') AND \"CompletedAtUtc\" IS NULL)\nOR (\"Phase\" = 'Completed' AND \"CompletedAtUtc\" IS NOT NULL AND \"CompletedAtUtc\" >= \"EndedAtUtc\")");
                    table.CheckConstraint("CK_RaidSettlements_Result", "\"Reason\" IN ('Victory', 'Wipe', 'Timeout') AND \"FinalBossHp\" >= 0");
                    table.ForeignKey(
                        name: "FK_RaidSettlements_RaidRuns_RaidRunId",
                        column: x => x.RaidRunId,
                        principalTable: "RaidRuns",
                        principalColumn: "Id",
                        onDelete: ReferentialAction.Restrict);
                });

            migrationBuilder.CreateTable(
                name: "RaidSettlementContributions",
                columns: table => new
                {
                    RaidRunId = table.Column<Guid>(type: "uuid", nullable: false),
                    AccountId = table.Column<Guid>(type: "uuid", nullable: false),
                    Contribution = table.Column<int>(type: "integer", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_RaidSettlementContributions", x => new { x.RaidRunId, x.AccountId });
                    table.CheckConstraint("CK_RaidSettlementContributions_Value", " \"Contribution\" >= 0 ");
                    table.ForeignKey(
                        name: "FK_RaidSettlementContributions_RaidRunParticipants_RaidRunId_A~",
                        columns: x => new { x.RaidRunId, x.AccountId },
                        principalTable: "RaidRunParticipants",
                        principalColumns: new[] { "RaidRunId", "AccountId" },
                        onDelete: ReferentialAction.Restrict);
                    table.ForeignKey(
                        name: "FK_RaidSettlementContributions_RaidSettlements_RaidRunId",
                        column: x => x.RaidRunId,
                        principalTable: "RaidSettlements",
                        principalColumn: "RaidRunId",
                        onDelete: ReferentialAction.Restrict);
                });

            migrationBuilder.CreateIndex(
                name: "IX_RaidSettlements_EndedAtUtc_RaidRunId",
                table: "RaidSettlements",
                columns: new[] { "EndedAtUtc", "RaidRunId" },
                filter: " \"CompletedAtUtc\" IS NULL ");
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropTable(
                name: "RaidSettlementContributions");

            migrationBuilder.DropTable(
                name: "RaidSettlements");
        }
    }
}
