using Microsoft.EntityFrameworkCore.Infrastructure;
using Microsoft.EntityFrameworkCore.Migrations;

namespace HabitRaid.Api.Persistence;

[DbContext(typeof(HabitRaidDbContext))]
[Migration("20261208000300_CreateHabitsAndPlans")]
public sealed class CreateHabitsAndPlans : Migration
{
    protected override void Up(MigrationBuilder migration)
    {
        migration.CreateTable("Habits", columns => new
        {
            Id = columns.Column<Guid>(type: "uuid", nullable: false),
            AccountId = columns.Column<Guid>(type: "uuid", nullable: false),
            Name = columns.Column<string>(type: "text", nullable: false),
            Status = columns.Column<string>(type: "character varying(24)", nullable: false, defaultValue: "Active"),
            CreatedAtUtc = columns.Column<DateTime>(type: "timestamp with time zone", nullable: false)
        }, constraints: constraints =>
        {
            constraints.PrimaryKey("PK_Habits", habit => habit.Id);
            constraints.ForeignKey("FK_Habits_Accounts_AccountId", habit => habit.AccountId,
                "Accounts", "Id", onDelete: ReferentialAction.Restrict);
            constraints.CheckConstraint("CK_Habits_Name_NotBlank", "length(btrim(\"Name\")) > 0");
        });
        migration.CreateIndex("IX_Habits_AccountId", "Habits", "AccountId");

        migration.CreateTable("CheckInPlans", columns => new
        {
            Id = columns.Column<Guid>(type: "uuid", nullable: false),
            HabitId = columns.Column<Guid>(type: "uuid", nullable: false),
            Version = columns.Column<int>(type: "integer", nullable: false),
            Method = columns.Column<string>(type: "character varying(40)", nullable: false),
            TargetCount = columns.Column<int>(type: "integer", nullable: true),
            TargetDurationSeconds = columns.Column<int>(type: "integer", nullable: true),
            CreatedAtUtc = columns.Column<DateTime>(type: "timestamp with time zone", nullable: false)
        }, constraints: constraints =>
        {
            constraints.PrimaryKey("PK_CheckInPlans", plan => plan.Id);
            constraints.ForeignKey("FK_CheckInPlans_Habits_HabitId", plan => plan.HabitId,
                "Habits", "Id", onDelete: ReferentialAction.Restrict);
            constraints.CheckConstraint("CK_CheckInPlans_Version_Positive", "\"Version\" > 0");
            constraints.CheckConstraint("CK_CheckInPlans_Method_NotBlank", "length(btrim(\"Method\")) > 0");
            constraints.CheckConstraint("CK_CheckInPlans_TargetCount_Positive",
                "\"TargetCount\" IS NULL OR \"TargetCount\" > 0");
            constraints.CheckConstraint("CK_CheckInPlans_TargetDurationSeconds_Positive",
                "\"TargetDurationSeconds\" IS NULL OR \"TargetDurationSeconds\" > 0");
        });
        migration.CreateIndex("IX_CheckInPlans_HabitId_Version", "CheckInPlans",
            ["HabitId", "Version"], unique: true);
    }

    protected override void Down(MigrationBuilder migration)
    {
        migration.DropTable("CheckInPlans");
        migration.DropTable("Habits");
    }
}
