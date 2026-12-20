using System.Net;
using System.Text;
using System.Text.Json;
using HabitRaid.Api.Modules.Agent.Application;
using HabitRaid.Api.Modules.Habits.Domain;
using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.Data.Sqlite;
using Microsoft.EntityFrameworkCore;
using Microsoft.EntityFrameworkCore.Infrastructure;
using Microsoft.EntityFrameworkCore.Migrations;
using Microsoft.Extensions.Configuration;

var valid = new PlanCandidate("count", 3, 20, null, "pages", "Read 20 pages",
    "No evidence required", "Remind at 20:00", "Adjust if too difficult", "Fits the reading goal");
Check(PlanCandidateValidator.Validate(valid) is null, "valid candidate");
Check(PlanCandidateValidator.Validate(valid with { WeeklyTargetDays = 8 }) ==
      "invalid_weekly_target", "weekly target boundary");
Check(PlanCandidateValidator.Validate(valid with { TargetCount = null }) ==
      "invalid_count_target", "missing count");
Check(PlanCandidateValidator.Validate(valid with { TargetDurationSeconds = 300 }) ==
      "invalid_count_target", "conflicting targets");
Check(PlanCandidateValidator.Validate(valid with { Rationale = "" }) ==
      "missing_explanation", "missing explanation");
Check(PlanCandidateValidator.Validate(valid with { Method = "evidence" }) ==
      "unsupported_method", "unsupported method");

var previewInput = new GenerateDraftRequest(Guid.NewGuid(), "Read books", null, "count", "pages");
var previews = new AgentPreviewService(new StubProvider(valid));
var preview = await previews.PreviewAsync(previewInput, CancellationToken.None);
var normalized = valid with { Unit = "次" };
Check(preview.Status == 200 && preview.Recommendation == normalized, "preview fixes count unit");
Check((await previews.PreviewAsync(previewInput with { Goal = " " }, CancellationToken.None)).Status == 400,
    "preview requires a goal");
Check((await previews.PreviewAsync(previewInput with { RequestId = Guid.Empty }, CancellationToken.None)).Status == 400,
    "preview validates request id");
Check((await new AgentPreviewService(new StubProvider(valid with { WeeklyTargetDays = 8 }))
    .PreviewAsync(previewInput, CancellationToken.None)).ErrorCode == "invalid_weekly_target", "preview validates model output");
Check((await new AgentPreviewService(new FailingProvider("model_network_forbidden"))
    .PreviewAsync(previewInput, CancellationToken.None)).ErrorCode == "model_network_forbidden", "preview preserves model failures");

var config = new ConfigurationBuilder().AddInMemoryCollection(new Dictionary<string, string?>
{
    ["Agent:ApiKey"] = "test-key", ["Agent:Model"] = "test-model"
}).Build();
string? requestBody = null;
var handler = new StubHandler(async request =>
{
    requestBody = await request.Content!.ReadAsStringAsync();
    Check(request.RequestUri!.AbsolutePath == "/v1/responses", "model route");
    Check(request.Headers.Authorization?.Parameter == "test-key", "server-side key");
    var response = JsonSerializer.Serialize(new
    {
        status = "completed",
        output = new[] { new { type = "message", content = new[] {
            new { type = "output_text", text = JsonSerializer.Serialize(valid) } } } }
    });
    return new HttpResponseMessage(HttpStatusCode.OK)
    { Content = new StringContent(response, Encoding.UTF8, "application/json") };
});
var provider = new OpenAiPlanCandidateProvider(new HttpClient(handler), config);
var generated = await provider.GenerateAsync("Read books", "Evening", "count", "pages",
    CancellationToken.None);
Check(generated.Candidate == normalized, "ignore requested and model-supplied count unit");
Check(!requestBody!.Contains("pages"), "legacy count unit stays out of model input");
var unitless = await provider.GenerateAsync("Read books", null, "count", null, CancellationToken.None);
Check(unitless.Candidate.Unit == "次", "discard model-invented count unit");
Check(requestBody is not null && requestBody.Contains("Read books") &&
      !requestBody.Contains("history", StringComparison.OrdinalIgnoreCase), "minimal model input");
using (var sent = JsonDocument.Parse(requestBody!))
{
    Check(sent.RootElement.GetProperty("text").GetProperty("format")
        .GetProperty("type").GetString() == "json_schema", "strict structured output requested");
    Check(!sent.RootElement.TryGetProperty("tools", out _), "model has no tools");
    Check(!sent.RootElement.TryGetProperty("max_output_tokens", out _), "no token cap");
}

