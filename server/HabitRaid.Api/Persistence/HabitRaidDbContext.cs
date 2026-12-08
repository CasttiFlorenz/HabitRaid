using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Modules.Habits.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Persistence;

public sealed class HabitRaidDbContext(DbContextOptions<HabitRaidDbContext> options)
    : DbContext(options)
{
    public DbSet<Account> Accounts => Set<Account>();
    public DbSet<LoginSession> LoginSessions => Set<LoginSession>();
    public DbSet<Habit> Habits => Set<Habit>();
    public DbSet<CheckInPlan> CheckInPlans => Set<CheckInPlan>();

    protected override void OnModelCreating(ModelBuilder model)
    {
        model.Entity<Account>(account =>
        {
            account.ToTable("Accounts", table => table.HasCheckConstraint(
                "CK_Accounts_Email_Canonical", "\"Email\" = lower(btrim(\"Email\")) AND length(\"Email\") > 0"));
            account.HasKey(value => value.Id);
            account.Property(value => value.Id).ValueGeneratedNever();
            account.Property(value => value.Email).HasMaxLength(254).IsRequired();
            account.Property(value => value.PasswordHash).IsRequired();
            account.HasIndex(value => value.Email).IsUnique();
        });

        model.Entity<LoginSession>(session =>
        {
            session.ToTable("LoginSessions", table => table.HasCheckConstraint(
                "CK_LoginSessions_EndedAfterStarted",
                "\"EndedAtUtc\" IS NULL OR \"EndedAtUtc\" >= \"StartedAtUtc\""));
            session.HasKey(value => value.Id);
            session.Property(value => value.Id).ValueGeneratedNever();
            session.Property(value => value.StartedAtUtc).HasColumnType("timestamp with time zone");
            session.Property(value => value.EndedAtUtc).HasColumnType("timestamp with time zone");
            session.HasOne<Account>().WithMany().HasForeignKey(value => value.AccountId)
                .OnDelete(DeleteBehavior.Restrict);
            session.HasIndex(value => value.AccountId);
        });

        model.Entity<Habit>(habit =>
        {
            habit.ToTable("Habits", table => table.HasCheckConstraint(
                "CK_Habits_Name_NotBlank", "length(btrim(\"Name\")) > 0"));
            habit.HasKey(value => value.Id);
            habit.Property(value => value.Id).ValueGeneratedNever();
            habit.Property(value => value.Name).IsRequired();
            habit.Property(value => value.Status).HasMaxLength(24).HasDefaultValue("Active").IsRequired();
            habit.Property(value => value.CreatedAtUtc).HasColumnType("timestamp with time zone");
            habit.HasOne<Account>().WithMany().HasForeignKey(value => value.AccountId)
                .OnDelete(DeleteBehavior.Restrict);
            habit.HasIndex(value => value.AccountId);
        });

        model.Entity<CheckInPlan>(plan =>
        {
            plan.ToTable("CheckInPlans", table =>
            {
                table.HasCheckConstraint("CK_CheckInPlans_Version_Positive", "\"Version\" > 0");
                table.HasCheckConstraint("CK_CheckInPlans_Method_NotBlank", "length(btrim(\"Method\")) > 0");
                table.HasCheckConstraint("CK_CheckInPlans_TargetCount_Positive",
                    "\"TargetCount\" IS NULL OR \"TargetCount\" > 0");
                table.HasCheckConstraint("CK_CheckInPlans_TargetDurationSeconds_Positive",
                    "\"TargetDurationSeconds\" IS NULL OR \"TargetDurationSeconds\" > 0");
            });
            plan.HasKey(value => value.Id);
            plan.Property(value => value.Id).ValueGeneratedNever();
            plan.Property(value => value.Method).HasMaxLength(40).IsRequired();
            plan.Property(value => value.CreatedAtUtc).HasColumnType("timestamp with time zone");
            plan.HasOne<Habit>().WithMany().HasForeignKey(value => value.HabitId)
                .OnDelete(DeleteBehavior.Restrict);
            plan.HasIndex(value => new { value.HabitId, value.Version }).IsUnique();
        });
    }
}
