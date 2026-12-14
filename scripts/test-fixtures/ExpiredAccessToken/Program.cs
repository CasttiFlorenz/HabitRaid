using Microsoft.AspNetCore.Authentication.BearerToken;
using Microsoft.AspNetCore.DataProtection;
using Microsoft.Extensions.Options;

// Test-only tool. Runs with the disposable API's key volume, never production keys.
// Read and write credentials through redirected pipes; never log them.
var builder = WebApplication.CreateBuilder(new WebApplicationOptions { ContentRootPath = "/app" });
builder.Logging.ClearProviders();
builder.Services.AddDataProtection().PersistKeysToFileSystem(new DirectoryInfo("/app/keys"));
builder.Services.AddAuthentication(BearerTokenDefaults.AuthenticationScheme).AddBearerToken();
using var app = builder.Build();
var protector = app.Services.GetRequiredService<IOptionsMonitor<BearerTokenOptions>>()
    .Get(BearerTokenDefaults.AuthenticationScheme).BearerTokenProtector;
var ticket = protector.Unprotect(Console.ReadLine() ?? "")
    ?? throw new InvalidOperationException("Test key configuration mismatch");
ticket.Properties.IssuedUtc = DateTimeOffset.UtcNow.AddHours(-3);
ticket.Properties.ExpiresUtc = DateTimeOffset.UtcNow.AddMinutes(-1);
Console.Write(protector.Protect(ticket));
