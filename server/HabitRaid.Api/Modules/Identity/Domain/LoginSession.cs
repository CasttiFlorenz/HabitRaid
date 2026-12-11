namespace HabitRaid.Api.Modules.Identity.Domain;

public sealed class LoginSession
{
    public Guid Id { get; init; }
    public Guid AccountId { get; init; }
    public DateTime StartedAtUtc { get; init; }
    public DateTime? EndedAtUtc { get; set; }
    public string? RefreshTokenHash { get; set; }
    public DateTime? RefreshRotatedAtUtc { get; set; }
}
