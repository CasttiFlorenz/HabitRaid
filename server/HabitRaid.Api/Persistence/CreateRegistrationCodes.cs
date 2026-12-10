using Microsoft.EntityFrameworkCore.Infrastructure;
using Microsoft.EntityFrameworkCore.Migrations;

namespace HabitRaid.Api.Persistence;

[DbContext(typeof(HabitRaidDbContext))]
[Migration("20261207000100_CreateRegistrationCodes")]
public sealed class CreateRegistrationCodes : Migration
{
    protected override void Up(MigrationBuilder migration)
    {
        migration.CreateTable("RegistrationCodes", columns => new
        {
            Email = columns.Column<string>(maxLength: 254, nullable: false),
            Id = columns.Column<Guid>(nullable: false),
            Digest = columns.Column<string>(nullable: false),
            IssuedAt = columns.Column<DateTimeOffset>(nullable: false),
            AttemptsLeft = columns.Column<int>(nullable: false)
        }, constraints: constraints => constraints.PrimaryKey("PK_RegistrationCodes", code => code.Email));
    }

    protected override void Down(MigrationBuilder migration) => migration.DropTable("RegistrationCodes");
}
