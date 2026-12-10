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
    public DbSet<HabitSchedule> HabitSchedules => Set<HabitSchedule>();
    public DbSet<CheckInPlan> CheckInPlans => Set<CheckInPlan>();

    internal DbSet<RegistrationCode> RegistrationCodes => Set<RegistrationCode>();

    protected override void OnModelCreating(ModelBuilder model)
    {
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
            session.HasOne<Account>().WithMany().HasForeignKey(value => value.AccountId)
                .OnDelete(DeleteBehavior.Restrict);
            session.HasIndex(value => value.AccountId);
        });

        model.Entity<Habit>(habit =>
        {
            habit.ToTable("Habits");
            habit.HasKey(value => value.Id);
            habit.Property(value => value.Id).ValueGeneratedNever();
            habit.Property(value => value.Name).IsRequired();
            habit.Property(value => value.Visibility).HasMaxLength(16).HasDefaultValue("Private").IsRequired();
            habit.Property(value => value.Status).HasMaxLength(24).HasDefaultValue("Active").IsRequired();
            habit.Property(value => value.CreationHash).HasMaxLength(64);
            habit.Property(value => value.CreatedAtUtc).HasColumnType("timestamp with time zone");
            habit.HasOne<Account>().WithMany().HasForeignKey(value => value.AccountId)
                .OnDelete(DeleteBehavior.Restrict);
            habit.HasIndex(value => value.AccountId);
        });

        model.Entity<HabitSchedule>(schedule =>
        {
            schedule.ToTable("HabitSchedules");
            schedule.HasKey(value => new { value.HabitId, value.Version });
            schedule.Property(value => value.Type).HasMaxLength(16).IsRequired();
            schedule.Property(value => value.TimeZone).HasMaxLength(100).IsRequired();
            schedule.Property(value => value.EffectiveFromUtc).HasColumnType("timestamp with time zone");
            schedule.HasOne<Habit>().WithMany().HasForeignKey(value => value.HabitId)
                .OnDelete(DeleteBehavior.Restrict);
        });

        model.Entity<CheckInPlan>(plan =>
        {
            plan.ToTable("CheckInPlans");
            plan.HasKey(value => value.Id);
            plan.Property(value => value.Id).ValueGeneratedNever();
            plan.Property(value => value.Method).HasMaxLength(40).IsRequired();
            plan.Property(value => value.TargetUnit).HasMaxLength(40);
            plan.Property(value => value.EvidenceType).HasMaxLength(16);
            plan.Property(value => value.CreatedAtUtc).HasColumnType("timestamp with time zone");
            plan.HasOne<Habit>().WithMany().HasForeignKey(value => value.HabitId)
                .OnDelete(DeleteBehavior.Restrict);
            plan.HasIndex(value => new { value.HabitId, value.Version }).IsUnique();
        });
    }
}
