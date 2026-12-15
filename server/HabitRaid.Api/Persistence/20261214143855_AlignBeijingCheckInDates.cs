using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence;

public partial class AlignBeijingCheckInDates : Migration
{
    protected override void Up(MigrationBuilder migrationBuilder) => Rebase(migrationBuilder, 8);

    protected override void Down(MigrationBuilder migrationBuilder) => Rebase(migrationBuilder, 0);

    private static void Rebase(MigrationBuilder migrationBuilder, int offsetHours)
    {
        // Keep the lock, preflight, index replacement and rewrite in the EF migration transaction.
        migrationBuilder.Sql($"""
            LOCK TABLE "DailyCheckIns" IN ACCESS EXCLUSIVE MODE;
            CREATE TEMP TABLE check_in_dates ON COMMIT DROP AS
                SELECT c."Id", c."HabitId", c."SubmittedAtUtc", c."Status",
                       ((c."SubmittedAtUtc" AT TIME ZONE 'UTC') + interval '{offsetHours} hours')::date AS day,
                       d."PostedAtUtc" AS withdrawn
                FROM "DailyCheckIns" c
                LEFT JOIN "ActionPointLedgerEntries" d
                  ON d."CheckInId" = c."Id" AND d."Direction" = 'Debit';
            CREATE INDEX ON check_in_dates ("HabitId", day);
            ANALYZE check_in_dates;

            DO $preflight$
            DECLARE collision record;
            BEGIN
                SELECT "HabitId", day, array_agg("Id" ORDER BY "Id") AS ids INTO collision
                FROM check_in_dates WHERE "Status" = 'Valid'
                GROUP BY "HabitId", day HAVING count(*) > 1 ORDER BY day, "HabitId" LIMIT 1;
                IF FOUND THEN
                    RAISE EXCEPTION 'Check-in date collision at UTC+{offsetHours}: habit %, date %, records %',
                        collision."HabitId", collision.day, collision.ids USING ERRCODE = '23505';
                END IF;
            END $preflight$;

            -- A row may move onto a day that another row is about to leave.
            DROP INDEX "IX_DailyCheckIns_HabitId_CheckInDate";
            UPDATE "DailyCheckIns" c
            SET "CheckInDate" = s.day,
                "AchievedDaysAfterSubmit" = (
                    SELECT count(DISTINCT p.day)
                    FROM check_in_dates p
                    WHERE p."HabitId" = s."HabitId"
                      AND p.day BETWEEN date_trunc('week', s.day::timestamp)::date AND s.day
                      AND p."SubmittedAtUtc" <= s."SubmittedAtUtc"
                      AND (p."Id" = s."Id" OR p."Status" = 'Valid' OR p.withdrawn > s."SubmittedAtUtc"))
            FROM check_in_dates s WHERE c."Id" = s."Id";
            CREATE UNIQUE INDEX "IX_DailyCheckIns_HabitId_CheckInDate" ON "DailyCheckIns" ("HabitId", "CheckInDate")
                WHERE "Status" = 'Valid';
            DROP TABLE check_in_dates;
            """);
    }
}
