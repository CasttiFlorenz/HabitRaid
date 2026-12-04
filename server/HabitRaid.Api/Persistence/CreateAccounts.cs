using Microsoft.EntityFrameworkCore.Infrastructure;
using Microsoft.EntityFrameworkCore.Migrations;

namespace HabitRaid.Api.Persistence;

[DbContext(typeof(HabitRaidDbContext))]
[Migration("20261130000100_CreateAccounts")]
public sealed class CreateAccounts : Migration
{
    protected override void Up(MigrationBuilder migration)
    {
        migration.CreateTable("Accounts", columns => new
        {
            Id = columns.Column<Guid>(type: "uuid", nullable: false),
            Email = columns.Column<string>(type: "character varying(254)", nullable: false),
            PasswordHash = columns.Column<string>(type: "text", nullable: false)
        }, constraints: constraints => constraints.PrimaryKey("PK_Accounts", account => account.Id));
        migration.CreateIndex("IX_Accounts_Email", "Accounts", "Email", unique: true);
    }

    protected override void Down(MigrationBuilder migration) => migration.DropTable("Accounts");
}
