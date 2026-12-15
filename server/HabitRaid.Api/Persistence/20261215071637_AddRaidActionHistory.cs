using System;
using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class AddRaidActionHistory : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.AddColumn<int>(
                name: "StateVersion",
                table: "RaidRuns",
                type: "integer",
                nullable: false,
                defaultValue: 0);

            // Backfill existing runs only. New runs supply the version through EF.
            migrationBuilder.Sql("""ALTER TABLE "RaidRuns" ALTER COLUMN "StateVersion" DROP DEFAULT;""");

            migrationBuilder.CreateTable(
                name: "RaidActions",
                columns: table => new
                {
                    Id = table.Column<Guid>(type: "uuid", nullable: false),
                    RaidRunId = table.Column<Guid>(type: "uuid", nullable: false),
                    AccountId = table.Column<Guid>(type: "uuid", nullable: false),
                    RequestId = table.Column<Guid>(type: "uuid", nullable: false),
                    Kind = table.Column<string>(type: "character varying(16)", maxLength: 16, nullable: false),
                    VersionBefore = table.Column<int>(type: "integer", nullable: false),
                    VersionAfter = table.Column<int>(type: "integer", nullable: false),
                    BossHpBefore = table.Column<int>(type: "integer", nullable: false),
                    BossHpAfter = table.Column<int>(type: "integer", nullable: false),
                    ContributionBefore = table.Column<int>(type: "integer", nullable: false),
                    ContributionAfter = table.Column<int>(type: "integer", nullable: false),
                    TargetAccountId = table.Column<Guid>(type: "uuid", nullable: true),
                    EffectAmount = table.Column<int>(type: "integer", nullable: false),
                    PointCost = table.Column<int>(type: "integer", nullable: false),
                    LedgerEntryId = table.Column<Guid>(type: "uuid", nullable: false),
                    CreatedAt = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_RaidActions", x => x.Id);
                    table.CheckConstraint("CK_RaidActions_Effects", "\"BossHpBefore\" >= 0 AND \"BossHpAfter\" >= 0\nAND \"ContributionBefore\" >= 0 AND \"ContributionAfter\" >= 0 AND \"EffectAmount\" >= 0");
                    table.CheckConstraint("CK_RaidActions_Posting", "\"PointCost\" > 0 AND \"Id\" <> '00000000-0000-0000-0000-000000000000'\nAND \"RequestId\" <> '00000000-0000-0000-0000-000000000000'\nAND \"LedgerEntryId\" <> '00000000-0000-0000-0000-000000000000'\nAND trim(\"Kind\") <> ''");
                    table.CheckConstraint("CK_RaidActions_Version", " \"VersionBefore\" >= 0 AND \"VersionAfter\" - 1 = \"VersionBefore\" ");
                    table.ForeignKey(
                        name: "FK_RaidActions_RaidRunParticipants_RaidRunId_AccountId",
                        columns: x => new { x.RaidRunId, x.AccountId },
                        principalTable: "RaidRunParticipants",
                        principalColumns: new[] { "RaidRunId", "AccountId" },
                        onDelete: ReferentialAction.Restrict);
                    table.ForeignKey(
                        name: "FK_RaidActions_RaidRunParticipants_RaidRunId_TargetAccountId",
                        columns: x => new { x.RaidRunId, x.TargetAccountId },
                        principalTable: "RaidRunParticipants",
                        principalColumns: new[] { "RaidRunId", "AccountId" },
                        onDelete: ReferentialAction.Restrict);
                });

            migrationBuilder.AddCheckConstraint(
                name: "CK_RaidRuns_StateVersion",
                table: "RaidRuns",
                sql: " \"StateVersion\" >= 0 ");

            migrationBuilder.CreateIndex(
                name: "IX_RaidActions_LedgerEntryId",
                table: "RaidActions",
                column: "LedgerEntryId",
                unique: true);

            migrationBuilder.CreateIndex(
                name: "IX_RaidActions_RaidRunId_AccountId_RequestId",
                table: "RaidActions",
                columns: new[] { "RaidRunId", "AccountId", "RequestId" },
                unique: true);

            migrationBuilder.CreateIndex(
                name: "IX_RaidActions_RaidRunId_TargetAccountId",
                table: "RaidActions",
                columns: new[] { "RaidRunId", "TargetAccountId" });

            migrationBuilder.CreateIndex(
                name: "IX_RaidActions_RaidRunId_VersionAfter",
                table: "RaidActions",
                columns: new[] { "RaidRunId", "VersionAfter" },
                unique: true);
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropTable(
                name: "RaidActions");

            migrationBuilder.DropCheckConstraint(
                name: "CK_RaidRuns_StateVersion",
                table: "RaidRuns");

            migrationBuilder.DropColumn(
                name: "StateVersion",
                table: "RaidRuns");
        }
    }
}
