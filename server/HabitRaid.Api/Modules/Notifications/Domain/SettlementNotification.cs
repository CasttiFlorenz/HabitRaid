namespace HabitRaid.Api.Modules.Notifications.Domain;

internal enum DeliveryStatus { Pending, Retry, Delivered }

internal sealed class SettlementNotification
{
    public Guid Id { get; init; }
    public Guid RaidRunId { get; init; }
    public Guid AccountId { get; init; }
    // Logical report target. The client resolves this together with RaidRunId.
    public string Target { get; init; } = "raid-report";
    public DeliveryStatus Status { get; set; }
    public int Attempts { get; set; }
    public DateTimeOffset? LastAttemptAtUtc { get; set; }
    public DateTimeOffset? NextAttemptAtUtc { get; set; }
}
