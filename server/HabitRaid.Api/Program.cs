using Microsoft.AspNetCore.DataProtection;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Modules.Rewards.Infrastructure;
using HabitRaid.Api.Modules.Rewards.Application;
using HabitRaid.Api.Modules.Notifications.Infrastructure;
using HabitRaid.Api.Modules.Raids.Application;
using HabitRaid.Api.Modules.Raids.Presentation;
using HabitRaid.Api.Modules.Habits.Application;
using HabitRaid.Api.Modules.Habits.Infrastructure;
using HabitRaid.Api.Modules.Habits.Presentation;
using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.CheckIns.Presentation;
using HabitRaid.Api.Modules.Identity.Presentation;
using HabitRaid.Api.Modules.Identity.Application;
using HabitRaid.Api.Modules.Identity.Infrastructure;
using HabitRaid.Api.Modules.Identity.Domain;
using Microsoft.AspNetCore.Authentication.BearerToken;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Authorization.Policy;
using Microsoft.AspNetCore.Identity;
using Microsoft.AspNetCore.RateLimiting;
using HabitRaid.Api.Modules;
using HabitRaid.Api.Modules.Agent.Application;
using HabitRaid.Api.Modules.Agent.Infrastructure;
using HabitRaid.Api.Modules.Agent.Presentation;
using HabitRaid.Api.Modules.Squads.Application;
using HabitRaid.Api.Modules.Squads.Presentation;
using HabitRaid.Api.Persistence;
using HabitRaid.Api.Realtime;
using Microsoft.AspNetCore.Diagnostics.HealthChecks;
using Microsoft.EntityFrameworkCore;
using Microsoft.Extensions.Diagnostics.HealthChecks;
using Npgsql;
using System.Security.Claims;
using System.Threading.RateLimiting;

var builder = WebApplication.CreateBuilder(args);
builder.Services.AddProblemDetails();
builder.Services.AddSingleton<TimeProvider>(builder.Environment.IsEnvironment("Testing") &&
    builder.Configuration["Testing:ClockFile"] is { Length: > 0 } clockFile
        ? new HabitRaid.Api.Testing.FileClock(clockFile) : TimeProvider.System);
var keyPath = builder.Configuration["DataProtection:KeyPath"];
var dataProtection = builder.Services.AddDataProtection();
if (!string.IsNullOrWhiteSpace(keyPath)) dataProtection.PersistKeysToFileSystem(new DirectoryInfo(keyPath));
builder.Services.AddHttpClient<ResendRegistrationSender>(client => client.Timeout = TimeSpan.FromSeconds(10));
builder.Services.AddScoped<RegistrationCodeService>();
var checks = builder.Services.AddHealthChecks();
builder.Services.AddSignalR();
builder.Services.AddSingleton<RaidSubscriptions>();
builder.Services.AddAuthentication(BearerTokenDefaults.AuthenticationScheme).AddBearerToken();
builder.Services.AddAuthorization(options =>
{
    options.DefaultPolicy = new AuthorizationPolicyBuilder()
        .RequireAuthenticatedUser()
        .AddRequirements(new ActiveLoginSessionRequirement())
        .Build();
});
builder.Services.AddSingleton<IAuthorizationMiddlewareResultHandler, ActiveLoginSessionResultHandler>();
builder.Services.AddScoped<IPasswordHasher<Account>, PasswordHasher<Account>>();
builder.Services.AddHttpClient<IPlanCandidateProvider, OpenAiPlanCandidateProvider>(client =>
    client.Timeout = AgentGenerationTiming.Timeout).ConfigurePrimaryHttpMessageHandler(AgentGateway.Handler);
builder.Services.AddHttpClient<OpenAiWeeklyAdviceProvider>(client =>
    client.Timeout = AgentGenerationTiming.Timeout).ConfigurePrimaryHttpMessageHandler(AgentGateway.Handler);
