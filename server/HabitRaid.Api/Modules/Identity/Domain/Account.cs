
namespace HabitRaid.Api.Modules.Identity.Domain;

public sealed class Account
{
    public Guid Id { get; init; }
    public required string Email { get; init; }
    public string PasswordHash { get; set; } = "";
    public string? Nickname { get; set; }
    public string? Avatar { get; set; }
    // New accounts always supply an explicit zone. Keep existing rows readable
    // without rewriting the historical UTC default or migrating user data.
    public const string ProfileTimeZone = "Asia/Shanghai";
    public string TimeZone { get; set; } = ProfileTimeZone;
}
