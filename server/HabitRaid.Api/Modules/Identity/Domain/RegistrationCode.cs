namespace HabitRaid.Api.Modules.Identity.Domain;

internal sealed class RegistrationCode
{
    public required string Email { get; init; }
    public Guid Id { get; init; }
    public required string Digest { get; init; }
    public DateTimeOffset IssuedAt { get; init; }
    public int AttemptsLeft { get; set; }
}
