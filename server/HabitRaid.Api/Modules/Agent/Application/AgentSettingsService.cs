using System.Security.Cryptography;
using System.Text.RegularExpressions;
using HabitRaid.Api.Modules.Agent.Domain;
using HabitRaid.Api.Modules.Agent.Infrastructure;
using HabitRaid.Api.Modules.Identity.Infrastructure;
using HabitRaid.Api.Persistence;
using Microsoft.AspNetCore.DataProtection;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Agent.Application;

internal sealed class AgentSettingsInput
{
    public string? Model { get; init; }
    public string? BaseUrl { get; init; }
    public string? ApiKey { get; init; }
    public bool ClearApiKey { get; init; }
}

internal sealed record AgentSettingsView(string Model, string DefaultModel, bool HasPersonalKey, bool IsDefault,
    string BaseUrl, string DefaultBaseUrl);

internal interface IAgentEndpointSource
{
    Task<OpenAiAgentTransport.Endpoint> ResolveAsync(Guid account, CancellationToken ct);
}

internal sealed class AgentSettingsService(HabitRaidDbContext db, IDataProtectionProvider protection,
    IConfiguration configuration, IHostEnvironment? environment = null) : IAgentEndpointSource
{
    private const string DefaultUrl = AccountAgentSettings.DefaultBaseUrl;
    private string? TestGateway => environment?.IsEnvironment("Testing") == true
        ? configuration["Testing:AgentGateway"]?.TrimEnd('/') : null;
    private string DefaultModel => configuration["Agent:Model"]?.Trim() ?? "";
    private IDataProtector Protector(Guid account, string url)
    {
        var original = protection.CreateProtector("HabitRaid.Agent.ApiKey.v1", account.ToString("N"));
        return url == DefaultUrl ? original : original.CreateProtector(url);
    }

    internal async Task<AgentSettingsView> ReadAsync(Guid account, CancellationToken ct)
    {
        var row = await db.AgentSettings.Where(s => s.AccountId == account).Select(s => new { s.Model, s.BaseUrl })
            .SingleOrDefaultAsync(ct);
        return new(row?.Model ?? DefaultModel, DefaultModel, row != null, row == null,
            row?.BaseUrl ?? DefaultUrl, DefaultUrl);
    }

    internal async Task<string?> SaveAsync(Guid account, AgentSettingsInput? input, CancellationToken ct)
    {
        // The settings row may not exist yet. Lock its owner before deciding whether to insert,
        // retain an existing key, switch gateway or remove the configuration.
        await using var tx = await db.Database.BeginTransactionAsync(ct);
        if (db.Database.IsNpgsql() && await AccountLock.AcquireAsync(db, account, ct) == null)
            return "invalid_agent_settings";
        var settings = await db.AgentSettings.SingleOrDefaultAsync(s => s.AccountId == account, ct);
        if (input == null)
        {
            if (settings != null) db.AgentSettings.Remove(settings);
        }
        else
        {
            var model = input.Model?.Trim();
            var key = input.ApiKey?.Trim();
            var url = AgentGateway.Normalize(input.BaseUrl ?? settings?.BaseUrl ?? DefaultUrl, TestGateway);
            if (url == null || model is not { Length: > 0 and <= 128 } || model.Contains("://") ||
                !Regex.IsMatch(model, @"^[A-Za-z0-9][A-Za-z0-9._:/-]*$") ||
                (key is { Length: > 0 } && (input.ClearApiKey || key.Length > 1024 ||
                    key.Any(c => c < '!' || c > '~') || key == model)))
                return "invalid_agent_settings";

            if (input.ClearApiKey)
            {
                if (settings != null) db.AgentSettings.Remove(settings);
            }
            else
            {
                if (settings == null && string.IsNullOrEmpty(key)) return "personal_key_required";
                if (settings != null && settings.BaseUrl != url)
                {
                    if (string.IsNullOrEmpty(key)) return "new_key_required";
                    try
                    {
                        if (Protector(account, settings.BaseUrl).Unprotect(settings.ProtectedApiKey) == key)
                            return "new_key_required";
                    }
                    catch (CryptographicException) { /* A supplied key can replace an unreadable old one. */ }
                }
                var secret = string.IsNullOrEmpty(key) ? settings!.ProtectedApiKey : Protector(account, url).Protect(key);
                if (settings == null)
                    db.AgentSettings.Add(new() { AccountId = account, Model = model, BaseUrl = url, ProtectedApiKey = secret });
                else
                {
                    settings.Model = model;
                    settings.BaseUrl = url;
                    settings.ProtectedApiKey = secret;
                }
            }
        }
        await db.SaveChangesAsync(ct);
        await tx.CommitAsync(ct);
        return null;
    }

    public async Task<OpenAiAgentTransport.Endpoint> ResolveAsync(Guid account, CancellationToken ct)
    {
        var row = await db.AgentSettings.AsNoTracking().SingleOrDefaultAsync(s => s.AccountId == account, ct);
        if (row == null || AgentGateway.Normalize(row.BaseUrl, TestGateway) != row.BaseUrl)
            throw new AgentModelException("agent_settings_required");
        try
        {
            return new(row.BaseUrl, Protector(account, row.BaseUrl).Unprotect(row.ProtectedApiKey), row.Model,
                row.BaseUrl == TestGateway && configuration["Testing:AgentProtocol"] == "responses"
                    ? "responses" : "chat_completions");
        }
        catch (CryptographicException) { throw new AgentModelException("model_key_invalid"); }
    }
}
