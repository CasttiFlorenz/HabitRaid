using System;
using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

#pragma warning disable CA1814 // Prefer jagged arrays over multidimensional

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class AddWeeklyReportsChallengesAndReviews : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropCheckConstraint(
                name: "CK_RaidNightResults_Attendance",
                table: "RaidNightResults");

            migrationBuilder.AddColumn<int>(
                name: "ChallengeVersion",
                table: "RaidNightResults",
                type: "integer",
                nullable: true);

            migrationBuilder.AddColumn<int>(
                name: "WeeklyTargetCount",
                table: "CheckInPlans",
                type: "integer",
                nullable: true);

            migrationBuilder.CreateTable(
                name: "RaidChallenges",
                columns: table => new
                {
                    Version = table.Column<int>(type: "integer", nullable: false),
                    Difficulty = table.Column<string>(type: "text", nullable: false),
                    NightDamage = table.Column<int>(type: "integer", nullable: false),
                    ExperiencePercent = table.Column<int>(type: "integer", nullable: false),
                    InspirationPercent = table.Column<int>(type: "integer", nullable: false),
                    MaxStacks = table.Column<int>(type: "integer", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_RaidChallenges", x => new { x.Version, x.Difficulty });
                    table.CheckConstraint("CK_RaidChallenges_Settings", "\"Version\" >= 2 AND \"Difficulty\" IN ('normal','hard') AND \"NightDamage\" > 0\r\nAND \"ExperiencePercent\" > 0 AND \"InspirationPercent\" >= 0 AND \"MaxStacks\" >= 0");
                });

            migrationBuilder.CreateTable(
                name: "ReviewSubmissions",
                columns: table => new
                {
                    Id = table.Column<Guid>(type: "uuid", nullable: false),
                    HabitId = table.Column<Guid>(type: "uuid", nullable: false),
                    PlanVersion = table.Column<int>(type: "integer", nullable: false),
                    AccountId = table.Column<Guid>(type: "uuid", nullable: false),
                    RequestId = table.Column<Guid>(type: "uuid", nullable: false),
                    SquadId = table.Column<Guid>(type: "uuid", nullable: false),
                    MembershipId = table.Column<Guid>(type: "uuid", nullable: false),
                    WeekStart = table.Column<DateOnly>(type: "date", nullable: false),
                    EndExclusive = table.Column<DateOnly>(type: "date", nullable: false),
                    SubmittedAt = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: false),
                    Note = table.Column<string>(type: "character varying(200)", maxLength: 200, nullable: true),
                    Status = table.Column<string>(type: "character varying(16)", maxLength: 16, nullable: false),
                    ApprovedAt = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: true)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_ReviewSubmissions", x => x.Id);
                    table.UniqueConstraint("AK_ReviewSubmissions_Id_AccountId", x => new { x.Id, x.AccountId });
                    table.CheckConstraint("CK_ReviewSubmissions_Status", "\"Status\" IN ('Pending','Approved','Rejected','Expired','Invalidated')\r\nAND (\"Status\" = 'Approved') = (\"ApprovedAt\" IS NOT NULL)\r\nAND (\"ApprovedAt\" IS NULL OR (\"ApprovedAt\" >= \"SubmittedAt\"\r\n    AND (\"ApprovedAt\" AT TIME ZONE 'Asia/Shanghai')::date < \"EndExclusive\"))");
                    table.CheckConstraint("CK_ReviewSubmissions_Week", "EXTRACT(ISODOW FROM \"WeekStart\") = 1 AND \"EndExclusive\" = \"WeekStart\" + 7\r\nAND (\"SubmittedAt\" AT TIME ZONE 'Asia/Shanghai')::date >= \"WeekStart\"\r\nAND (\"SubmittedAt\" AT TIME ZONE 'Asia/Shanghai')::date < \"EndExclusive\"");
                    table.ForeignKey(
                        name: "FK_ReviewSubmissions_CheckInPlans_HabitId_PlanVersion",
                        columns: x => new { x.HabitId, x.PlanVersion },
                        principalTable: "CheckInPlans",
                        principalColumns: new[] { "HabitId", "Version" },
                        onDelete: ReferentialAction.Cascade);
                    table.ForeignKey(
                        name: "FK_ReviewSubmissions_Habits_HabitId_AccountId",
                        columns: x => new { x.HabitId, x.AccountId },
                        principalTable: "Habits",
                        principalColumns: new[] { "Id", "AccountId" },
                        onDelete: ReferentialAction.Cascade);
                });

            migrationBuilder.CreateTable(
                name: "WeeklyReports",
                columns: table => new
                {
                    AccountId = table.Column<Guid>(type: "uuid", nullable: false),
                    WeekStart = table.Column<DateOnly>(type: "date", nullable: false),
                    StatisticsJson = table.Column<string>(type: "jsonb", nullable: false),
                    Advice = table.Column<string>(type: "text", nullable: true),
                    Status = table.Column<string>(type: "character varying(16)", maxLength: 16, nullable: false),
                    AttemptId = table.Column<Guid>(type: "uuid", nullable: false),
                    UpdatedAt = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_WeeklyReports", x => new { x.AccountId, x.WeekStart });
                    table.CheckConstraint("CK_WeeklyReports_State", "EXTRACT(ISODOW FROM \"WeekStart\") = 1 AND \"Status\" IN ('Generating','Failed','Completed')\r\nAND (\"Status\" = 'Completed') = (\"Advice\" IS NOT NULL)");
                    table.ForeignKey(
                        name: "FK_WeeklyReports_Accounts_AccountId",
                        column: x => x.AccountId,
                        principalTable: "Accounts",
                        principalColumn: "Id",
                        onDelete: ReferentialAction.Cascade);
                });

            migrationBuilder.CreateTable(
                name: "EvidenceImages",
                columns: table => new
                {
                    Id = table.Column<Guid>(type: "uuid", nullable: false),
                    AccountId = table.Column<Guid>(type: "uuid", nullable: false),
                    ContentType = table.Column<string>(type: "character varying(32)", maxLength: 32, nullable: false),
                    Content = table.Column<byte[]>(type: "bytea", nullable: false),
                    ExpiresAt = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: false),
                    SubmissionId = table.Column<Guid>(type: "uuid", nullable: true),
                    Position = table.Column<int>(type: "integer", nullable: true)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_EvidenceImages", x => x.Id);
                    table.CheckConstraint("CK_EvidenceImages_Position", " (\"SubmissionId\" IS NULL) = (\"Position\" IS NULL) AND \"Position\" BETWEEN 0 AND 4 ");
                    table.ForeignKey(
                        name: "FK_EvidenceImages_Accounts_AccountId",
                        column: x => x.AccountId,
                        principalTable: "Accounts",
                        principalColumn: "Id",
                        onDelete: ReferentialAction.Cascade);
                    table.ForeignKey(
                        name: "FK_EvidenceImages_ReviewSubmissions_SubmissionId_AccountId",
                        columns: x => new { x.SubmissionId, x.AccountId },
                        principalTable: "ReviewSubmissions",
                        principalColumns: new[] { "Id", "AccountId" },
                        onDelete: ReferentialAction.Cascade);
                });

            migrationBuilder.CreateTable(
                name: "ReviewInvitations",
                columns: table => new
                {
                    SubmissionId = table.Column<Guid>(type: "uuid", nullable: false),
                    ReviewerId = table.Column<Guid>(type: "uuid", nullable: false),
                    MembershipId = table.Column<Guid>(type: "uuid", nullable: false),
                    Vote = table.Column<string>(type: "character varying(12)", maxLength: 12, nullable: true),
                    DecidedAt = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: true)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_ReviewInvitations", x => new { x.SubmissionId, x.ReviewerId });
                    table.CheckConstraint("CK_ReviewInvitations_Vote", " (\"Vote\" IS NULL) = (\"DecidedAt\" IS NULL) AND \"Vote\" IN ('Approve','Reject') ");
                    table.ForeignKey(
                        name: "FK_ReviewInvitations_ReviewSubmissions_SubmissionId",
                        column: x => x.SubmissionId,
                        principalTable: "ReviewSubmissions",
                        principalColumn: "Id",
                        onDelete: ReferentialAction.Cascade);
                });

            migrationBuilder.InsertData(
                table: "RaidChallenges",
                columns: new[] { "Difficulty", "Version", "ExperiencePercent", "InspirationPercent", "MaxStacks", "NightDamage" },
                values: new object[,]
                {
                    { "hard", 2, 200, 10, 5, 8 },
                    { "normal", 2, 100, 10, 5, 3 }
                });

            migrationBuilder.AddCheckConstraint(
                name: "CK_RaidNightResults_Attendance",
                table: "RaidNightResults",
                sql: "\"RuleVersion\" > 0 AND \"Missed\" >= 0 AND \"WeeklyExempt\" >= 0\r\nAND (\"ChallengeVersion\" IS NOT NULL OR \"Missed\" > 0 OR \"RawDamage\" = 0)");

            migrationBuilder.AddCheckConstraint(
                name: "CK_CheckInPlans_Review",
                table: "CheckInPlans",
                sql: "(\"Method\" <> 'Review' AND \"WeeklyTargetCount\" IS NULL)\r\nOR (\"Method\" = 'Review' AND \"WeeklyTargetCount\" IS NOT NULL AND \"WeeklyTargetCount\" > 0\r\n    AND \"WeeklyTargetDays\" IS NULL AND \"TargetCount\" IS NULL AND \"TargetDurationSeconds\" IS NULL\r\n    AND \"TargetUnit\" IS NOT DISTINCT FROM '次')");

            migrationBuilder.CreateIndex(
                name: "IX_EvidenceImages_AccountId",
                table: "EvidenceImages",
                column: "AccountId");

            migrationBuilder.CreateIndex(
                name: "IX_EvidenceImages_ExpiresAt",
                table: "EvidenceImages",
                column: "ExpiresAt",
                filter: " \"SubmissionId\" IS NULL ");

            migrationBuilder.CreateIndex(
                name: "IX_EvidenceImages_SubmissionId_AccountId",
                table: "EvidenceImages",
                columns: new[] { "SubmissionId", "AccountId" });

            migrationBuilder.CreateIndex(
                name: "IX_EvidenceImages_SubmissionId_Position",
                table: "EvidenceImages",
                columns: new[] { "SubmissionId", "Position" },
                unique: true);

            migrationBuilder.CreateIndex(
                name: "IX_ReviewInvitations_ReviewerId_SubmissionId",
                table: "ReviewInvitations",
                columns: new[] { "ReviewerId", "SubmissionId" });

            migrationBuilder.CreateIndex(
                name: "IX_ReviewSubmissions_AccountId_RequestId",
                table: "ReviewSubmissions",
                columns: new[] { "AccountId", "RequestId" },
                unique: true);

            migrationBuilder.CreateIndex(
                name: "IX_ReviewSubmissions_AccountId_WeekStart_SubmittedAt",
                table: "ReviewSubmissions",
                columns: new[] { "AccountId", "WeekStart", "SubmittedAt" });

            migrationBuilder.CreateIndex(
                name: "IX_ReviewSubmissions_HabitId_AccountId",
                table: "ReviewSubmissions",
                columns: new[] { "HabitId", "AccountId" });

            migrationBuilder.CreateIndex(
                name: "IX_ReviewSubmissions_HabitId_PlanVersion",
                table: "ReviewSubmissions",
                columns: new[] { "HabitId", "PlanVersion" });
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropTable(
                name: "EvidenceImages");

            migrationBuilder.DropTable(
                name: "RaidChallenges");

            migrationBuilder.DropTable(
                name: "ReviewInvitations");

            migrationBuilder.DropTable(
                name: "WeeklyReports");

            migrationBuilder.DropTable(
                name: "ReviewSubmissions");

            migrationBuilder.DropCheckConstraint(
                name: "CK_RaidNightResults_Attendance",
                table: "RaidNightResults");

            migrationBuilder.DropCheckConstraint(
                name: "CK_CheckInPlans_Review",
                table: "CheckInPlans");

            migrationBuilder.DropColumn(
                name: "ChallengeVersion",
                table: "RaidNightResults");

            migrationBuilder.DropColumn(
                name: "WeeklyTargetCount",
                table: "CheckInPlans");

            migrationBuilder.AddCheckConstraint(
                name: "CK_RaidNightResults_Attendance",
                table: "RaidNightResults",
                sql: "\"RuleVersion\" > 0 AND \"Missed\" >= 0 AND \"WeeklyExempt\" >= 0\r\nAND (\"Missed\" > 0 OR \"RawDamage\" = 0)");
        }
    }
}
