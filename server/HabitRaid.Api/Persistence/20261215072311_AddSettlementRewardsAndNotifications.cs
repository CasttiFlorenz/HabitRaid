using System;
using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class AddSettlementRewardsAndNotifications : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.AddUniqueConstraint(
                name: "AK_ExperienceEntries_AccountId_SourceId_Amount",
                table: "ExperienceEntries",
                columns: new[] { "AccountId", "SourceId", "Amount" });

            migrationBuilder.CreateTable(
                name: "SettlementNotifications",
                columns: table => new
                {
                    Id = table.Column<Guid>(type: "uuid", nullable: false),
                    RaidRunId = table.Column<Guid>(type: "uuid", nullable: false),
                    AccountId = table.Column<Guid>(type: "uuid", nullable: false),
                    Target = table.Column<string>(type: "character varying(32)", maxLength: 32, nullable: false),
                    Status = table.Column<string>(type: "character varying(16)", maxLength: 16, nullable: false),
                    Attempts = table.Column<int>(type: "integer", nullable: false),
                    LastAttemptAtUtc = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: true),
                    NextAttemptAtUtc = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: true)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_SettlementNotifications", x => x.Id);
                    table.CheckConstraint("CK_SettlementNotifications_State", "(\"Status\" = 'Pending' AND \"Attempts\" = 0 AND \"LastAttemptAtUtc\" IS NULL\n    AND \"NextAttemptAtUtc\" IS NOT NULL)\nOR (\"Status\" = 'Retry' AND \"Attempts\" > 0 AND \"LastAttemptAtUtc\" IS NOT NULL\n    AND \"NextAttemptAtUtc\" IS NOT NULL AND \"NextAttemptAtUtc\" > \"LastAttemptAtUtc\")\nOR (\"Status\" = 'Delivered' AND \"Attempts\" > 0 AND \"LastAttemptAtUtc\" IS NOT NULL\n    AND \"NextAttemptAtUtc\" IS NULL)");
                    table.CheckConstraint("CK_SettlementNotifications_Target", " \"Target\" = 'raid-report' ");
                    table.ForeignKey(
                        name: "FK_SettlementNotifications_Accounts_AccountId",
                        column: x => x.AccountId,
                        principalTable: "Accounts",
                        principalColumn: "Id",
                        onDelete: ReferentialAction.Cascade);
                    table.ForeignKey(
                        name: "FK_SettlementNotifications_RaidSettlementContributions_RaidRun~",
                        columns: x => new { x.RaidRunId, x.AccountId },
                        principalTable: "RaidSettlementContributions",
                        principalColumns: new[] { "RaidRunId", "AccountId" },
                        onDelete: ReferentialAction.Restrict);
                });

            migrationBuilder.CreateTable(
                name: "SettlementRewards",
                columns: table => new
                {
                    RaidRunId = table.Column<Guid>(type: "uuid", nullable: false),
                    AccountId = table.Column<Guid>(type: "uuid", nullable: false),
                    RewardKey = table.Column<string>(type: "character varying(40)", maxLength: 40, nullable: false),
                    Amount = table.Column<long>(type: "bigint", nullable: false),
                    ExperienceSourceId = table.Column<Guid>(type: "uuid", nullable: true),
                    ItemId = table.Column<string>(type: "character varying(40)", maxLength: 40, nullable: true)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_SettlementRewards", x => new { x.RaidRunId, x.AccountId, x.RewardKey });
                    table.CheckConstraint("CK_SettlementRewards_Source", "(\"RewardKey\" = 'experience' AND \"Amount\" > 0 AND \"ItemId\" IS NULL\n    AND \"ExperienceSourceId\" IS NOT NULL AND \"ExperienceSourceId\" = \"RaidRunId\")\nOR (\"RewardKey\" <> 'experience' AND \"Amount\" = 1 AND \"ExperienceSourceId\" IS NULL\n    AND \"ItemId\" IS NOT NULL AND \"ItemId\" = \"RewardKey\")");
                    table.ForeignKey(
                        name: "FK_SettlementRewards_Accounts_AccountId",
                        column: x => x.AccountId,
                        principalTable: "Accounts",
                        principalColumn: "Id",
                        onDelete: ReferentialAction.Cascade);
                    table.ForeignKey(
                        name: "FK_SettlementRewards_Experience",
                        columns: x => new { x.AccountId, x.ExperienceSourceId, x.Amount },
                        principalTable: "ExperienceEntries",
                        principalColumns: new[] { "AccountId", "SourceId", "Amount" });
                    table.ForeignKey(
                        name: "FK_SettlementRewards_Item",
                        columns: x => new { x.AccountId, x.ItemId },
                        principalTable: "UserItems",
                        principalColumns: new[] { "AccountId", "ItemId" });
                    table.ForeignKey(
                        name: "FK_SettlementRewards_RaidSettlementContributions_RaidRunId_Acc~",
                        columns: x => new { x.RaidRunId, x.AccountId },
                        principalTable: "RaidSettlementContributions",
                        principalColumns: new[] { "RaidRunId", "AccountId" },
                        onDelete: ReferentialAction.Restrict);
                });

            migrationBuilder.CreateIndex(
                name: "IX_SettlementNotifications_AccountId",
                table: "SettlementNotifications",
                column: "AccountId");

            migrationBuilder.CreateIndex(
                name: "IX_SettlementNotifications_NextAttemptAtUtc_Id",
                table: "SettlementNotifications",
                columns: new[] { "NextAttemptAtUtc", "Id" },
                filter: " \"NextAttemptAtUtc\" IS NOT NULL ");

            migrationBuilder.CreateIndex(
                name: "IX_SettlementNotifications_RaidRunId_AccountId",
                table: "SettlementNotifications",
                columns: new[] { "RaidRunId", "AccountId" },
                unique: true);

            migrationBuilder.CreateIndex(
                name: "IX_SettlementRewards_AccountId_ExperienceSourceId_Amount",
                table: "SettlementRewards",
                columns: new[] { "AccountId", "ExperienceSourceId", "Amount" });

            migrationBuilder.CreateIndex(
                name: "IX_SettlementRewards_AccountId_ItemId",
                table: "SettlementRewards",
                columns: new[] { "AccountId", "ItemId" });

            // Reserve a unique grant before applying its effect. Neither side can be missing at commit.
            migrationBuilder.Sql("""
                ALTER TABLE "SettlementRewards"
                    ALTER CONSTRAINT "FK_SettlementRewards_Experience" DEFERRABLE INITIALLY DEFERRED,
                    ALTER CONSTRAINT "FK_SettlementRewards_Item" DEFERRABLE INITIALLY DEFERRED;
                """);
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropTable(
                name: "SettlementNotifications");

            migrationBuilder.DropTable(
                name: "SettlementRewards");

            migrationBuilder.DropUniqueConstraint(
                name: "AK_ExperienceEntries_AccountId_SourceId_Amount",
                table: "ExperienceEntries");
        }
    }
}
