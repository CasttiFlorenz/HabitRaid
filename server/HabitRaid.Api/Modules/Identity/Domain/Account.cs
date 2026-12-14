
namespace HabitRaid.Api.Modules.Identity.Domain;

public sealed class Account
{
    public Guid Id { get; init; }
    public required string Email { get; init; }
    public string PasswordHash { get; set; } = "";
    public string? Nickname { get; set; }
    public string? Avatar { get; set; }
    public string TimeZone { get; set; } = "UTC";
}
