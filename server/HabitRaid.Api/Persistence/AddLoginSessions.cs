using Microsoft.EntityFrameworkCore.Infrastructure;
using Microsoft.EntityFrameworkCore.Migrations;

namespace HabitRaid.Api.Persistence;

[DbContext(typeof(HabitRaidDbContext))]
[Migration("20261208000200_AddLoginSessions")]
public sealed class AddLoginSessions : Migration
{
    protected override void Up(MigrationBuilder migration)
    {
        migration.CreateTable("LoginSessions", columns => new
        {
            Id = columns.Column<Guid>(type: "uuid", nullable: false),
            AccountId = columns.Column<Guid>(type: "uuid", nullable: false),
            StartedAtUtc = columns.Column<DateTime>(type: "timestamp with time zone", nullable: false),
            EndedAtUtc = columns.Column<DateTime>(type: "timestamp with time zone", nullable: true)
        }, constraints: constraints =>
        {
            constraints.PrimaryKey("PK_LoginSessions", session => session.Id);
            constraints.ForeignKey("FK_LoginSessions_Accounts_AccountId", session => session.AccountId,
                "Accounts", "Id", onDelete: ReferentialAction.Restrict);
            constraints.CheckConstraint("CK_LoginSessions_EndedAfterStarted",
                "\"EndedAtUtc\" IS NULL OR \"EndedAtUtc\" >= \"StartedAtUtc\"");
        });
        migration.CreateIndex("IX_LoginSessions_AccountId", "LoginSessions", "AccountId");
    }

    protected override void Down(MigrationBuilder migration) => migration.DropTable("LoginSessions");
}
