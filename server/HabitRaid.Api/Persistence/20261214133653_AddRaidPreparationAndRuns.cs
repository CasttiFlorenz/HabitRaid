using System;
using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class AddRaidPreparationAndRuns : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.CreateTable(
                name: "RaidPreparations",
                columns: table => new
                {
                    Id = table.Column<Guid>(type: "uuid", nullable: false),
                    SquadId = table.Column<Guid>(type: "uuid", nullable: false),
                    CurrentVersion = table.Column<int>(type: "integer", nullable: false),
                    IsClosed = table.Column<bool>(type: "boolean", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_RaidPreparations", x => x.Id);
                    table.CheckConstraint("CK_RaidPreparations_Version", " \"CurrentVersion\" > 0 ");
                    table.ForeignKey(
                        name: "FK_RaidPreparations_Squads_SquadId",
                        column: x => x.SquadId,
                        principalTable: "Squads",
                        principalColumn: "Id",
                        onDelete: ReferentialAction.Restrict);
                });

            migrationBuilder.CreateTable(
                name: "RaidPreparationVersions",
                columns: table => new
                {
                    RaidPreparationId = table.Column<Guid>(type: "uuid", nullable: false),
                    Version = table.Column<int>(type: "integer", nullable: false),
                    PreviousVersion = table.Column<int>(type: "integer", nullable: true),
                    RaidRuleVersionId = table.Column<Guid>(type: "uuid", nullable: false),
                    CreatedAt = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: false),
                    Objective = table.Column<string>(type: "text", nullable: false),
                    DurationMinutes = table.Column<int>(type: "integer", nullable: false),
                    Difficulty = table.Column<string>(type: "text", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_RaidPreparationVersions", x => new { x.RaidPreparationId, x.Version });
                    table.CheckConstraint("CK_RaidPreparationVersions_History", "(\"Version\" = 1 AND \"PreviousVersion\" IS NULL)\nOR (\"Version\" > 1 AND \"PreviousVersion\" IS NOT NULL AND \"PreviousVersion\" = \"Version\" - 1)");
                    table.CheckConstraint("CK_RaidPreparationVersions_Settings", "\"DurationMinutes\" > 0 AND trim(\"Difficulty\") <> ''");
                    table.ForeignKey(
                        name: "FK_RaidPreparationVersions_RaidPreparationVersions_RaidPrepara~",
                        columns: x => new { x.RaidPreparationId, x.PreviousVersion },
                        principalTable: "RaidPreparationVersions",
                        principalColumns: new[] { "RaidPreparationId", "Version" },
                        onDelete: ReferentialAction.Restrict);
                    table.ForeignKey(
                        name: "FK_RaidPreparationVersions_RaidPreparations_RaidPreparationId",
                        column: x => x.RaidPreparationId,
                        principalTable: "RaidPreparations",
                        principalColumn: "Id",
                        onDelete: ReferentialAction.Restrict);
                    table.ForeignKey(
                        name: "FK_RaidPreparationVersions_RaidRuleVersions_RaidRuleVersionId",
                        column: x => x.RaidRuleVersionId,
                        principalTable: "RaidRuleVersions",
                        principalColumn: "Id",
                        onDelete: ReferentialAction.Restrict);
                });

            migrationBuilder.CreateTable(
                name: "RaidPreparationMembers",
                columns: table => new
                {
                    RaidPreparationId = table.Column<Guid>(type: "uuid", nullable: false),
                    Version = table.Column<int>(type: "integer", nullable: false),
                    AccountId = table.Column<Guid>(type: "uuid", nullable: false),
                    MembershipId = table.Column<Guid>(type: "uuid", nullable: false),
                    Participating = table.Column<bool>(type: "boolean", nullable: true),
                    ConfirmedAt = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: true)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_RaidPreparationMembers", x => new { x.RaidPreparationId, x.Version, x.AccountId });
                    table.CheckConstraint("CK_RaidPreparationMembers_Confirmation", " (\"Participating\" IS NULL) = (\"ConfirmedAt\" IS NULL) ");
                    table.ForeignKey(
                        name: "FK_RaidPreparationMembers_RaidPreparationVersions_RaidPreparat~",
                        columns: x => new { x.RaidPreparationId, x.Version },
                        principalTable: "RaidPreparationVersions",
                        principalColumns: new[] { "RaidPreparationId", "Version" },
                        onDelete: ReferentialAction.Restrict);
                    table.ForeignKey(
                        name: "FK_RaidPreparationMembers_SquadMemberships_MembershipId",
                        column: x => x.MembershipId,
                        principalTable: "SquadMemberships",
                        principalColumn: "Id",
                        onDelete: ReferentialAction.Restrict);
                });

            migrationBuilder.CreateTable(
                name: "RaidRuns",
                columns: table => new
                {
                    Id = table.Column<Guid>(type: "uuid", nullable: false),
                    RaidPreparationId = table.Column<Guid>(type: "uuid", nullable: false),
                    PreparationVersion = table.Column<int>(type: "integer", nullable: false),
                    StartedAt = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: false),
                    EndsAt = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: false),
                    BossHp = table.Column<int>(type: "integer", nullable: false),
                    Status = table.Column<string>(type: "character varying(16)", maxLength: 16, nullable: false),
                    Rules = table.Column<string>(type: "jsonb", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_RaidRuns", x => x.Id);
                    table.CheckConstraint("CK_RaidRuns_InitialState", " \"EndsAt\" > \"StartedAt\" AND \"BossHp\" >= 0 ");
                    table.ForeignKey(
                        name: "FK_RaidRuns_RaidPreparationVersions_RaidPreparationId_Preparat~",
                        columns: x => new { x.RaidPreparationId, x.PreparationVersion },
                        principalTable: "RaidPreparationVersions",
                        principalColumns: new[] { "RaidPreparationId", "Version" },
                        onDelete: ReferentialAction.Restrict);
                });

            migrationBuilder.CreateTable(
                name: "RaidRunParticipants",
                columns: table => new
                {
                    RaidRunId = table.Column<Guid>(type: "uuid", nullable: false),
                    AccountId = table.Column<Guid>(type: "uuid", nullable: false),
                    MembershipId = table.Column<Guid>(type: "uuid", nullable: false),
                    Contribution = table.Column<int>(type: "integer", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_RaidRunParticipants", x => new { x.RaidRunId, x.AccountId });
                    table.CheckConstraint("CK_RaidRunParticipants_Contribution", " \"Contribution\" >= 0 ");
                    table.ForeignKey(
                        name: "FK_RaidRunParticipants_RaidRuns_RaidRunId",
                        column: x => x.RaidRunId,
                        principalTable: "RaidRuns",
                        principalColumn: "Id",
                        onDelete: ReferentialAction.Restrict);
                });

            migrationBuilder.CreateIndex(
                name: "IX_RaidPreparationMembers_MembershipId",
                table: "RaidPreparationMembers",
                column: "MembershipId");

            migrationBuilder.CreateIndex(
                name: "IX_RaidPreparationMembers_RaidPreparationId_Version_Membership~",
                table: "RaidPreparationMembers",
                columns: new[] { "RaidPreparationId", "Version", "MembershipId" },
                unique: true);

            migrationBuilder.CreateIndex(
                name: "IX_RaidPreparations_SquadId",
                table: "RaidPreparations",
                column: "SquadId",
                unique: true,
                filter: " NOT \"IsClosed\" ");

            migrationBuilder.CreateIndex(
                name: "IX_RaidPreparationVersions_RaidPreparationId_PreviousVersion",
                table: "RaidPreparationVersions",
                columns: new[] { "RaidPreparationId", "PreviousVersion" });

            migrationBuilder.CreateIndex(
                name: "IX_RaidPreparationVersions_RaidRuleVersionId",
                table: "RaidPreparationVersions",
                column: "RaidRuleVersionId");

            migrationBuilder.CreateIndex(
                name: "IX_RaidRunParticipants_RaidRunId_MembershipId",
                table: "RaidRunParticipants",
                columns: new[] { "RaidRunId", "MembershipId" },
                unique: true);

            migrationBuilder.CreateIndex(
                name: "IX_RaidRuns_RaidPreparationId",
                table: "RaidRuns",
                column: "RaidPreparationId",
                unique: true);

            migrationBuilder.CreateIndex(
                name: "IX_RaidRuns_RaidPreparationId_PreparationVersion",
                table: "RaidRuns",
                columns: new[] { "RaidPreparationId", "PreparationVersion" });
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropTable(
                name: "RaidPreparationMembers");

            migrationBuilder.DropTable(
                name: "RaidRunParticipants");

            migrationBuilder.DropTable(
                name: "RaidRuns");

            migrationBuilder.DropTable(
                name: "RaidPreparationVersions");

            migrationBuilder.DropTable(
                name: "RaidPreparations");
        }
    }
}