var chatConfig = new ConfigurationBuilder().AddInMemoryCollection(new Dictionary<string, string?>
{
    ["Agent:ApiKey"] = "test-key", ["Agent:Model"] = "test-model",
    ["Agent:BaseUrl"] = "https://example.test/v1", ["Agent:Protocol"] = "chat_completions"
}).Build();
var chatHandler = new StubHandler(async request =>
{
    Check(request.RequestUri!.ToString() == "https://example.test/v1/chat/completions", "chat route");
    var body = await request.Content!.ReadAsStringAsync();
    using var sent = JsonDocument.Parse(body);
    Check(!sent.RootElement.TryGetProperty("tools", out _), "chat has no tools");
    Check(!sent.RootElement.TryGetProperty("max_tokens", out _), "chat has no token cap");
    Check(sent.RootElement.GetProperty("messages").GetArrayLength() == 2, "chat has bounded context");
    return new HttpResponseMessage(HttpStatusCode.OK)
    {
        Content = new StringContent(JsonSerializer.Serialize(new
        {
            choices = new[] { new { message = new { content = JsonSerializer.Serialize(valid) } } }
        }), Encoding.UTF8, "application/json")
    };
});
var chatResult = await new OpenAiPlanCandidateProvider(new HttpClient(chatHandler), chatConfig)
    .GenerateAsync("Read books", null, "count", "pages", CancellationToken.None);
Check(chatResult.Candidate == normalized, "compatible chat response parse");

var badHandler = new StubHandler(_ => Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK)
{
    Content = new StringContent("{\"status\":\"completed\",\"output\":[]}")
}));
try
{
    await new OpenAiPlanCandidateProvider(new HttpClient(badHandler), config)
        .GenerateAsync("Read books", null, null, null, CancellationToken.None);
    throw new Exception("Invalid model output was accepted.");
}
catch (AgentModelException error) when (error.Code == "invalid_output") { }

foreach (var errorCase in new[]
{
    new { Status = HttpStatusCode.Forbidden, Body = "{\"message\":\"当前网络环境不支持\"}",
        Code = "model_network_forbidden" },
    new { Status = HttpStatusCode.Forbidden, Body = "{\"message\":\"API密钥不存在\"}",
        Code = "model_key_invalid" },
    new { Status = HttpStatusCode.Forbidden, Body = "{}", Code = "model_forbidden" },
    new { Status = HttpStatusCode.Unauthorized, Body = "{}", Code = "model_key_invalid" }
})
{
    var deniedHandler = new StubHandler(_ => Task.FromResult(new HttpResponseMessage(errorCase.Status)
    {
        Content = new StringContent(errorCase.Body)
    }));
    try
    {
        await new OpenAiPlanCandidateProvider(new HttpClient(deniedHandler), config)
            .GenerateAsync("Read books", null, null, null, CancellationToken.None);
        throw new Exception("Upstream authorization failure was accepted.");
    }
    catch (AgentModelException error) when (error.Code == errorCase.Code) { }
}

await using var connection = new SqliteConnection("Data Source=:memory:");
await connection.OpenAsync();
var options = new DbContextOptionsBuilder<HabitRaidDbContext>().UseSqlite(connection).Options;
var factory = new TestDbFactory(options);
var owner = Guid.NewGuid();
var other = Guid.NewGuid();
var habit = Guid.NewGuid();
await using (var db = await factory.CreateDbContextAsync())
{
    await db.Database.EnsureCreatedAsync();
    db.Accounts.AddRange(
        new Account { Id = owner, Email = "owner@example.test" },
        new Account { Id = other, Email = "other@example.test" });
    db.Habits.Add(new Habit { Id = habit, AccountId = owner, Name = "Read daily",
        CreatedAtUtc = DateTime.UtcNow });
    db.CheckInPlans.Add(new CheckInPlan { Id = Guid.NewGuid(), HabitId = habit,
        Version = 1, Method = "ManualConfirmation", CreatedAtUtc = DateTime.UtcNow });
    await db.SaveChangesAsync();
}
var service = new AgentDraftService(factory, new StubProvider(valid));
var requestId = Guid.NewGuid();
var input = new GenerateDraftRequest(requestId, "Read books", "Evening", "count", "pages");
var created = await service.GenerateAsync(owner, habit, input, CancellationToken.None);
Check(created.Status == 201 && created.Draft?.Recommendation == normalized &&
      created.Draft.HabitVersion == 1, "draft creation and formal version reference");