builder.Services.AddScoped<WeeklyReportAdviceService>();
builder.Services.AddScoped<AgentDraftService>();
builder.Services.AddScoped<AgentPreviewService>();
builder.Services.AddRateLimiter(options =>
{
    options.RejectionStatusCode = StatusCodes.Status429TooManyRequests;
    options.AddFixedWindowLimiter("identity", limiter =>
    {
        limiter.PermitLimit = 60;
        limiter.Window = TimeSpan.FromMinutes(1);
    });
    options.AddFixedWindowLimiter("identity-refresh", limiter =>
    {
        limiter.PermitLimit = 60;
        limiter.Window = TimeSpan.FromMinutes(1);
    });
    options.AddPolicy("squad-invitation", context => RateLimitPartition.GetFixedWindowLimiter(
        context.User.FindFirstValue(ClaimTypes.NameIdentifier) ?? "anonymous", _ => new FixedWindowRateLimiterOptions
        { PermitLimit = 60, Window = TimeSpan.FromMinutes(1), QueueLimit = 0, AutoReplenishment = true }));
    options.AddPolicy("agent", context => RateLimitPartition.GetFixedWindowLimiter(
        context.User.FindFirstValue(ClaimTypes.NameIdentifier) ??
        context.Connection.RemoteIpAddress?.ToString() ?? "anonymous",
        _ => new FixedWindowRateLimiterOptions
        {
            PermitLimit = 5,
            Window = TimeSpan.FromMinutes(1),
            QueueLimit = 0,
            AutoReplenishment = true
        }));
});

var database = builder.Configuration.GetSection("Database");
var databaseHost = database["Host"];
if (!string.IsNullOrWhiteSpace(databaseHost))
{
    var connection = new NpgsqlConnectionStringBuilder
    {
        Host = databaseHost,
        Database = database["Name"] ?? "habitraid",
        Username = database["User"] ?? "habitraid",
        Password = database["Password"],
        Timeout = 5
    };
    builder.Services.AddScoped<IAccountRepository, AccountRepository>();
    builder.Services.AddScoped<IRegistrationStore, RegistrationStore>();
    builder.Services.AddScoped<ILoginSessionRepository, LoginSessionRepository>();
    builder.Services.AddScoped<IAuthorizationHandler, ActiveLoginSessionHandler>();
    builder.Services.AddScoped<IdentityService>();
    builder.Services.AddScoped<RaidCatalog>();
    builder.Services.AddScoped<RaidSnapshotStore>();
    builder.Services.AddScoped<RaidRiskService>();
    builder.Services.AddScoped<RaidActionStore>();
    builder.Services.AddScoped<RaidCharacterStore>();
    builder.Services.AddScoped<RaidSettlementStore>();
    builder.Services.AddScoped<SettlementRewardStore>();
    builder.Services.AddScoped<ExperienceService>();
    builder.Services.AddScoped<RaidSettlementGrants>();
    builder.Services.AddScoped<SettlementNotificationStore>();
    builder.Services.AddScoped<RaidSettlementService>();
    builder.Services.AddScoped<RaidReportService>();
    builder.Services.AddScoped<SettlementDelivery>();
    builder.Services.AddSingleton(RaidIntervals.Read(builder.Configuration));
    builder.Services.AddHostedService<SettlementDeliveryWorker>();
    builder.Services.AddScoped<RaidHistoryQueries>();
    builder.Services.AddHostedService<RaidSettlementWorker>();
    builder.Services.AddSingleton(new RaidLaunchPolicy(builder.Environment.IsEnvironment("Testing") &&
        builder.Configuration.GetValue<bool>("Testing:AllowLegacyRaidObjective")));
    builder.Services.AddScoped<RaidPreparationService>();
    builder.Services.AddScoped<RaidActionService>();
    builder.Services.AddScoped<RaidNightService>();
    builder.Services.AddScoped<IRaidEvents, RaidEvents>();
    builder.Services.AddHostedService<RaidDeadlineWorker>();
    builder.Services.AddScoped<ProfileService>();
    builder.Services.AddScoped<SquadQueries>();
    builder.Services.AddScoped<SquadManagement>();
    builder.Services.AddScoped<SquadCreation>();
    builder.Services.AddScoped<SquadInvitations>();
    builder.Services.AddAccountLifecycle();
    builder.Services.AddScoped<LoginService>();
    builder.Services.AddScoped<IHabitRepository, HabitRepository>();
    builder.Services.AddScoped<HabitService>();
    builder.Services.AddScoped<HabitManagementService>();
    builder.Services.AddScoped<CheckInService>();
    builder.Services.AddScoped<WeeklyReportStore>();
    builder.Services.AddScoped<AgentSettingsService>();
    builder.Services.AddScoped<IAgentEndpointSource>(sp => sp.GetRequiredService<AgentSettingsService>());
    builder.Services.AddScoped<WeeklyReportService>();
    if (!(builder.Environment.IsEnvironment("Testing") &&
          builder.Configuration.GetValue<bool>("Testing:DisableWeeklyReportSchedule")))
        builder.Services.AddHostedService<WeeklyReportScheduler>();
    builder.Services.AddHostedService<WeeklyReportWorker>();
    builder.Services.AddScoped<EvidenceImageStore>();
    if (!(builder.Environment.IsEnvironment("Testing") &&
          builder.Configuration.GetValue<bool>("Testing:DisableEvidenceCleanup")))
        builder.Services.AddHostedService<EvidenceCleanupWorker>();
    builder.Services.AddScoped<RaidAttendance>();
    builder.Services.AddScoped<PlanRepository>();
    builder.Services.AddScoped<DraftDecisionService>();
    builder.Services.AddDbContextFactory<HabitRaidDbContext>(
        options => options.UseNpgsql(connection.ConnectionString));
    checks.AddCheck<DatabaseHealthCheck>("postgres", tags: ["ready"]);
}
else
{
    checks.AddCheck("postgres",
        () => HealthCheckResult.Degraded("PostgreSQL is not configured."), tags: ["ready"]);
}

