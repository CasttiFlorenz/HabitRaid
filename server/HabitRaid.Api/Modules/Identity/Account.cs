namespace HabitRaid.Api.Modules.Identity;

public sealed class Account
{
    public Guid Id { get; init; }
    public required string Email { get; init; }
    public string PasswordHash { get; set; } = "";
}
