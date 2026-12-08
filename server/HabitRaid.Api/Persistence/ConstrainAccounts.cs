using Microsoft.EntityFrameworkCore.Infrastructure;
using Microsoft.EntityFrameworkCore.Migrations;

namespace HabitRaid.Api.Persistence;

[DbContext(typeof(HabitRaidDbContext))]
[Migration("20261208000100_ConstrainAccounts")]
public sealed class ConstrainAccounts : Migration
{
    protected override void Up(MigrationBuilder migration)
    {
        // Registrations have always stored canonical emails. Normalize any legacy rows
        // before adding the constraint; a collision aborts without changing the old data.
        migration.Sql("UPDATE \"Accounts\" SET \"Email\" = lower(btrim(\"Email\")) WHERE \"Email\" <> lower(btrim(\"Email\"))");
        migration.AddCheckConstraint(
            name: "CK_Accounts_Email_Canonical",
            table: "Accounts",
            sql: "\"Email\" = lower(btrim(\"Email\")) AND length(\"Email\") > 0");
    }

    protected override void Down(MigrationBuilder migration) =>
        migration.DropCheckConstraint("CK_Accounts_Email_Canonical", "Accounts");
}
