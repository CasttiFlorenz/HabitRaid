namespace HabitRaid.Api.Modules.Identity.Domain;

internal sealed class PasswordReset
{
    public Guid AccountId { get; init; }
    public required string TokenDigest { get; set; }
    public DateTimeOffset IssuedAtUtc { get; set; }
}

internal sealed class AccountDeletionRequest
{
    public Guid AccountId { get; init; }
    public DateTimeOffset RequestedAtUtc { get; set; }
    public DateTimeOffset DeadlineUtc { get; set; }
    public DateTimeOffset? CancelledAtUtc { get; set; }
}

internal sealed class AccountDeletionAudit
{
    public Guid Id { get; init; }
    public DateOnly CompletedOnUtc { get; init; }
}
