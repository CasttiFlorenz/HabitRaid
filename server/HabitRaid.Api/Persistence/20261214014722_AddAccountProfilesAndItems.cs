using System;
using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class AddAccountProfilesAndItems : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.AddColumn<string>(
                name: "Avatar",
                table: "Accounts",
                type: "character varying(64)",
                maxLength: 64,
                nullable: true);

            migrationBuilder.AddColumn<string>(
                name: "Nickname",
                table: "Accounts",
                type: "character varying(20)",
                maxLength: 20,
                nullable: true);

            migrationBuilder.AddColumn<string>(
                name: "TimeZone",
                table: "Accounts",
                type: "character varying(100)",
                maxLength: 100,
                nullable: false,
                defaultValue: "UTC");

            migrationBuilder.AddColumn<string>(
                name: "NormalizedNickname",
                table: "Accounts",
                type: "text",
                nullable: true,
                computedColumnSql: "lower(trim(\"Nickname\"))",
                stored: true);

            migrationBuilder.CreateTable(
                name: "UserItems",
                columns: table => new
                {
                    AccountId = table.Column<Guid>(type: "uuid", nullable: false),
                    ItemId = table.Column<string>(type: "character varying(40)", maxLength: 40, nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_UserItems", x => new { x.AccountId, x.ItemId });
                    table.CheckConstraint("CK_UserItems_ItemId", " \"ItemId\" IN ('tide', 'leaf', 'first', 'streak') ");
                    table.ForeignKey(
                        name: "FK_UserItems_Accounts_AccountId",
                        column: x => x.AccountId,
                        principalTable: "Accounts",
                        principalColumn: "Id",
                        onDelete: ReferentialAction.Cascade);
                });

            migrationBuilder.CreateTable(
                name: "UserProgresses",
                columns: table => new
                {
                    AccountId = table.Column<Guid>(type: "uuid", nullable: false),
                    Level = table.Column<int>(type: "integer", nullable: false, defaultValue: 1),
                    Experience = table.Column<long>(type: "bigint", nullable: false, defaultValue: 0L),
                    EquippedFrameId = table.Column<string>(type: "character varying(40)", maxLength: 40, nullable: true)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_UserProgresses", x => x.AccountId);
                    table.CheckConstraint("CK_UserProgresses_Frame", " \"EquippedFrameId\" IS NULL OR \"EquippedFrameId\" IN ('tide', 'leaf') ");
                    table.CheckConstraint("CK_UserProgresses_Progress", " \"Level\" >= 1 AND \"Experience\" >= 0 ");
                    table.ForeignKey(
                        name: "FK_UserProgresses_Accounts_AccountId",
                        column: x => x.AccountId,
                        principalTable: "Accounts",
                        principalColumn: "Id",
                        onDelete: ReferentialAction.Cascade);
                    table.ForeignKey(
                        name: "FK_UserProgresses_UserItems_AccountId_EquippedFrameId",
                        columns: x => new { x.AccountId, x.EquippedFrameId },
                        principalTable: "UserItems",
                        principalColumns: new[] { "AccountId", "ItemId" });
                });

            migrationBuilder.CreateIndex(
                name: "IX_Accounts_NormalizedNickname",
                table: "Accounts",
                column: "NormalizedNickname",
                unique: true);

            migrationBuilder.AddCheckConstraint(
                name: "CK_Accounts_Avatar",
                table: "Accounts",
                sql: " \"Avatar\" IS NULL OR \"Avatar\" ~ '^[a-z][a-z0-9_]{0,63}$' ");

            migrationBuilder.AddCheckConstraint(
                name: "CK_Accounts_Nickname",
                table: "Accounts",
                sql: "\"Nickname\" IS NULL OR (\"Nickname\" = trim(\"Nickname\") AND length(\"Nickname\") BETWEEN 2 AND 20)");

            migrationBuilder.AddCheckConstraint(
                name: "CK_Accounts_TimeZone",
                table: "Accounts",
                sql: " \"TimeZone\" = 'UTC' OR \"TimeZone\" ~ '^[A-Za-z]+(/[A-Za-z0-9_+-]+)+$' ");

            migrationBuilder.CreateIndex(
                name: "IX_UserProgresses_AccountId_EquippedFrameId",
                table: "UserProgresses",
                columns: new[] { "AccountId", "EquippedFrameId" });

            // A check constraint cannot query the server's installed time zone catalogue.
            migrationBuilder.Sql("""
                CREATE FUNCTION check_profile_zone() RETURNS trigger LANGUAGE plpgsql AS $zone$
                BEGIN
                    IF NEW."TimeZone" LIKE 'posix/%' OR NEW."TimeZone" LIKE 'right/%' OR NOT EXISTS
                        (SELECT FROM pg_catalog.pg_timezone_names WHERE name = NEW."TimeZone") THEN
                        RAISE EXCEPTION 'Unknown IANA time zone' USING ERRCODE = '23514',
                            CONSTRAINT = 'CK_Accounts_TimeZone';
                    END IF;
                    RETURN NEW;
                END;
                $zone$;
                CREATE TRIGGER validate_profile_zone BEFORE INSERT OR UPDATE OF "TimeZone" ON "Accounts"
                    FOR EACH ROW WHEN (NEW."TimeZone" <> 'UTC') EXECUTE FUNCTION check_profile_zone();
                """);
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.Sql("""
                DROP TRIGGER validate_profile_zone ON "Accounts";
                DROP FUNCTION check_profile_zone();
                """);
            migrationBuilder.DropTable(
                name: "UserProgresses");

            migrationBuilder.DropTable(
                name: "UserItems");

            migrationBuilder.DropIndex(
                name: "IX_Accounts_NormalizedNickname",
                table: "Accounts");

            migrationBuilder.DropCheckConstraint(
                name: "CK_Accounts_Avatar",
                table: "Accounts");

            migrationBuilder.DropCheckConstraint(
                name: "CK_Accounts_Nickname",
                table: "Accounts");

            migrationBuilder.DropCheckConstraint(
                name: "CK_Accounts_TimeZone",
                table: "Accounts");

            migrationBuilder.DropColumn(
                name: "NormalizedNickname",
                table: "Accounts");

            migrationBuilder.DropColumn(
                name: "Avatar",
                table: "Accounts");

            migrationBuilder.DropColumn(
                name: "Nickname",
                table: "Accounts");

            migrationBuilder.DropColumn(
                name: "TimeZone",
                table: "Accounts");
        }
    }
}
