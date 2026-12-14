using System;
using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class AddSquadsAndMemberships : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.CreateTable(
                name: "Squads",
                columns: table => new
                {
                    Id = table.Column<Guid>(type: "uuid", nullable: false),
                    Name = table.Column<string>(type: "character varying(30)", maxLength: 30, nullable: false),
                    Description = table.Column<string>(type: "character varying(300)", maxLength: 300, nullable: false),
                    Visibility = table.Column<string>(type: "character varying(16)", maxLength: 16, nullable: false),
                    MemberLimit = table.Column<int>(type: "integer", nullable: false),
                    Status = table.Column<string>(type: "character varying(16)", maxLength: 16, nullable: false),
                    Version = table.Column<int>(type: "integer", nullable: false),
                    CreatedAtUtc = table.Column<DateTime>(type: "timestamp with time zone", nullable: false),
                    DisbandedAtUtc = table.Column<DateTime>(type: "timestamp with time zone", nullable: true)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_Squads", x => x.Id);
                    table.CheckConstraint("CK_Squads_Settings", "\"Name\" = trim(\"Name\") AND length(\"Name\") BETWEEN 2 AND 30\nAND length(\"Description\") <= 300 AND \"Visibility\" IN ('public', 'private')\nAND \"MemberLimit\" BETWEEN 2 AND 50 AND \"Version\" > 0");
                    table.CheckConstraint("CK_Squads_Status", "(\"Status\" = 'Active' AND \"DisbandedAtUtc\" IS NULL) OR\n(\"Status\" = 'Disbanded' AND \"DisbandedAtUtc\" IS NOT NULL AND \"DisbandedAtUtc\" >= \"CreatedAtUtc\")");
                });

            migrationBuilder.CreateTable(
                name: "SquadInvitations",
                columns: table => new
                {
                    Id = table.Column<Guid>(type: "uuid", nullable: false),
                    SquadId = table.Column<Guid>(type: "uuid", nullable: false),
                    CodeHash = table.Column<string>(type: "character varying(64)", maxLength: 64, nullable: false),
                    ExpiresAtUtc = table.Column<DateTime>(type: "timestamp with time zone", nullable: false),
                    RevokedAtUtc = table.Column<DateTime>(type: "timestamp with time zone", nullable: true)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_SquadInvitations", x => x.Id);
                    table.ForeignKey(
                        name: "FK_SquadInvitations_Squads_SquadId",
                        column: x => x.SquadId,
                        principalTable: "Squads",
                        principalColumn: "Id",
                        onDelete: ReferentialAction.Restrict);
                });

            migrationBuilder.CreateTable(
                name: "SquadMemberships",
                columns: table => new
                {
                    Id = table.Column<Guid>(type: "uuid", nullable: false),
                    SquadId = table.Column<Guid>(type: "uuid", nullable: false),
                    AccountId = table.Column<Guid>(type: "uuid", nullable: true),
                    Role = table.Column<string>(type: "character varying(16)", maxLength: 16, nullable: false),
                    JoinedAtUtc = table.Column<DateTime>(type: "timestamp with time zone", nullable: false),
                    EndedAtUtc = table.Column<DateTime>(type: "timestamp with time zone", nullable: true),
                    EndReason = table.Column<string>(type: "character varying(24)", maxLength: 24, nullable: true)
                },
                constraints: table =>
                {
                    table.PrimaryKey("PK_SquadMemberships", x => x.Id);
                    table.CheckConstraint("CK_SquadMemberships_Lifetime", "(\"EndedAtUtc\" IS NULL AND \"EndReason\" IS NULL AND \"AccountId\" IS NOT NULL) OR\n(\"EndedAtUtc\" IS NOT NULL AND \"EndedAtUtc\" >= \"JoinedAtUtc\" AND \"EndReason\" IS NOT NULL\n AND \"EndReason\" IN ('Left','Removed','Disbanded','AccountDeleted'))");
                    table.CheckConstraint("CK_SquadMemberships_Role", " \"Role\" IN ('Leader','Member') ");
                    table.ForeignKey(
                        name: "FK_SquadMemberships_Accounts_AccountId",
                        column: x => x.AccountId,
                        principalTable: "Accounts",
                        principalColumn: "Id",
                        onDelete: ReferentialAction.SetNull);
                    table.ForeignKey(
                        name: "FK_SquadMemberships_Squads_SquadId",
                        column: x => x.SquadId,
                        principalTable: "Squads",
                        principalColumn: "Id",
                        onDelete: ReferentialAction.Restrict);
                });

            migrationBuilder.CreateIndex(
                name: "IX_SquadInvitations_CodeHash",
                table: "SquadInvitations",
                column: "CodeHash",
                unique: true);

            migrationBuilder.CreateIndex(
                name: "IX_SquadInvitations_SquadId",
                table: "SquadInvitations",
                column: "SquadId");

            migrationBuilder.CreateIndex(
                name: "IX_SquadMemberships_AccountId_EndedAtUtc",
                table: "SquadMemberships",
                columns: new[] { "AccountId", "EndedAtUtc" });

            migrationBuilder.CreateIndex(
                name: "IX_SquadMemberships_OneLeader",
                table: "SquadMemberships",
                column: "SquadId",
                unique: true,
                filter: " \"EndedAtUtc\" IS NULL AND \"Role\" = 'Leader' ");

            migrationBuilder.CreateIndex(
                name: "IX_SquadMemberships_SquadId_AccountId",
                table: "SquadMemberships",
                columns: new[] { "SquadId", "AccountId" },
                unique: true,
                filter: " \"EndedAtUtc\" IS NULL ");

            migrationBuilder.CreateIndex(
                name: "IX_SquadMemberships_SquadId_JoinedAtUtc_Id",
                table: "SquadMemberships",
                columns: new[] { "SquadId", "JoinedAtUtc", "Id" });

            // Serialize direct membership/invitation writes with capacity edits and disbanding.
            // Reparenting a row would bypass the check on the original squad.
            migrationBuilder.Sql("""
                CREATE FUNCTION lock_squad_parent() RETURNS trigger LANGUAGE plpgsql AS $lock$
                DECLARE parent_id uuid;
                BEGIN
                    IF TG_OP = 'UPDATE' AND OLD."SquadId" <> NEW."SquadId" THEN
                        RAISE EXCEPTION 'Squad links cannot be moved' USING ERRCODE = '23514';
                    END IF;
                    parent_id := CASE WHEN TG_OP = 'DELETE' THEN OLD."SquadId" ELSE NEW."SquadId" END;
                    PERFORM 1 FROM "Squads" WHERE "Id" = parent_id FOR UPDATE;
                    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
                    RETURN NEW;
                END;
                $lock$;
                CREATE TRIGGER lock_membership_parent BEFORE INSERT OR UPDATE OR DELETE ON "SquadMemberships"
                    FOR EACH ROW EXECUTE FUNCTION lock_squad_parent();
                CREATE TRIGGER lock_invitation_parent BEFORE INSERT OR UPDATE OR DELETE ON "SquadInvitations"
                    FOR EACH ROW EXECUTE FUNCTION lock_squad_parent();

                CREATE FUNCTION check_squad_roster() RETURNS trigger LANGUAGE plpgsql AS $check$
                DECLARE
                    parent_id uuid;
                    squad_status text;
                    capacity integer;
                    members integer;
                    leaders integer;
                BEGIN
                    IF TG_TABLE_NAME = 'Squads' THEN
                        parent_id := NEW."Id";
                    ELSIF TG_OP = 'DELETE' THEN
                        parent_id := OLD."SquadId";
                    ELSE
                        parent_id := NEW."SquadId";
                    END IF;
                    SELECT "Status", "MemberLimit" INTO squad_status, capacity FROM "Squads"
                        WHERE "Id" = parent_id;
                    IF NOT FOUND THEN RETURN NULL; END IF;
                    SELECT count(*), count(*) FILTER (WHERE "Role" = 'Leader') INTO members, leaders
                        FROM "SquadMemberships" WHERE "SquadId" = parent_id AND "EndedAtUtc" IS NULL;
                    IF (squad_status = 'Active' AND (leaders <> 1 OR members > capacity))
                       OR (squad_status = 'Disbanded' AND (members <> 0 OR EXISTS (
                            SELECT FROM "SquadInvitations" WHERE "SquadId" = parent_id AND "RevokedAtUtc" IS NULL
                       ))) THEN
                        RAISE EXCEPTION 'Invalid squad roster or live invitation' USING ERRCODE = '23514',
                            CONSTRAINT = 'CK_Squads_Roster';
                    END IF;
                    RETURN NULL;
                END;
                $check$;
                CREATE CONSTRAINT TRIGGER validate_squad AFTER INSERT OR UPDATE ON "Squads"
                    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_squad_roster();
                CREATE CONSTRAINT TRIGGER validate_membership AFTER INSERT OR UPDATE OR DELETE ON "SquadMemberships"
                    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_squad_roster();
                CREATE CONSTRAINT TRIGGER validate_invitation AFTER INSERT OR UPDATE ON "SquadInvitations"
                    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_squad_roster();
                """);
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropTable(
                name: "SquadInvitations");

            migrationBuilder.DropTable(
                name: "SquadMemberships");

            migrationBuilder.DropTable(
                name: "Squads");

            migrationBuilder.Sql("""
                DROP FUNCTION check_squad_roster();
                DROP FUNCTION lock_squad_parent();
                """);
        }
    }
}
