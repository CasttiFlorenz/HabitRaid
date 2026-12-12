using System;
using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class AddDailyCheckInsAndActionPoints : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.AddUniqueConstraint(
                name: "AK_Habits_Id_AccountId",
                table: "Habits",
                columns: new[] { "Id", "AccountId" });

            migrationBuilder.AddUniqueConstraint(
                name: "AK_CheckInPlans_HabitId_Version",
                table: "CheckInPlans",
                columns: new[] { "HabitId", "Version" });

            migrationBuilder.CreateTable(
                name: "ActionPointAccounts",
                columns: table => new
                {
                    AccountId = table.Column<Guid>(type: "uuid", nullable: false),
                    Balance = table.Column<long>(type: "bigint", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_ActionPointAccounts", x => x.AccountId);
                    table.CheckConstraint("CK_ActionPointAccounts_Balance", " \"Balance\" >= 0 ");
                    table.ForeignKey(
                        name: "FK_ActionPointAccounts_Accounts_AccountId",
                        column: x => x.AccountId,
                        principalTable: "Accounts",
                        principalColumn: "Id",
                        onDelete: ReferentialAction.Restrict);
                });

            migrationBuilder.CreateTable(
                name: "CheckInTimers",
                columns: table => new
                {
                    Id = table.Column<Guid>(type: "uuid", nullable: false),
                    AccountId = table.Column<Guid>(type: "uuid", nullable: false),
                    HabitId = table.Column<Guid>(type: "uuid", nullable: false),
                    PlanVersion = table.Column<int>(type: "integer", nullable: false),
                    StartRequestId = table.Column<Guid>(type: "uuid", nullable: false),
                    StartedAtUtc = table.Column<DateTime>(type: "timestamp with time zone", nullable: false),
                    RunningSinceUtc = table.Column<DateTime>(type: "timestamp with time zone", nullable: true),
                    AccumulatedTicks = table.Column<long>(type: "bigint", nullable: false),
                    StateVersion = table.Column<int>(type: "integer", nullable: false),
                    Status = table.Column<string>(type: "character varying(16)", maxLength: 16, nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_CheckInTimers", x => x.Id);
                    table.UniqueConstraint("AK_CheckInTimers_Id_HabitId_PlanVersion", x => new { x.Id, x.HabitId, x.PlanVersion });
                    table.CheckConstraint("CK_CheckInTimers_State", "\"StateVersion\" > 0 AND \"AccumulatedTicks\" BETWEEN 0 AND 864000000000\nAND ((\"Status\" = 'Running' AND \"RunningSinceUtc\" >= \"StartedAtUtc\" AND \"RunningSinceUtc\" IS NOT NULL)\n  OR (\"Status\" IN ('Paused', 'Completed', 'Expired') AND \"RunningSinceUtc\" IS NULL))");
                    table.ForeignKey(
                        name: "FK_CheckInTimers_CheckInPlans_HabitId_PlanVersion",
                        columns: x => new { x.HabitId, x.PlanVersion },
                        principalTable: "CheckInPlans",
                        principalColumns: new[] { "HabitId", "Version" },
                        onDelete: ReferentialAction.Restrict);
                    table.ForeignKey(
                        name: "FK_CheckInTimers_Habits_HabitId_AccountId",
                        columns: x => new { x.HabitId, x.AccountId },
                        principalTable: "Habits",
                        principalColumns: new[] { "Id", "AccountId" },
                        onDelete: ReferentialAction.Restrict);
                });

            migrationBuilder.CreateTable(
                name: "DailyCheckIns",
                columns: table => new
                {
                    Id = table.Column<Guid>(type: "uuid", nullable: false),
                    AccountId = table.Column<Guid>(type: "uuid", nullable: false),
                    HabitId = table.Column<Guid>(type: "uuid", nullable: false),
                    PlanVersion = table.Column<int>(type: "integer", nullable: false),
                    RequestId = table.Column<Guid>(type: "uuid", nullable: false),
                    CheckInDate = table.Column<DateOnly>(type: "date", nullable: false),
                    SubmittedAtUtc = table.Column<DateTime>(type: "timestamp with time zone", nullable: false),
                    Status = table.Column<string>(type: "character varying(16)", maxLength: 16, nullable: false),
                    Method = table.Column<string>(type: "character varying(40)", maxLength: 40, nullable: false),
                    ActualValue = table.Column<int>(type: "integer", nullable: false),
                    TargetValue = table.Column<int>(type: "integer", nullable: false),
                    Unit = table.Column<string>(type: "character varying(40)", maxLength: 40, nullable: true),
                    TimerId = table.Column<Guid>(type: "uuid", nullable: true),
                    WeeklyTargetDays = table.Column<int>(type: "integer", nullable: false),
                    AchievedDaysAfterSubmit = table.Column<int>(type: "integer", nullable: false),
                    BalanceAfterSubmit = table.Column<long>(type: "bigint", nullable: false),
                    PointsAwarded = table.Column<int>(type: "integer", nullable: false),
                    RuleVersion = table.Column<int>(type: "integer", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_DailyCheckIns", x => x.Id);
                    table.UniqueConstraint("AK_DailyCheckIns_Id_AccountId", x => new { x.Id, x.AccountId });
                    table.CheckConstraint("CK_DailyCheckIns_Measurement", "\"ActualValue\" >= \"TargetValue\" AND \"TargetValue\" > 0\nAND ((\"Method\" = 'Count' AND \"Unit\" IS NOT NULL AND \"TimerId\" IS NULL)\n  OR (\"Method\" = 'Timer' AND \"Unit\" IS NULL AND \"TimerId\" IS NOT NULL))");
                    table.CheckConstraint("CK_DailyCheckIns_Status", " \"Status\" IN ('Valid', 'Withdrawn') ");
                    table.CheckConstraint("CK_DailyCheckIns_Submission", "\"WeeklyTargetDays\" BETWEEN 1 AND 7 AND \"AchievedDaysAfterSubmit\" BETWEEN 1 AND 7\nAND \"BalanceAfterSubmit\" >= 0 AND \"PointsAwarded\" > 0 AND \"RuleVersion\" > 0");
                    table.ForeignKey(
                        name: "FK_DailyCheckIns_CheckInPlans_HabitId_PlanVersion",
                        columns: x => new { x.HabitId, x.PlanVersion },
                        principalTable: "CheckInPlans",
                        principalColumns: new[] { "HabitId", "Version" },
                        onDelete: ReferentialAction.Restrict);
                    table.ForeignKey(
                        name: "FK_DailyCheckIns_CheckInTimers_TimerId_HabitId_PlanVersion",
                        columns: x => new { x.TimerId, x.HabitId, x.PlanVersion },
                        principalTable: "CheckInTimers",
                        principalColumns: new[] { "Id", "HabitId", "PlanVersion" },
                        onDelete: ReferentialAction.Restrict);
                    table.ForeignKey(
                        name: "FK_DailyCheckIns_Habits_HabitId_AccountId",
                        columns: x => new { x.HabitId, x.AccountId },
                        principalTable: "Habits",
                        principalColumns: new[] { "Id", "AccountId" },
                        onDelete: ReferentialAction.Restrict);
                });

            migrationBuilder.CreateTable(
                name: "ActionPointLedgerEntries",
                columns: table => new
                {
                    Id = table.Column<Guid>(type: "uuid", nullable: false),
                    AccountId = table.Column<Guid>(type: "uuid", nullable: false),
                    CheckInId = table.Column<Guid>(type: "uuid", nullable: false),
                    Direction = table.Column<string>(type: "character varying(8)", maxLength: 8, nullable: false),
                    Amount = table.Column<int>(type: "integer", nullable: false),
                    RuleVersion = table.Column<int>(type: "integer", nullable: false),
                    Reason = table.Column<string>(type: "character varying(40)", maxLength: 40, nullable: false),
                    PostedAtUtc = table.Column<DateTime>(type: "timestamp with time zone", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_ActionPointLedgerEntries", x => x.Id);
                    table.CheckConstraint("CK_ActionPointLedgerEntries_Posting", " \"Direction\" IN ('Credit', 'Debit') AND \"Amount\" > 0 AND \"RuleVersion\" > 0 ");
                    table.ForeignKey(
                        name: "FK_ActionPointLedgerEntries_ActionPointAccounts_AccountId",
                        column: x => x.AccountId,
                        principalTable: "ActionPointAccounts",
                        principalColumn: "AccountId",
                        onDelete: ReferentialAction.Restrict);
                    table.ForeignKey(
                        name: "FK_ActionPointLedgerEntries_DailyCheckIns_CheckInId_AccountId",
                        columns: x => new { x.CheckInId, x.AccountId },
                        principalTable: "DailyCheckIns",
                        principalColumns: new[] { "Id", "AccountId" },
                        onDelete: ReferentialAction.Restrict);
                });

            migrationBuilder.CreateIndex(
                name: "IX_ActionPointLedgerEntries_AccountId",
                table: "ActionPointLedgerEntries",
                column: "AccountId");

            migrationBuilder.CreateIndex(
                name: "IX_ActionPointLedgerEntries_CheckInId_AccountId",
                table: "ActionPointLedgerEntries",
                columns: new[] { "CheckInId", "AccountId" });

            migrationBuilder.CreateIndex(
                name: "IX_ActionPointLedgerEntries_CheckInId_Direction",
                table: "ActionPointLedgerEntries",
                columns: new[] { "CheckInId", "Direction" },
                unique: true);

            migrationBuilder.CreateIndex(
                name: "IX_CheckInTimers_HabitId",
                table: "CheckInTimers",
                column: "HabitId",
                unique: true,
                filter: " \"Status\" IN ('Running', 'Paused') ");

            migrationBuilder.CreateIndex(
                name: "IX_CheckInTimers_HabitId_AccountId",
                table: "CheckInTimers",
                columns: new[] { "HabitId", "AccountId" });

            migrationBuilder.CreateIndex(
                name: "IX_CheckInTimers_HabitId_PlanVersion",
                table: "CheckInTimers",
                columns: new[] { "HabitId", "PlanVersion" });

            migrationBuilder.CreateIndex(
                name: "IX_CheckInTimers_HabitId_StartRequestId",
                table: "CheckInTimers",
                columns: new[] { "HabitId", "StartRequestId" },
                unique: true);

            migrationBuilder.CreateIndex(
                name: "IX_DailyCheckIns_AccountId_RequestId",
                table: "DailyCheckIns",
                columns: new[] { "AccountId", "RequestId" },
                unique: true);

            migrationBuilder.CreateIndex(
                name: "IX_DailyCheckIns_HabitId_AccountId",
                table: "DailyCheckIns",
                columns: new[] { "HabitId", "AccountId" });

            migrationBuilder.CreateIndex(
                name: "IX_DailyCheckIns_HabitId_CheckInDate",
                table: "DailyCheckIns",
                columns: new[] { "HabitId", "CheckInDate" },
                unique: true,
                filter: " \"Status\" = 'Valid' ");

            migrationBuilder.CreateIndex(
                name: "IX_DailyCheckIns_HabitId_PlanVersion",
                table: "DailyCheckIns",
                columns: new[] { "HabitId", "PlanVersion" });

            migrationBuilder.CreateIndex(
                name: "IX_DailyCheckIns_TimerId",
                table: "DailyCheckIns",
                column: "TimerId",
                unique: true);

            migrationBuilder.CreateIndex(
                name: "IX_DailyCheckIns_TimerId_HabitId_PlanVersion",
                table: "DailyCheckIns",
                columns: new[] { "TimerId", "HabitId", "PlanVersion" });
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropTable(
                name: "ActionPointLedgerEntries");

            migrationBuilder.DropTable(
                name: "ActionPointAccounts");

            migrationBuilder.DropTable(
                name: "DailyCheckIns");

            migrationBuilder.DropTable(
                name: "CheckInTimers");

            migrationBuilder.DropUniqueConstraint(
                name: "AK_Habits_Id_AccountId",
                table: "Habits");

            migrationBuilder.DropUniqueConstraint(
                name: "AK_CheckInPlans_HabitId_Version",
                table: "CheckInPlans");
        }
    }
}
