using System;
using Microsoft.EntityFrameworkCore.Migrations;
using Npgsql.EntityFrameworkCore.PostgreSQL.Metadata;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class AddRaidDayTargets : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.CreateTable(
                name: "HabitTargetRevisions",
                columns: table => new
                {
                    Id = table.Column<long>(type: "bigint", nullable: false)
                        .Annotation("Npgsql:ValueGenerationStrategy", NpgsqlValueGenerationStrategy.IdentityByDefaultColumn),
                    AccountId = table.Column<Guid>(type: "uuid", nullable: false),
                    HabitId = table.Column<Guid>(type: "uuid", nullable: false),
                    EffectiveAtUtc = table.Column<DateTime>(type: "timestamp with time zone", nullable: false),
                    PlanVersion = table.Column<int>(type: "integer", nullable: true),
                    WeeklyTargetDays = table.Column<int>(type: "integer", nullable: true)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_HabitTargetRevisions", x => x.Id);
                    table.CheckConstraint("CK_HabitTargetRevisions_Target", "(\"PlanVersion\" IS NULL) = (\"WeeklyTargetDays\" IS NULL)\nAND \"PlanVersion\" > 0 AND \"WeeklyTargetDays\" BETWEEN 1 AND 7");
                    table.ForeignKey(
                        name: "FK_HabitTargetRevisions_Accounts_AccountId",
                        column: x => x.AccountId,
                        principalTable: "Accounts",
                        principalColumn: "Id",
                        onDelete: ReferentialAction.Cascade);
                });

            migrationBuilder.CreateTable(
                name: "RaidDayTargets",
                columns: table => new
                {
                    AccountId = table.Column<Guid>(type: "uuid", nullable: false),
                    StartedAtUtc = table.Column<DateTime>(type: "timestamp with time zone", nullable: false),
                    BusinessDate = table.Column<DateOnly>(type: "date", nullable: false),
                    Targets = table.Column<string>(type: "jsonb", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_RaidDayTargets", x => new { x.AccountId, x.StartedAtUtc, x.BusinessDate });
                    table.ForeignKey(
                        name: "FK_RaidDayTargets_Accounts_AccountId",
                        column: x => x.AccountId,
                        principalTable: "Accounts",
                        principalColumn: "Id",
                        onDelete: ReferentialAction.Cascade);
                });

            migrationBuilder.CreateIndex(
                name: "IX_HabitTargetRevisions_AccountId_HabitId_EffectiveAtUtc_Id",
                table: "HabitTargetRevisions",
                columns: new[] { "AccountId", "HabitId", "EffectiveAtUtc", "Id" });
            // Reconstruct only known active history. Legacy archives have no recorded transition time.
            migrationBuilder.Sql("""
                INSERT INTO "HabitTargetRevisions"
                    ("AccountId", "HabitId", "EffectiveAtUtc", "PlanVersion", "WeeklyTargetDays")
                SELECT h."AccountId", p."HabitId", p."CreatedAtUtc", p."Version", p."WeeklyTargetDays"
                FROM "CheckInPlans" p JOIN "Habits" h ON h."Id" = p."HabitId"
                WHERE h."Status" = 'Active' AND p."WeeklyTargetDays" IS NOT NULL
                ORDER BY p."HabitId", p."Version";

                CREATE FUNCTION record_habit_target() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    INSERT INTO "HabitTargetRevisions"
                        ("AccountId", "HabitId", "EffectiveAtUtc", "PlanVersion", "WeeklyTargetDays")
                    SELECT "AccountId", NEW."HabitId", NEW."CreatedAtUtc", NEW."Version", NEW."WeeklyTargetDays"
                    FROM "Habits" WHERE "Id" = NEW."HabitId" AND "Status" = 'Active';
                    RETURN NEW;
                END $$;
                CREATE TRIGGER record_habit_target AFTER INSERT ON "CheckInPlans"
                    FOR EACH ROW WHEN (NEW."WeeklyTargetDays" IS NOT NULL)
                    EXECUTE FUNCTION record_habit_target();
                """);
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.Sql("""
                DROP TRIGGER record_habit_target ON "CheckInPlans";
                DROP FUNCTION record_habit_target();
                """);
            migrationBuilder.DropTable(
                name: "HabitTargetRevisions");

            migrationBuilder.DropTable(
                name: "RaidDayTargets");
        }
    }
}
