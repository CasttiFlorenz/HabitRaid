using System.Net;
using System.Text.Json;
using HabitRaid.Api.Modules.Agent.Application;
using HabitRaid.Api.Modules.Agent.Domain;
using HabitRaid.Api.Modules.Agent.Infrastructure;
using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Persistence;
using Microsoft.AspNetCore.DataProtection;
using Microsoft.EntityFrameworkCore;
using Microsoft.Extensions.Configuration;

internal sealed class TestAgentEndpoint(IConfiguration config) : IAgentEndpointSource
{
    public Task<OpenAiAgentTransport.Endpoint> ResolveAsync(Guid account, CancellationToken ct) =>
        Task.FromResult(new OpenAiAgentTransport.Endpoint(config["Agent:BaseUrl"] ?? "https://example.test/v1",
            config["Agent:ApiKey"]!, config["Agent:Model"]!, config["Agent:Protocol"] ?? "responses"));
}

internal static class AgentSettingsTests
{
    internal static async Task RunAsync(HabitRaidDbContext db, Guid owner, Guid other,
        IConfiguration config, PlanCandidate plan)
    {
        static void Check(bool condition)
        {
            if (!condition) throw new Exception("Personal model settings assertion failed");
        }

        var settings = new AgentSettingsService(db, new EphemeralDataProtectionProvider(), config);
        const string key = "private-test-credential";
        Check(await settings.SaveAsync(owner, new() { Model = "https://other.test" }, default) == "invalid_agent_settings");
        Check(await settings.SaveAsync(owner, new() { Model = "choose-me" }, default) == "personal_key_required");
        Check(await settings.SaveAsync(owner, new() { Model = "first", ApiKey = key }, default) == null);
        Check(await settings.SaveAsync(owner, new() { Model = "choose-me" }, default) == null);
        var view = await settings.ReadAsync(owner, default);
        Check(view is { Model: "choose-me", HasPersonalKey: true, IsDefault: false });
        Check(!JsonSerializer.Serialize(view).Contains(key));
        Check(!(await db.AgentSettings.AsNoTracking().SingleAsync()).ProtectedApiKey.Contains(key));
        Check((await settings.ReadAsync(other, default)).IsDefault);
        foreach (var blocked in new[] { "https://localhost/", "https://192.168.1.1", "https://[::1]",
            "https://[::ffff:127.0.0.1]/", "https://169.254.169.254", "https://[fd00::1]",
            "http://public.example", "https://user@public.example", "https://public.example/v1?k=secret",
            "https://public.example/v1#x", "https://127.1", "https://10.0.0.1" })
            Check(AgentGateway.Normalize(blocked, null) == null);
        Check(AgentGateway.IsPublic(IPAddress.Parse("8.8.8.8")));
        Check(!AgentGateway.IsPublic(IPAddress.Parse("fe80::1")));
        var calls = 0;
        using var client = new HttpClient(new StubHandler(async request =>
        {
            Check(request.RequestUri?.AbsoluteUri == "https://agi.tongji.edu.cn/v1/chat/completions");
            Check(request.Headers.Authorization?.Parameter == key);
            using var body = JsonDocument.Parse(await request.Content!.ReadAsStringAsync());
            Check(body.RootElement.GetProperty("model").GetString() == "choose-me");
            var content = ++calls switch
            {
                1 => """{"topic":""}""",
                2 => JsonSerializer.Serialize(plan, JsonSerializerOptions.Web),
                _ => """{"advice":[{"code":"h1","text":"提前在周初留出时间。","suggestedTarget":3}]}"""
            };
            return new HttpResponseMessage(HttpStatusCode.OK)
            {
                Content = new StringContent(JsonSerializer.Serialize(new { choices = new[] { new { message = new { content } } } }))
            };
        }));
        var preview = new AgentPreviewService(new OpenAiPlanCandidateProvider(client, settings));
        Check(await preview.PreviewAsync(new(Guid.NewGuid(), "read", null, "count", null), default, other)
            is { Status: 400, ErrorCode: "agent_settings_required" } && calls == 0);
        Check((await preview.PreviewAsync(new(Guid.NewGuid(), "read", null, "count", null), default, owner)).Status == 200);
        var weekly = new WeeklyReportAdviceService(new OpenAiWeeklyAdviceProvider(client, settings));
        var start = new DateOnly(2026, 12, 14);
        var stats = new WeekStatistics(start, start.AddDays(7), [new(Guid.NewGuid(), "read", 5, "天", 2)]);
        Check((await weekly.GenerateAsync(stats, default, owner)).Status == "Completed" && calls == 3);
        Check((await weekly.GenerateAsync(stats, default, other)).Status == "Failed" && calls == 3);
        var store = new WeeklyReportStore(db, TimeProvider.System);
        var week = WeeklyReportScheduler.LastClosedWeek(DateTimeOffset.UtcNow);
        Check((await store.CandidatesAsync(week, default)).Length == 0); // New habit belongs to this week.
        var service = new WeeklyReportService(store, new CheckInService(db, TimeProvider.System),
            TimeProvider.System, settings);
        Check(service.TryWeek(week.ToString("yyyy-MM-dd"), out _, true));
        Check(service.TryWeek(week.AddDays(7).ToString("yyyy-MM-dd"), out _, false));
        Check(!service.TryWeek(week.AddDays(7).ToString("yyyy-MM-dd"), out _, true));
        Check(!service.TryWeek(week.AddDays(14).ToString("yyyy-MM-dd"), out _, false));
        var eligible = week.AddDays(7);
        Check((await store.CandidatesAsync(eligible, default)).SequenceEqual([owner]));
        var saved = new WeeklyReport
        {
            AccountId = owner, WeekStart = eligible, StatisticsJson = JsonSerializer.Serialize(stats),
            Status = "Failed", AttemptId = Guid.NewGuid(), UpdatedAt = DateTimeOffset.UtcNow
        };
        db.WeeklyReports.Add(saved);
        await db.SaveChangesAsync();
        Check((await store.CandidatesAsync(eligible, default)).Length == 0);
        db.WeeklyReports.Remove(saved);
        await db.SaveChangesAsync();
        const string gateway = "https://custom.example/v1";
        foreach (var replacement in new[] { null, key })
            Check(await settings.SaveAsync(owner, new() { BaseUrl = gateway, Model = "second", ApiKey = replacement },
                default) == "new_key_required");
        Check((await settings.ResolveAsync(owner, default)).BaseUrl == "https://agi.tongji.edu.cn/v1");
        Check(await settings.SaveAsync(owner, new() { BaseUrl = gateway + "/", Model = "second", ApiKey = "new-private-key" },
            default) == null);
        Check(await settings.ResolveAsync(owner, default) is
            { BaseUrl: gateway, Key: "new-private-key", Model: "second", Protocol: "chat_completions" });
        Check(await settings.SaveAsync(owner, new() { Model = "test-model", ClearApiKey = true }, default) == null);
        Check((await settings.ReadAsync(owner, default)).IsDefault);
        Check(await settings.SaveAsync(owner, new() { Model = "test-model", ApiKey = key }, default) == null);
        Check(await settings.SaveAsync(owner, null, default) == null);
        Check(!await db.AgentSettings.AnyAsync());
        Check(await preview.PreviewAsync(new(Guid.NewGuid(), "read", null, "count", null), default, owner)
            is { Status: 400, ErrorCode: "agent_settings_required" } && calls == 3);
        Console.WriteLine("Personal model isolation, encrypted storage, preview, weekly report and reset tests passed.");
    }
}
