using System.Security.Cryptography;
using System.Text;
using HabitRaid.Api.Modules.Identity.Infrastructure;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Identity.Application;

internal enum CodeResult { Success, Invalid, Limited, Unavailable }

internal sealed class RegistrationCodeService(
    HabitRaidDbContext db, IConfiguration config, ResendRegistrationSender sender)
{
    public async Task<CodeResult> SendAsync(string? rawEmail, CancellationToken ct)
    {
        var email = IdentityService.NormalizeEmail(rawEmail);
        if (email is null)
            return CodeResult.Invalid;
        if (string.IsNullOrWhiteSpace(config["Resend:ApiKey"]))
            return CodeResult.Unavailable;

        var id = Guid.NewGuid();
        var code = RandomNumberGenerator.GetInt32(1_000_000).ToString("D6", System.Globalization.CultureInfo.InvariantCulture);
        var digest = Digest(id, code);
        var now = DateTimeOffset.UtcNow;
        var cutoff = now.AddMinutes(-1);

        await using var transaction = await db.Database.BeginTransactionAsync(ct);
        // A single upsert reserves the send slot even when requests arrive concurrently.
        var updated = await db.Database.ExecuteSqlInterpolatedAsync($"""
            INSERT INTO "RegistrationCodes" ("Email", "Id", "Digest", "IssuedAt", "AttemptsLeft")
            VALUES ({email}, {id}, {digest}, {now}, 5)
            ON CONFLICT ("Email") DO UPDATE
            SET "Id" = EXCLUDED."Id", "Digest" = EXCLUDED."Digest",
                "IssuedAt" = EXCLUDED."IssuedAt", "AttemptsLeft" = 5
            WHERE "RegistrationCodes"."IssuedAt" <= {cutoff}
            """, ct);
        if (updated == 0)
            return CodeResult.Limited;

        if (!await sender.SendAsync(email, code, id, ct))
            return CodeResult.Unavailable;

        await transaction.CommitAsync(ct);
        return CodeResult.Success;
    }

    public async Task<bool> ConsumeAsync(string email, string? code, CancellationToken ct)
    {
        if (code is not { Length: 6 } || !code.All(char.IsAsciiDigit) ||
            string.IsNullOrWhiteSpace(config["Resend:ApiKey"]))
            return false;

        var cutoff = DateTimeOffset.UtcNow.AddMinutes(-10);
        var active = db.RegistrationCodes.Where(row =>
            row.Email == email && row.IssuedAt > cutoff && row.AttemptsLeft > 0);
        var candidate = await active.AsNoTracking().SingleOrDefaultAsync(ct);
        if (candidate is null)
            return false;

        var current = active.Where(row => row.Id == candidate.Id);
        var matches = CryptographicOperations.FixedTimeEquals(
            Convert.FromHexString(candidate.Digest), Convert.FromHexString(Digest(candidate.Id, code)));
        if (matches)
            return await current.ExecuteUpdateAsync(set => set.SetProperty(row => row.AttemptsLeft, 0), ct) == 1;

        await current.ExecuteUpdateAsync(set => set.SetProperty(row => row.AttemptsLeft, row => row.AttemptsLeft - 1), ct);
        return false;
    }

    private string Digest(Guid id, string code) => Convert.ToHexString(HMACSHA256.HashData(
        Encoding.UTF8.GetBytes(config["Resend:ApiKey"]!), Encoding.UTF8.GetBytes($"{id:D}:{code}")));
}
