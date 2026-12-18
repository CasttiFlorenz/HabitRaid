namespace HabitRaid.Api.Modules.CheckIns.Domain;

public sealed class DailyCheckIn
{
    public Guid Id { get; init; }
    public Guid AccountId { get; init; }
    public Guid HabitId { get; init; }
    public int PlanVersion { get; init; }
    public string Visibility { get; init; } = "Private";
    public Guid RequestId { get; init; }
    public DateOnly CheckInDate { get; init; }
    public DateTime SubmittedAtUtc { get; init; }
    public string Status { get; set; } = "Valid";
    public DateTime? SettledAtUtc { get; set; }
    public required string Method { get; init; }
    public int ActualValue { get; init; }
    public int TargetValue { get; init; }
    public string? Unit { get; init; }
    public Guid? TimerId { get; init; }
    public int WeeklyTargetDays { get; init; }
    public int AchievedDaysAfterSubmit { get; init; }
    public long BalanceAfterSubmit { get; init; }
    public int PointsAwarded { get; init; }
    public int RuleVersion { get; init; }
}

public sealed class ActionPointAccount
{
    public Guid AccountId { get; init; }
    public long Balance { get; set; }
}

public sealed class ActionPointLedgerEntry
{
    public Guid Id { get; init; }
    public Guid AccountId { get; init; }
    public Guid? CheckInId { get; init; }
    public Guid? RaidRunId { get; init; }
    public long? RaidBalanceAfter { get; init; }
    public Guid? RaidActionId { get; init; }
    public required string Direction { get; init; }
    public int Amount { get; init; }
    public int RuleVersion { get; init; }
    public required string Reason { get; init; }
    public DateTime PostedAtUtc { get; init; }
}

// One row per debit/credit pair. Offset counts points previously used from this credit.
internal sealed class RaidIncomeAllocation
{
    public Guid DebitId { get; init; }
    public Guid CreditId { get; init; }
    public Guid AccountId { get; init; }
    public int CreditOffset { get; init; }
    public int Amount { get; init; }
}

public sealed class CheckInTimer
{
    public Guid Id { get; init; }
    public Guid AccountId { get; init; }
    public Guid HabitId { get; init; }
    public int PlanVersion { get; init; }
    public Guid StartRequestId { get; init; }
    public DateTime StartedAtUtc { get; init; }
    public DateTime? RunningSinceUtc { get; set; }
    public long AccumulatedTicks { get; set; }
    public int StateVersion { get; set; } = 1;
    public TimerStatus Status { get; set; } = TimerStatus.Running;
}

public enum TimerStatus
{
    Running,
    Paused,
    Completed,
    Expired
}