var replay = await service.GenerateAsync(owner, habit, input, CancellationToken.None);
Check(replay.Status == 200 && replay.Draft?.Id == created.Draft!.Id, "idempotent replay");
var changed = await service.GenerateAsync(owner, habit, input with { Goal = "Run" }, CancellationToken.None);
Check(changed.Status == 409 && changed.ErrorCode == "request_id_reused", "changed replay rejected");
var forbidden = await service.GenerateAsync(other, habit,
    input with { RequestId = Guid.NewGuid() }, CancellationToken.None);
Check(forbidden.Status == 404 && await service.GetAsync(other, created.Draft!.Id,
    CancellationToken.None) is null, "account isolation");
Check((await service.GetPendingAsync(owner, habit, CancellationToken.None))?.Id == created.Draft!.Id,
    "pending draft lookup");
var invalidService = new AgentDraftService(factory, new StubProvider(valid with
{ WeeklyTargetDays = 8 }));
var invalid = await invalidService.GenerateAsync(owner, habit,
    input with { RequestId = Guid.NewGuid() }, CancellationToken.None);
Check(invalid.Status == 503 && invalid.ErrorCode == "invalid_weekly_target",
    "invalid output never saved");
var timeoutService = new AgentDraftService(factory, new FailingProvider("model_timeout"));
var timeoutInput = input with { RequestId = Guid.NewGuid() };
var timedOut = await timeoutService.GenerateAsync(owner, habit, timeoutInput, CancellationToken.None);
Check(timedOut.Status == 503 && timedOut.ErrorCode == "model_timeout",
    "timeout gives recoverable result");
await using (var db = await factory.CreateDbContextAsync())
{
    Check(await db.CheckInPlans.CountAsync() == 1, "draft does not activate formal plan");
    Check(await db.AgentDrafts.CountAsync() == 1, "invalid output did not create draft");
    Check(await db.AgentTasks.CountAsync() == 3, "tasks record success and failure");
    foreach (var age in new[] { 40, 60, 80 })
    {
        var started = DateTime.UtcNow.AddSeconds(-age);
        await db.Database.ExecuteSqlInterpolatedAsync(
            $"UPDATE AgentTasks SET Status='Running', CreatedAtUtc={started}, CompletedAtUtc=NULL, ErrorCode=NULL WHERE RequestId={timeoutInput.RequestId}");
        var retry = await service.GenerateAsync(owner, habit, timeoutInput, CancellationToken.None);
        Check(age < 70
            ? retry.Status == 202 && retry.ErrorCode == "generation_in_progress"
            : retry.Status == 503 && retry.ErrorCode == "generation_interrupted",
            $"running task replay after {age} seconds");
    }
}
await using (var db = new HabitRaidDbContext(new DbContextOptionsBuilder<HabitRaidDbContext>()
    .UseNpgsql("Host=localhost;Database=habitraid_test;Username=test;Password=test").Options))
{
    var migrationSql = db.GetService<IMigrator>().GenerateScript();
    Check(migrationSql.Contains("CREATE TABLE \"AgentTasks\"") &&
          migrationSql.Contains("CREATE TABLE \"AgentDrafts\""),
          "PostgreSQL migration creates draft and task tables");
}

Console.WriteLine("Agent validation, model parsing, drafts, replay and isolation tests passed.");

static void Check(bool condition, string name)
{
    if (!condition) throw new Exception($"Failed: {name}");
}

sealed class StubHandler(Func<HttpRequestMessage, Task<HttpResponseMessage>> send) : HttpMessageHandler
{
    protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request,
        CancellationToken cancellationToken) => send(request);
}

sealed class StubProvider(PlanCandidate candidate) : IPlanCandidateProvider
{
    public Task<PlanGenerationResult> GenerateAsync(string goal, string? preferences,
        string? preferredMethod, string? unit, CancellationToken cancellationToken) =>
        Task.FromResult(new PlanGenerationResult(candidate));
}

sealed class FailingProvider(string code) : IPlanCandidateProvider
{
    public Task<PlanGenerationResult> GenerateAsync(string goal, string? preferences,
        string? preferredMethod, string? unit, CancellationToken cancellationToken) =>
        throw new AgentModelException(code);
}

sealed class TestDbFactory(DbContextOptions<HabitRaidDbContext> options)
    : IDbContextFactory<HabitRaidDbContext>
{
    public HabitRaidDbContext CreateDbContext() => new(options);
    public Task<HabitRaidDbContext> CreateDbContextAsync(CancellationToken cancellationToken = default) =>
        Task.FromResult(CreateDbContext());
}
