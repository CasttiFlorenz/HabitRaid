namespace HabitRaid.Api.Modules.Agent.Domain;

internal sealed class AccountAgentSettings
{
    public const string DefaultBaseUrl = "https://agi.tongji.edu.cn/v1";
    public string BaseUrl { get; set; } = DefaultBaseUrl;
    public Guid AccountId { get; set; }
    public required string Model { get; set; }
    public required string ProtectedApiKey { get; set; }
}
