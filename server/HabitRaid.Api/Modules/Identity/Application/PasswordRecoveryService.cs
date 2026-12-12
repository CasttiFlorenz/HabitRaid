using System.Security.Cryptography;
using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Modules.Identity.Infrastructure;
using HabitRaid.Api.Persistence;
using Microsoft.AspNetCore.Identity;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Identity.Application;

internal sealed class PasswordRecoveryService(
    HabitRaidDbContext db,
    IPasswordHasher<Account> passwords,
    ResendRegistrationSender sender,
    IConfiguration config,
    TimeProvider clock,
    ILogger<PasswordRecoveryService> logger)
{
    private static readonly TimeSpan Lifetime = TimeSpan.FromMinutes(10);
    private static readonly TimeSpan ResendWindow = TimeSpan.FromMinutes(1);

    public async Task SendAsync(string email, CancellationToken ct)
    {
        if (!Uri.TryCreate(config["AccountRecovery:ResetLinkBaseUrl"], UriKind.Absolute, out var origin) ||
            origin.Scheme != Uri.UriSchemeHttps || string.IsNullOrEmpty(origin.Host) ||
            !string.IsNullOrEmpty(origin.UserInfo) || !string.IsNullOrEmpty(origin.Fragment))
        {
            logger.LogWarning("Password recovery requires a configured HTTPS reset page.");
            return;
        }

        var accountId = await db.Accounts.Where(account => account.Email == email)
            .Select(account => (Guid?)account.Id).SingleOrDefaultAsync(ct);
        if (accountId is null)
            return;

        var token = RandomNumberGenerator.GetBytes(32);
        var digest = Convert.ToHexString(SHA256.HashData(token));
        await using (var transaction = await db.Database.BeginTransactionAsync(ct))
        {
            if (await AccountLock.AcquireAsync(db, accountId.Value, ct) is null)
                return;

            var now = clock.GetUtcNow();
            var resets = db.Set<PasswordReset>();
            var reset = await resets.FindAsync([accountId.Value], ct);
            if (reset is not null && reset.IssuedAtUtc + ResendWindow > now)
                return;

            if (reset is null)
                resets.Add(new PasswordReset { AccountId = accountId.Value, TokenDigest = digest, IssuedAtUtc = now });
            else
            {
                reset.TokenDigest = digest;
                reset.IssuedAtUtc = now;
            }
            await db.SaveChangesAsync(ct);
            await transaction.CommitAsync(ct);
        }

        var link = new UriBuilder(origin) { Fragment = $"token={Convert.ToHexString(token)}" }.Uri;
        if (!await sender.SendPasswordResetAsync(email, link, ct))
            logger.LogWarning("Password recovery email could not be sent.");
    }

    public async Task<bool> ResetAsync(string? token, string? newPassword, CancellationToken ct)
    {
        if (!IdentityService.IsValidRegistrationPassword(newPassword) ||
            token is not { Length: 64 } || !token.All(Uri.IsHexDigit))
            return false;

        var digest = Convert.ToHexString(SHA256.HashData(Convert.FromHexString(token)));
        var resets = db.Set<PasswordReset>();
        var accountId = await resets.Where(reset => reset.TokenDigest == digest)
            .Select(reset => (Guid?)reset.AccountId).SingleOrDefaultAsync(ct);
        if (accountId is null)
            return false;

        await using var transaction = await db.Database.BeginTransactionAsync(ct);
        var account = await AccountLock.AcquireAsync(db, accountId.Value, ct);
        if (account is null)
            return false;

        var now = clock.GetUtcNow();
        var consumed = await resets.Where(reset => reset.AccountId == account.Id &&
                reset.TokenDigest == digest && reset.IssuedAtUtc > now - Lifetime)
            .ExecuteDeleteAsync(ct);
        if (consumed == 0)
            return false;

        var hash = passwords.HashPassword(account, newPassword!);
        await db.Accounts.Where(value => value.Id == account.Id)
            .ExecuteUpdateAsync(update => update.SetProperty(value => value.PasswordHash, hash), ct);
        await db.LoginSessions.Where(session => session.AccountId == account.Id && session.EndedAtUtc == null)
            .ExecuteUpdateAsync(update => update.SetProperty(session => session.EndedAtUtc, now.UtcDateTime), ct);
        await transaction.CommitAsync(ct);
        return true;
    }
}
