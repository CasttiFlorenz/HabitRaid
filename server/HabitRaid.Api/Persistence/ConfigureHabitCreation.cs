using Microsoft.EntityFrameworkCore.Infrastructure;
using Microsoft.EntityFrameworkCore.Migrations;

namespace HabitRaid.Api.Persistence;

[DbContext(typeof(HabitRaidDbContext))]
[Migration("20261210000100_ConfigureHabitCreation")]
public sealed class ConfigureHabitCreation : Migration
{
    protected override void Up(MigrationBuilder migration)
    {
        migration.AddColumn<string>("Goal", "Habits", type: "text", nullable: true);
        migration.AddColumn<string>("Visibility", "Habits", type: "character varying(16)", nullable: false, defaultValue: "Private");
        migration.AddColumn<string>("CreationHash", "Habits", type: "character varying(64)", nullable: true);
        migration.AddCheckConstraint("CK_Habits_Visibility", "Habits", """ "Visibility" IN ('Private', 'Summary', 'Detailed') """);

        migration.CreateTable("HabitSchedules", columns => new
        {
            HabitId = columns.Column<Guid>(type: "uuid", nullable: false),
            Version = columns.Column<int>(type: "integer", nullable: false),
            Type = columns.Column<string>(type: "character varying(16)", nullable: false),
            Weekdays = columns.Column<int[]>(type: "integer[]", nullable: true),
            StartDate = columns.Column<DateOnly>(type: "date", nullable: true),
            CycleLengthDays = columns.Column<int>(type: "integer", nullable: true),
            CycleDays = columns.Column<int[]>(type: "integer[]", nullable: true),
            TimeZone = columns.Column<string>(type: "character varying(100)", nullable: false),
            ReminderTime = columns.Column<TimeOnly>(type: "time without time zone", nullable: true),
            EffectiveFromUtc = columns.Column<DateTime>(type: "timestamp with time zone", nullable: false)
        }, constraints: constraints =>
        {
            constraints.PrimaryKey("PK_HabitSchedules", schedule => new { schedule.HabitId, schedule.Version });
            constraints.ForeignKey("FK_HabitSchedules_Habits_HabitId", schedule => schedule.HabitId,
                "Habits", "Id", onDelete: ReferentialAction.Restrict);
            constraints.CheckConstraint("CK_HabitSchedules_Configuration", """
                "Version" > 0 AND (
                    ("Type" = 'Weekly' AND "Weekdays" IS NOT NULL AND cardinality("Weekdays") > 0
                        AND "Weekdays" <@ ARRAY[1, 2, 3, 4, 5, 6, 7]
                        AND "StartDate" IS NULL AND "CycleLengthDays" IS NULL AND "CycleDays" IS NULL)
                    OR
                    ("Type" = 'Cycle' AND "Weekdays" IS NULL AND "StartDate" IS NOT NULL
                        AND "CycleLengthDays" IS NOT NULL AND "CycleLengthDays" > 0
                        AND "CycleDays" IS NOT NULL AND cardinality("CycleDays") > 0
                        AND array_position("CycleDays", NULL) IS NULL
                        AND 1 <= ALL ("CycleDays") AND "CycleLengthDays" >= ALL ("CycleDays"))
                )
                """);
        });

        migration.AddColumn<string>("TargetUnit", "CheckInPlans", type: "character varying(40)", nullable: true);
        migration.AddColumn<string>("EvidenceType", "CheckInPlans", type: "character varying(16)", nullable: true);
        migration.AddColumn<int>("EvidenceMaxBytes", "CheckInPlans", type: "integer", nullable: true);
        // Old migrations allowed arbitrary plan data. Preserve existing rows while enforcing new writes.
        migration.Sql("""
            ALTER TABLE "CheckInPlans" ADD CONSTRAINT "CK_CheckInPlans_Configuration" CHECK (
            "Version" > 0 AND (
                ("Method" = 'ManualConfirmation' AND "TargetCount" IS NULL AND "TargetDurationSeconds" IS NULL
                    AND "TargetUnit" IS NULL AND "EvidenceType" IS NULL AND "EvidenceMaxBytes" IS NULL)
                OR
                ("Method" IN ('Timed', 'Timer') AND "TargetDurationSeconds" IS NOT NULL AND "TargetDurationSeconds" > 0
                    AND "TargetCount" IS NULL AND "TargetUnit" IS NULL AND "EvidenceType" IS NULL AND "EvidenceMaxBytes" IS NULL)
                OR
                ("Method" = 'Count' AND "TargetCount" IS NOT NULL AND "TargetCount" > 0
                    AND nullif(btrim("TargetUnit"), '') IS NOT NULL
                    AND "TargetDurationSeconds" IS NULL AND "EvidenceType" IS NULL AND "EvidenceMaxBytes" IS NULL)
                OR
                ("Method" = 'Evidence' AND "EvidenceType" IS NOT NULL AND "EvidenceType" IN ('Image', 'Text')
                    AND "EvidenceMaxBytes" IS NOT NULL AND "EvidenceMaxBytes" > 0
                    AND "TargetCount" IS NULL AND "TargetDurationSeconds" IS NULL AND "TargetUnit" IS NULL)
            )) NOT VALID;
            """);
    }

    protected override void Down(MigrationBuilder migration)
    {
        migration.DropCheckConstraint("CK_CheckInPlans_Configuration", "CheckInPlans");
        migration.DropColumn("EvidenceMaxBytes", "CheckInPlans");
        migration.DropColumn("EvidenceType", "CheckInPlans");
        migration.DropColumn("TargetUnit", "CheckInPlans");
        migration.DropTable("HabitSchedules");
        migration.DropCheckConstraint("CK_Habits_Visibility", "Habits");
        migration.DropColumn("CreationHash", "Habits");
        migration.DropColumn("Visibility", "Habits");
        migration.DropColumn("Goal", "Habits");
    }
}
