using System;
using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace HabitRaid.Api.Persistence
{
    /// <inheritdoc />
    public partial class AddFormalPlanConfiguration : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.AddColumn<Guid>(
                name: "RequestId",
                table: "CheckInPlans",
                type: "uuid",
                nullable: true);

            // Development databases that ran the reverted #59 migration already have this column.
            migrationBuilder.Sql("""
                ALTER TABLE "CheckInPlans" ADD COLUMN IF NOT EXISTS "TargetUnit" character varying(40);
                """);

            migrationBuilder.CreateIndex(
                name: "IX_CheckInPlans_HabitId_RequestId",
                table: "CheckInPlans",
                columns: new[] { "HabitId", "RequestId" },
                unique: true);
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropIndex(
                name: "IX_CheckInPlans_HabitId_RequestId",
                table: "CheckInPlans");

            migrationBuilder.DropColumn(
                name: "RequestId",
                table: "CheckInPlans");

            migrationBuilder.Sql("""
                DO $$
                BEGIN
                    IF NOT EXISTS (SELECT 1 FROM "__EFMigrationsHistory"
                        WHERE "MigrationId" = '20261210000100_ConfigureHabitCreation') THEN
                        ALTER TABLE "CheckInPlans" DROP COLUMN "TargetUnit";
                    END IF;
                END $$;
                """);
        }
    }
}