var app = builder.Build();
app.UseExceptionHandler();
app.UseAuthentication();
app.UseRateLimiter();
app.UseAuthorization();
if (!string.IsNullOrWhiteSpace(databaseHost))
{
    if (database.GetValue<bool>("MigrateOnStartup"))
    {
        await using var scope = app.Services.CreateAsyncScope();
        var factory = scope.ServiceProvider.GetRequiredService<IDbContextFactory<HabitRaidDbContext>>();
        await using var db = await factory.CreateDbContextAsync();
        await db.Database.MigrateAsync();
    }

    app.MapIdentityEndpoints();
    app.MapHabitEndpoints();
    app.MapHabitManagementEndpoints();
    app.MapCheckInEndpoints();
    app.MapEvidenceImageEndpoints();
    app.MapWeeklyProgressEndpoints();
    app.MapAgentEndpoints();
    app.MapSquadEndpoints();
    app.MapInvitationEndpoints();
    app.MapSquadJoinEndpoints();
    app.MapRaidPreparationEndpoints();
    app.MapRaidHistoryEndpoints();
}
app.MapHealthChecks("/health/live", new HealthCheckOptions { Predicate = _ => false });
app.MapHealthChecks("/health/ready", new HealthCheckOptions
{
    Predicate = check => check.Tags.Contains("ready"),
    ResultStatusCodes =
    {
        [HealthStatus.Degraded] = StatusCodes.Status503ServiceUnavailable
    }
});
app.MapGet("/api/v1/modules", () => ModuleCatalog.Names);
app.MapHub<RaidHub>("/hubs/raid", options => options.CloseOnAuthenticationExpiration = true).RequireAuthorization();
app.Run();
