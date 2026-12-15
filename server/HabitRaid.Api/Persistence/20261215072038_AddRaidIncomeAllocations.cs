using System;
using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class AddRaidIncomeAllocations : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropIndex(
                name: "IX_ActionPointLedgerEntries_AccountId",
                table: "ActionPointLedgerEntries");

            migrationBuilder.AddUniqueConstraint(
                name: "AK_ActionPointLedgerEntries_Id_AccountId",
                table: "ActionPointLedgerEntries",
                columns: new[] { "Id", "AccountId" });

            migrationBuilder.CreateTable(
                name: "RaidIncomeAllocations",
                columns: table => new
                {
                    DebitId = table.Column<Guid>(type: "uuid", nullable: false),
                    CreditId = table.Column<Guid>(type: "uuid", nullable: false),
                    AccountId = table.Column<Guid>(type: "uuid", nullable: false),
                    CreditOffset = table.Column<int>(type: "integer", nullable: false),
                    Amount = table.Column<int>(type: "integer", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_RaidIncomeAllocations", x => new { x.DebitId, x.CreditId });
                    table.CheckConstraint("CK_RaidIncomeAllocations_Range", " \"Amount\" > 0 AND \"CreditOffset\" >= 0 ");
                    table.ForeignKey(
                        name: "FK_RaidIncomeAllocations_ActionPointLedgerEntries_CreditId_Acc~",
                        columns: x => new { x.CreditId, x.AccountId },
                        principalTable: "ActionPointLedgerEntries",
                        principalColumns: new[] { "Id", "AccountId" },
                        onDelete: ReferentialAction.Cascade);
                    table.ForeignKey(
                        name: "FK_RaidIncomeAllocations_ActionPointLedgerEntries_DebitId_Acco~",
                        columns: x => new { x.DebitId, x.AccountId },
                        principalTable: "ActionPointLedgerEntries",
                        principalColumns: new[] { "Id", "AccountId" },
                        onDelete: ReferentialAction.Cascade);
                });

            migrationBuilder.CreateIndex(
                name: "IX_ActionPointLedgerEntries_AccountId_PostedAtUtc_Id",
                table: "ActionPointLedgerEntries",
                columns: new[] { "AccountId", "PostedAtUtc", "Id" });

            migrationBuilder.CreateIndex(
                name: "IX_RaidIncomeAllocations_CreditId_AccountId",
                table: "RaidIncomeAllocations",
                columns: new[] { "CreditId", "AccountId" });

            migrationBuilder.CreateIndex(
                name: "IX_RaidIncomeAllocations_CreditId_CreditOffset",
                table: "RaidIncomeAllocations",
                columns: new[] { "CreditId", "CreditOffset" },
                unique: true);

            migrationBuilder.CreateIndex(
                name: "IX_RaidIncomeAllocations_DebitId_AccountId",
                table: "RaidIncomeAllocations",
                columns: new[] { "DebitId", "AccountId" });

            migrationBuilder.Sql("""
                -- The caller posts the debit and updates the balance in one transaction.
                -- A credit can span actions. Every slice starts at the end of the previous one.
                CREATE FUNCTION allocate_raid_income(spend "ActionPointLedgerEntries") RETURNS void
                LANGUAGE plpgsql AS $$
                DECLARE
                    source record;
                    needed integer := spend."Amount";
                    portion integer;
                BEGIN
                    PERFORM 1 FROM "ActionPointAccounts"
                    WHERE "AccountId" = spend."AccountId" FOR NO KEY UPDATE;

                    FOR source IN
                        SELECT c."Id", c."Amount", used.points
                        FROM "ActionPointLedgerEntries" c
                        JOIN "DailyCheckIns" d ON d."Id" = c."CheckInId"
                        CROSS JOIN LATERAL (
                            SELECT coalesce(sum(a."Amount"), 0)::integer AS points
                            FROM "RaidIncomeAllocations" a WHERE a."CreditId" = c."Id"
                        ) used
                        WHERE c."AccountId" = spend."AccountId" AND c."Reason" = 'CheckInCompleted'
                          AND c."PostedAtUtc" <= spend."PostedAtUtc" AND d."Status" = 'Valid'
                          AND used.points < c."Amount"
                          AND NOT EXISTS (SELECT 1 FROM "ActionPointLedgerEntries" reversal
                              WHERE reversal."CheckInId" = c."CheckInId" AND reversal."Direction" = 'Debit')
                        ORDER BY c."PostedAtUtc", c."Id"
                    LOOP
                        portion := least(needed, source."Amount" - source.points);
                        INSERT INTO "RaidIncomeAllocations" ("DebitId","CreditId","AccountId","CreditOffset","Amount")
                        VALUES (spend."Id", source."Id", spend."AccountId", source.points, portion);
                        needed := needed - portion;
                        IF needed = 0 THEN RETURN; END IF;
                    END LOOP;
                    RAISE EXCEPTION 'Raid debit % lacks % points of eligible income', spend."Id", needed
                        USING ERRCODE = '23514', CONSTRAINT = 'CK_RaidIncomeAllocations_Funded';
                END $$;

                -- Replay existing debits before enabling automatic allocation. A failure aborts the upgrade.
                DO $backfill$
                DECLARE spend "ActionPointLedgerEntries";
                BEGIN
                    FOR spend IN SELECT * FROM "ActionPointLedgerEntries" WHERE "Reason" = 'RaidAction'
                        ORDER BY "AccountId", "PostedAtUtc", "Id"
                    LOOP
                        PERFORM allocate_raid_income(spend);
                    END LOOP;
                END $backfill$;

                CREATE FUNCTION post_raid_income() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    PERFORM allocate_raid_income(NEW);
                    RETURN NEW;
                END $$;
                CREATE TRIGGER post_raid_income AFTER INSERT ON "ActionPointLedgerEntries"
                    FOR EACH ROW WHEN (NEW."Reason" = 'RaidAction') EXECUTE FUNCTION post_raid_income();

                -- Every new debit is fully funded before its INSERT returns. Prevent extra slices,
                -- edits and standalone deletions. Cascades from account purge may remove both sides.
                CREATE FUNCTION guard_raid_income() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF TG_OP = 'INSERT' THEN
                        IF EXISTS (
                            SELECT 1 FROM "ActionPointLedgerEntries" d
                            WHERE d."Id" = NEW."DebitId" AND d."Reason" = 'RaidAction'
                              AND d."Amount" >= NEW."Amount" + (SELECT coalesce(sum(a."Amount"), 0)
                                  FROM "RaidIncomeAllocations" a WHERE a."DebitId" = NEW."DebitId")
                        ) THEN RETURN NEW; END IF;
                    ELSIF TG_OP = 'DELETE' THEN
                        IF NOT EXISTS (SELECT 1 FROM "ActionPointLedgerEntries" WHERE "Id" = OLD."DebitId")
                            AND NOT EXISTS (SELECT 1 FROM "ActionPointLedgerEntries" WHERE "Id" = OLD."CreditId")
                        THEN RETURN OLD; END IF;
                    END IF;
                    RAISE EXCEPTION 'Cannot alter posted raid income allocations' USING ERRCODE = '23514';
                END $$;
                CREATE TRIGGER guard_raid_income BEFORE INSERT OR UPDATE OR DELETE ON "RaidIncomeAllocations"
                    FOR EACH ROW EXECUTE FUNCTION guard_raid_income();

                CREATE FUNCTION guard_allocated_posting() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW."Reason" = 'RaidAction' OR EXISTS (
                        SELECT 1 FROM "RaidIncomeAllocations"
                        WHERE "DebitId" = OLD."Id" OR "CreditId" = OLD."Id"
                    ) THEN
                        RAISE EXCEPTION 'Cannot rewrite an allocated posting' USING ERRCODE = '23514';
                    END IF;
                    RETURN NEW;
                END $$;
                CREATE TRIGGER guard_allocated_posting BEFORE UPDATE OF "Amount", "CheckInId", "RaidRunId",
                    "RaidActionId", "Reason", "Direction", "PostedAtUtc" ON "ActionPointLedgerEntries"
                    FOR EACH ROW EXECUTE FUNCTION guard_allocated_posting();
                """);
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.Sql("""
                DROP TRIGGER guard_allocated_posting ON "ActionPointLedgerEntries";
                DROP FUNCTION guard_allocated_posting();
                DROP TRIGGER guard_raid_income ON "RaidIncomeAllocations";
                DROP FUNCTION guard_raid_income();
                DROP TRIGGER post_raid_income ON "ActionPointLedgerEntries";
                DROP FUNCTION post_raid_income();
                DROP FUNCTION allocate_raid_income("ActionPointLedgerEntries");
                """);
            migrationBuilder.DropTable(
                name: "RaidIncomeAllocations");

            migrationBuilder.DropUniqueConstraint(
                name: "AK_ActionPointLedgerEntries_Id_AccountId",
                table: "ActionPointLedgerEntries");

            migrationBuilder.DropIndex(
                name: "IX_ActionPointLedgerEntries_AccountId_PostedAtUtc_Id",
                table: "ActionPointLedgerEntries");

            migrationBuilder.CreateIndex(
                name: "IX_ActionPointLedgerEntries_AccountId",
                table: "ActionPointLedgerEntries",
                column: "AccountId");
        }
    }
}
