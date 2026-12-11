using Microsoft.EntityFrameworkCore.Infrastructure;
using Microsoft.EntityFrameworkCore.Migrations;

namespace HabitRaid.Api.Persistence;

[DbContext(typeof(HabitRaidDbContext))]
[Migration("20261211000100_AddAgentDrafts")]
public sealed class AddAgentDrafts : Migration
{
    protected override void Up(MigrationBuilder migration)
    {
        migration.CreateTable("AgentTasks", columns => new
        {
            Id = columns.Column<Guid>(type: "uuid", nullable: false),
            AccountId = columns.Column<Guid>(type: "uuid", nullable: false),
            HabitId = columns.Column<Guid>(type: "uuid", nullable: false),
            RequestId = columns.Column<Guid>(type: "uuid", nullable: false),
            InputHash = columns.Column<string>(type: "character varying(64)", nullable: false),
            Status = columns.Column<string>(type: "character varying(32)", nullable: false),
            ErrorCode = columns.Column<string>(type: "character varying(64)", nullable: true),
            DraftId = columns.Column<Guid>(type: "uuid", nullable: true),
            CreatedAtUtc = columns.Column<DateTime>(type: "timestamp with time zone", nullable: false),
            CompletedAtUtc = columns.Column<DateTime>(type: "timestamp with time zone", nullable: true),
            InputTokens = columns.Column<int>(type: "integer", nullable: true),
            OutputTokens = columns.Column<int>(type: "integer", nullable: true),
            CostCny = columns.Column<decimal>(type: "numeric(10,6)", nullable: true)
        }, constraints: constraints =>
        {
            constraints.PrimaryKey("PK_AgentTasks", task => task.Id);
            constraints.ForeignKey("FK_AgentTasks_Accounts_AccountId", task => task.AccountId,
                "Accounts", "Id", onDelete: ReferentialAction.Restrict);
            constraints.ForeignKey("FK_AgentTasks_Habits_HabitId", task => task.HabitId,
                "Habits", "Id", onDelete: ReferentialAction.Restrict);
        });
        migration.CreateIndex("IX_AgentTasks_AccountId_RequestId", "AgentTasks",
            ["AccountId", "RequestId"], unique: true);

        migration.CreateTable("AgentDrafts", columns => new
        {
            Id = columns.Column<Guid>(type: "uuid", nullable: false),
            AccountId = columns.Column<Guid>(type: "uuid", nullable: false),
            HabitId = columns.Column<Guid>(type: "uuid", nullable: false),
            RequestId = columns.Column<Guid>(type: "uuid", nullable: false),
            Version = columns.Column<int>(type: "integer", nullable: false),
            Status = columns.Column<string>(type: "character varying(32)", nullable: false),
            HabitVersion = columns.Column<int>(type: "integer", nullable: false),
            RuleVersion = columns.Column<int>(type: "integer", nullable: false),
            RecommendationJson = columns.Column<string>(type: "jsonb", nullable: false),
            CreatedAtUtc = columns.Column<DateTime>(type: "timestamp with time zone", nullable: false)
        }, constraints: constraints =>
        {
            constraints.PrimaryKey("PK_AgentDrafts", draft => draft.Id);
            constraints.ForeignKey("FK_AgentDrafts_Accounts_AccountId", draft => draft.AccountId,
                "Accounts", "Id", onDelete: ReferentialAction.Restrict);
            constraints.ForeignKey("FK_AgentDrafts_Habits_HabitId", draft => draft.HabitId,
                "Habits", "Id", onDelete: ReferentialAction.Restrict);
        });
        migration.CreateIndex("IX_AgentDrafts_HabitId_Version", "AgentDrafts",
            ["HabitId", "Version"], unique: true);
        migration.CreateIndex("IX_AgentDrafts_AccountId_RequestId", "AgentDrafts",
            ["AccountId", "RequestId"], unique: true);
    }

    protected override void Down(MigrationBuilder migration)
    {
        migration.DropTable("AgentDrafts");
        migration.DropTable("AgentTasks");
    }
}
