using HabitRaid.Api.Modules.CheckIns.Domain;
using HabitRaid.Api.Modules.Habits.Domain;
using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Modules.Raids.Domain;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Persistence;

public sealed partial class HabitRaidDbContext
{
    public DbSet<DailyCheckIn> DailyCheckIns => Set<DailyCheckIn>();
    internal DbSet<CountIncrement> CountIncrements => Set<CountIncrement>();
    public DbSet<ActionPointAccount> ActionPointAccounts => Set<ActionPointAccount>();
    public DbSet<ActionPointLedgerEntry> ActionPointLedgerEntries => Set<ActionPointLedgerEntry>();
    internal DbSet<RaidIncomeAllocation> RaidIncomeAllocations => Set<RaidIncomeAllocation>();
    public DbSet<CheckInTimer> CheckInTimers => Set<CheckInTimer>();

    private static void ConfigureCheckIns(ModelBuilder model)
    {
        model.Entity<Habit>().HasAlternateKey(habit => new { habit.Id, habit.AccountId });
        model.Entity<CheckInPlan>().HasAlternateKey(plan => new { plan.HabitId, plan.Version });
        model.Entity<CountIncrement>(step =>
        {
            step.ToTable("CountIncrements", table =>
                table.HasCheckConstraint("CK_CountIncrements_ActualValue", """ "ActualValue" BETWEEN 1 AND 100000 """));
            step.HasKey(x => new { x.AccountId, x.RequestId });
            step.HasOne<Habit>().WithMany().HasForeignKey(x => new { x.HabitId, x.AccountId })
                .HasPrincipalKey(h => new { h.Id, h.AccountId }).OnDelete(DeleteBehavior.Cascade);
            step.HasOne<CheckInPlan>().WithMany().HasForeignKey(x => new { x.HabitId, x.PlanVersion })
                .HasPrincipalKey(p => new { p.HabitId, p.Version }).OnDelete(DeleteBehavior.Cascade);
            step.HasIndex(x => new { x.HabitId, x.PlanVersion, x.CheckInDate, x.ActualValue })
                .IsUnique().HasFilter(""" "Open" """);
        });
        model.Entity<DailyCheckIn>(record =>
        {
            record.ToTable("DailyCheckIns", table =>
            {
                table.HasCheckConstraint("CK_DailyCheckIns_Status", """ "Status" IN ('Valid', 'Withdrawn') """);
                table.HasCheckConstraint("CK_DailyCheckIns_Measurement", """
                    "ActualValue" >= "TargetValue" AND "TargetValue" > 0
                    AND (("Method" = 'Count' AND "Unit" IS NOT NULL AND "TimerId" IS NULL)
                      OR ("Method" = 'Review' AND "Unit" = '次' AND "TimerId" IS NULL AND "Status" = 'Valid')
                      OR ("Method" = 'Timer' AND "Unit" IS NULL AND "TimerId" IS NOT NULL))
                    """);
                table.HasCheckConstraint("CK_DailyCheckIns_Submission", """
                    "BalanceAfterSubmit" >= 0 AND "RuleVersion" > 0 AND (
                        ("Method" <> 'Review' AND "WeeklyTargetDays" BETWEEN 1 AND 7
                            AND "AchievedDaysAfterSubmit" BETWEEN 1 AND 7 AND "PointsAwarded" > 0)
                        OR ("Method" = 'Review' AND "WeeklyTargetDays" > 0
                            AND "AchievedDaysAfterSubmit" > 0 AND "PointsAwarded" IN (0, 1)))
                    """);
            });
            record.HasKey(value => value.Id);
            record.Property(value => value.Id).ValueGeneratedNever();
            record.Property(value => value.Method).HasMaxLength(40);
            record.Property(value => value.Status).HasMaxLength(16);
            record.Property(value => value.Unit).HasMaxLength(40);
            record.HasAlternateKey(value => new { value.Id, value.AccountId });
            record.HasOne<Habit>().WithMany().HasForeignKey(value => new { value.HabitId, value.AccountId })
                .HasPrincipalKey(habit => new { habit.Id, habit.AccountId }).OnDelete(DeleteBehavior.Restrict);
            record.HasOne<CheckInPlan>().WithMany().HasForeignKey(value => new { value.HabitId, value.PlanVersion })
                .HasPrincipalKey(plan => new { plan.HabitId, plan.Version }).OnDelete(DeleteBehavior.Restrict);
            record.HasOne<CheckInTimer>().WithMany()
                .HasForeignKey(value => new { value.TimerId, value.HabitId, value.PlanVersion })
                .HasPrincipalKey(timer => new { timer.Id, timer.HabitId, timer.PlanVersion }).OnDelete(DeleteBehavior.Restrict);
            record.HasIndex(value => new { value.AccountId, value.RequestId }).IsUnique();
            record.HasIndex(value => new { value.HabitId, value.CheckInDate }).IsUnique()
                .HasFilter(""" "Status" = 'Valid' AND "Method" <> 'Review' """);
            record.HasIndex(value => new { value.HabitId, value.CheckInDate, value.PointsAwarded })
                .IsUnique().HasFilter(""" "Status" = 'Valid' AND "PointsAwarded" > 0 """);
            record.HasIndex(value => value.TimerId).IsUnique();
        });

        model.Entity<ActionPointAccount>(account =>
        {
            account.ToTable("ActionPointAccounts", table =>
                table.HasCheckConstraint("CK_ActionPointAccounts_Balance", """ "Balance" >= 0 """));
            account.HasKey(value => value.AccountId);
            account.HasOne<Account>().WithOne().HasForeignKey<ActionPointAccount>(value => value.AccountId)
                .OnDelete(DeleteBehavior.Restrict);
        });

        model.Entity<ActionPointLedgerEntry>(entry =>
        {
            entry.ToTable("ActionPointLedgerEntries", table =>
            {
                table.HasCheckConstraint("CK_ActionPointLedgerEntries_RaidBalance",
                    """ "RaidBalanceAfter" IS NULL OR ("Reason" = 'RaidAction' AND "RaidBalanceAfter" >= 0) """);
                table.HasCheckConstraint("CK_ActionPointLedgerEntries_Posting",
                    """ "Direction" IN ('Credit', 'Debit') AND "Amount" > 0 AND "RuleVersion" > 0 """);
                table.HasCheckConstraint("CK_ActionPointLedgerEntries_Source", """
                    ("CheckInId" IS NOT NULL AND "RaidRunId" IS NULL AND "RaidActionId" IS NULL AND
                        (("Direction" = 'Credit' AND "Reason" = 'CheckInCompleted') OR
                         ("Direction" = 'Debit' AND "Reason" = 'CheckInWithdrawn')))
                    OR ("CheckInId" IS NULL AND "RaidRunId" IS NOT NULL AND "RaidActionId" IS NOT NULL
                        AND "RaidActionId" <> '00000000-0000-0000-0000-000000000000'
                        AND "Direction" = 'Debit' AND "Reason" = 'RaidAction')
                    """);
            });
            entry.HasKey(value => value.Id);
            entry.HasAlternateKey(value => new { value.Id, value.AccountId });
            entry.HasIndex(value => new { value.AccountId, value.PostedAtUtc, value.Id });
            entry.Property(value => value.Id).ValueGeneratedNever();
            entry.Property(value => value.Direction).HasMaxLength(8);
            entry.Property(value => value.Reason).HasMaxLength(40);
            entry.HasOne<DailyCheckIn>().WithMany().HasForeignKey(value => new { value.CheckInId, value.AccountId })
                .HasPrincipalKey(record => new { record.Id, record.AccountId }).OnDelete(DeleteBehavior.Restrict);
            entry.HasOne<ActionPointAccount>().WithMany().HasForeignKey(value => value.AccountId)
                .OnDelete(DeleteBehavior.Restrict);
            entry.HasIndex(value => new { value.CheckInId, value.Direction }).IsUnique();
            entry.HasOne<RaidRunParticipant>().WithMany()
                .HasForeignKey(value => new { value.RaidRunId, value.AccountId }).OnDelete(DeleteBehavior.Restrict);
            entry.HasIndex(value => value.RaidActionId).IsUnique().HasFilter(""" "RaidActionId" IS NOT NULL """);
        });

        model.Entity<RaidIncomeAllocation>(part =>
        {
            part.ToTable("RaidIncomeAllocations", table => table.HasCheckConstraint(
                "CK_RaidIncomeAllocations_Range", """ "Amount" > 0 AND "CreditOffset" >= 0 """));
            part.HasKey(x => new { x.DebitId, x.CreditId });
            part.HasIndex(x => new { x.CreditId, x.CreditOffset }).IsUnique();
            part.HasOne<ActionPointLedgerEntry>().WithMany()
                .HasForeignKey(x => new { x.DebitId, x.AccountId })
                .HasPrincipalKey(x => new { x.Id, x.AccountId }).OnDelete(DeleteBehavior.Cascade);
            part.HasOne<ActionPointLedgerEntry>().WithMany()
                .HasForeignKey(x => new { x.CreditId, x.AccountId })
                .HasPrincipalKey(x => new { x.Id, x.AccountId }).OnDelete(DeleteBehavior.Cascade);
        });

        model.Entity<CheckInTimer>(timer =>
        {
            timer.ToTable("CheckInTimers", table =>
                table.HasCheckConstraint("CK_CheckInTimers_State", """
                    "StateVersion" > 0 AND "AccumulatedTicks" BETWEEN 0 AND 864000000000
                    AND (("Status" = 'Running' AND "RunningSinceUtc" >= "StartedAtUtc" AND "RunningSinceUtc" IS NOT NULL)
                      OR ("Status" IN ('Paused', 'Completed', 'Expired') AND "RunningSinceUtc" IS NULL))
                    """));
            timer.HasKey(value => value.Id);
            timer.Property(value => value.Id).ValueGeneratedNever();
            timer.Property(value => value.Status).HasConversion<string>().HasMaxLength(16);
            timer.HasAlternateKey(value => new { value.Id, value.HabitId, value.PlanVersion });
            timer.HasOne<Habit>().WithMany().HasForeignKey(value => new { value.HabitId, value.AccountId })
                .HasPrincipalKey(habit => new { habit.Id, habit.AccountId }).OnDelete(DeleteBehavior.Restrict);
            timer.HasOne<CheckInPlan>().WithMany().HasForeignKey(value => new { value.HabitId, value.PlanVersion })
                .HasPrincipalKey(plan => new { plan.HabitId, plan.Version }).OnDelete(DeleteBehavior.Restrict);
            timer.HasIndex(value => new { value.HabitId, value.StartRequestId }).IsUnique();
            timer.HasIndex(value => value.HabitId).IsUnique().HasFilter(""" "Status" IN ('Running', 'Paused') """);
        });
    }
}
