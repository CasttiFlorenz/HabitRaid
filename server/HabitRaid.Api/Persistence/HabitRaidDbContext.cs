using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Modules.Identity.Infrastructure;
using HabitRaid.Api.Modules.Habits.Domain;
using HabitRaid.Api.Modules.Agent.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Persistence;

public sealed partial class HabitRaidDbContext(DbContextOptions<HabitRaidDbContext> options)
    : DbContext(options)
{
    public DbSet<Account> Accounts => Set<Account>();
    public DbSet<LoginSession> LoginSessions => Set<LoginSession>();
    public DbSet<Habit> Habits => Set<Habit>();
    public DbSet<CheckInPlan> CheckInPlans => Set<CheckInPlan>();
    public DbSet<AgentDraft> AgentDrafts => Set<AgentDraft>();
    public DbSet<AgentTask> AgentTasks => Set<AgentTask>();

    internal DbSet<RegistrationCode> RegistrationCodes => Set<RegistrationCode>();

    protected override void OnModelCreating(ModelBuilder model)
    {
        model.ConfigureAccountLifecycle();
        ConfigureProfiles(model);
        ConfigureExperience(model);
        ConfigureSquads(model);
        ConfigureRaids(model);
        ConfigureRaidActions(model);
        ConfigureSettlementOutputs(model);
        ConfigureCharacters(model);
        ConfigureRaidNights(model);
        ConfigureCheckIns(model);
        ConfigureRaidTargets(model);
        model.Entity<RegistrationCode>().HasKey(code => code.Email);
        model.Entity<RegistrationCode>().Property(code => code.Email).HasMaxLength(254);
        model.Entity<Account>().HasIndex(account => account.Email).IsUnique();
        model.Entity<Account>().Property(account => account.Email).HasMaxLength(254);

        model.Entity<LoginSession>(session =>
        {
            session.ToTable("LoginSessions");
            session.HasKey(value => value.Id);
            session.Property(value => value.Id).ValueGeneratedNever();
            session.Property(value => value.StartedAtUtc).HasColumnType("timestamp with time zone");
            session.Property(value => value.EndedAtUtc).HasColumnType("timestamp with time zone");
            session.Property(value => value.RefreshTokenHash).HasMaxLength(64);
            session.Property(value => value.RefreshRotatedAtUtc).HasColumnType("timestamp with time zone");
            session.HasOne<Account>().WithMany().HasForeignKey(value => value.AccountId)
                .OnDelete(DeleteBehavior.Restrict);
            session.HasIndex(value => value.AccountId);
        });

        model.Entity<Habit>(habit =>
        {
            habit.ToTable("Habits", table =>
            {
                if (Database.IsNpgsql())
                    table.HasCheckConstraint("CK_Habits_Reminder", "(NOT \"ReminderEnabled\" OR \"ReminderTime\" IS NOT NULL) AND (\"ReminderTime\" IS NULL OR \"ReminderTime\" ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$')");
                table.HasCheckConstraint("CK_Habits_Visibility", "\"Visibility\" IN ('Private', 'Summary', 'Detail')");
            });
            habit.Property(value => value.ReminderEnabled).HasDefaultValue(false).IsRequired();
            habit.Property(value => value.ReminderTime).HasMaxLength(5);
            habit.Property(value => value.Visibility).HasMaxLength(16).HasDefaultValue("Private").IsRequired();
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
            plan.ToTable("CheckInPlans", table => table.HasCheckConstraint(
                "CK_CheckInPlans_WeeklyTargetDays", "\"WeeklyTargetDays\" BETWEEN 1 AND 7"));
            plan.HasKey(value => value.Id);
            plan.Property(value => value.Id).ValueGeneratedNever();
            plan.Property(value => value.Method).HasMaxLength(40).IsRequired();
            plan.Property(value => value.TargetUnit).HasMaxLength(40);
            plan.Property(value => value.CreatedAtUtc).HasColumnType("timestamp with time zone");
            plan.HasOne<Habit>().WithMany().HasForeignKey(value => value.HabitId)
                .OnDelete(DeleteBehavior.Restrict);
            plan.HasIndex(value => new { value.HabitId, value.Version }).IsUnique();
            plan.HasIndex(value => new { value.HabitId, value.RequestId }).IsUnique();
        });

        model.Entity<AgentTask>(task =>
        {
            task.ToTable("AgentTasks");
            task.HasKey(value => value.Id);
            task.Property(value => value.Id).ValueGeneratedNever();
            task.Property(value => value.InputHash).HasMaxLength(64).IsRequired();
            task.Property(value => value.Status).HasMaxLength(32).IsRequired();
            task.Property(value => value.ErrorCode).HasMaxLength(64);
            task.Property(value => value.CreatedAtUtc).HasColumnType("timestamp with time zone");
            task.Property(value => value.CompletedAtUtc).HasColumnType("timestamp with time zone");
            task.Property<int?>("InputTokens");
            task.Property<int?>("OutputTokens");
            task.Property<decimal?>("CostCny").HasPrecision(10, 6);
            task.HasOne<Account>().WithMany().HasForeignKey(value => value.AccountId).OnDelete(DeleteBehavior.Restrict);
            task.HasOne<Habit>().WithMany().HasForeignKey(value => value.HabitId).OnDelete(DeleteBehavior.Restrict);
            task.HasIndex(value => new { value.AccountId, value.RequestId }).IsUnique();
        });

        model.Entity<AgentDraft>(draft =>
        {
            draft.ToTable("AgentDrafts");
            draft.HasKey(value => value.Id);
            draft.Property(value => value.Id).ValueGeneratedNever();
            draft.Property(value => value.Status).HasMaxLength(32).IsRequired();
            draft.Property(value => value.RecommendationJson).HasColumnType("jsonb").IsRequired();
            draft.Property(value => value.CreatedAtUtc).HasColumnType("timestamp with time zone");
            draft.HasOne<Account>().WithMany().HasForeignKey(value => value.AccountId).OnDelete(DeleteBehavior.Restrict);
            draft.HasOne<Habit>().WithMany().HasForeignKey(value => value.HabitId).OnDelete(DeleteBehavior.Restrict);
            draft.HasIndex(value => new { value.HabitId, value.Version }).IsUnique();
            draft.HasIndex(value => new { value.AccountId, value.RequestId }).IsUnique();
        });
    }
}
