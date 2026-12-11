using Microsoft.EntityFrameworkCore.Infrastructure;
using Microsoft.EntityFrameworkCore.Migrations;

namespace HabitRaid.Api.Persistence;

[DbContext(typeof(HabitRaidDbContext))]
[Migration("20261210000100_AddLoginSessionRefresh")]
public sealed class AddLoginSessionRefresh : Migration
{
    protected override void Up(MigrationBuilder migration)
    {
        migration.AddColumn<string>("RefreshTokenHash", "LoginSessions", maxLength: 64, nullable: true);
        migration.AddColumn<DateTime>("RefreshRotatedAtUtc", "LoginSessions",
            type: "timestamp with time zone", nullable: true);
    }

    protected override void Down(MigrationBuilder migration)
    {
        migration.DropColumn("RefreshTokenHash", "LoginSessions");
        migration.DropColumn("RefreshRotatedAtUtc", "LoginSessions");
    }
}
