using HabitRaid.Api.Modules.Rewards.Domain;
using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using Npgsql;

namespace HabitRaid.Api.Modules.Identity.Application;

internal sealed record ProfileResponse(Guid Id, string Email, string? Nickname, string? Avatar,
    string TimeZone, int Level, ShowcaseItem AvatarFrame, IReadOnlyList<ShowcaseItem> Medals,
    long Experience, long ExperienceInLevel, long? ExperienceRequiredForLevelUp,
    long? ExperienceRemainingForLevelUp, bool IsMaxLevel);
internal sealed record UpdateProfileRequest(string? Nickname, string? Avatar, string? TimeZone);
internal sealed record UpdateAvatarFrameRequest(JsonElement FrameId);
internal sealed record OwnedProfileItem(string Id, string Category, string Name, string Resource,
    bool Equipped, Guid[] SourceRaidRunIds);

internal sealed class ProfileService(HabitRaidDbContext db)
{
    internal async Task<string?> SetAvatarFrameAsync(Guid accountId, UpdateAvatarFrameRequest request,
        CancellationToken ct)
    {
        if (request.FrameId.ValueKind == JsonValueKind.Null)
        {
            await db.UserProgresses.Where(p => p.AccountId == accountId)
                .ExecuteUpdateAsync(u => u.SetProperty(p => p.EquippedFrameId, (string?)null), ct);
            return null;
        }
        if (request.FrameId.ValueKind != JsonValueKind.String ||
            request.FrameId.GetString() is not { } id || ProfileItems.Frame(id).Id != id || id == "default")
            return "invalid_avatar_frame";

        // A new player may own an item before their first experience posting.
        // Select from this account's inventory and update only the frame, never XP or level.
        var changed = await db.Database.ExecuteSqlInterpolatedAsync($"""
            INSERT INTO "UserProgresses" ("AccountId", "EquippedFrameId")
            SELECT "AccountId", "ItemId" FROM "UserItems"
            WHERE "AccountId" = {accountId} AND "ItemId" = {id}
            ON CONFLICT ("AccountId") DO UPDATE SET "EquippedFrameId" = EXCLUDED."EquippedFrameId"
            """, ct);
        return changed == 1 ? null : "avatar_frame_not_owned";
    }

    internal async Task<OwnedProfileItem[]> ReadItemsAsync(Guid accountId, CancellationToken ct)
    {
        var rows = await db.UserItems.AsNoTracking().Where(i => i.AccountId == accountId).OrderBy(i => i.ItemId)
            .Select(i => new
            {
                i.ItemId,
                Equipped = db.UserProgresses.Any(p => p.AccountId == accountId && p.EquippedFrameId == i.ItemId),
                Sources = db.SettlementRewards.Where(r => r.AccountId == accountId && r.ItemId == i.ItemId)
                    .OrderBy(r => r.RaidRunId).Select(r => r.RaidRunId).ToArray()
            }).ToArrayAsync(ct);
        return rows.Select(row =>
        {
            var (item, category) = ProfileItems.DescribeOwned(row.ItemId);
            return new OwnedProfileItem(item.Id, category, item.Name, item.Resource, row.Equipped, row.Sources);
        }).ToArray();
    }

    public async Task<string?> UpdateAsync(Guid accountId, UpdateProfileRequest input, CancellationToken ct)
    {
        var nickname = input.Nickname?.Trim();
        if (nickname is not null &&
            (nickname.Contains('\0') || nickname.EnumerateRunes().Count() is < 2 or > 20))
            return "invalid_nickname";
        if (input.Avatar is { } avatar &&
            (avatar.Length is < 1 or > 64 || !Regex.IsMatch(avatar, @"\A[a-z][a-z0-9_]*\z")))
            return "invalid_avatar";
        // Older clients send a selectable IANA zone. Preserve validation even
        // though the database trigger now sees only the canonical value.
        if (input.TimeZone is { } zone && zone != Account.ProfileTimeZone && zone != "UTC" &&
            (zone.Length > 100 || !Regex.IsMatch(zone, @"\A[A-Za-z]+(/[A-Za-z0-9_+-]+)+\z") ||
             zone.StartsWith("posix/", StringComparison.Ordinal) || zone.StartsWith("right/", StringComparison.Ordinal) ||
             !await db.Database.SqlQuery<string>($"SELECT name AS \"Value\" FROM pg_catalog.pg_timezone_names WHERE name = {zone}").AnyAsync(ct)))
            return "invalid_time_zone";

        try
        {
            var changed = await db.Accounts.Where(account => account.Id == accountId)
                .ExecuteUpdateAsync(update => update
                    .SetProperty(account => account.Nickname, nickname)
                    .SetProperty(account => account.Avatar, input.Avatar)
                    .SetProperty(account => account.TimeZone, Account.ProfileTimeZone), ct);
            return changed == 1 ? null : "account_not_found";
        }
        catch (PostgresException error) when (error.SqlState == PostgresErrorCodes.UniqueViolation &&
            error.ConstraintName == "IX_Accounts_NormalizedNickname")
        {
            return "nickname_taken";
        }
        catch (PostgresException error) when (error.SqlState == PostgresErrorCodes.CheckViolation &&
            error.ConstraintName == "CK_Accounts_TimeZone")
        {
            return "invalid_time_zone";
        }
    }

    public async Task<ProfileResponse?> ReadAsync(Guid accountId, CancellationToken ct)
    {
        var profile = await (
            from account in db.Accounts.AsNoTracking()
            where account.Id == accountId
            join progress in db.UserProgresses on account.Id equals progress.AccountId into progressRows
            from progress in progressRows.DefaultIfEmpty()
            select new
            {
                account.Id, account.Email, account.Nickname, account.Avatar,
                Level = (int?)progress.Level ?? 1,
                Experience = (long?)progress.Experience ?? 0,
                progress.EquippedFrameId,
                Items = db.UserItems.Where(i => i.AccountId == account.Id)
                    .OrderBy(i => i.ItemId).Select(i => i.ItemId).ToList()
            }).SingleOrDefaultAsync(ct);

        if (profile is null) return null;
        var version = await db.ExperienceRuleSets.MaxAsync(rules => rules.Version, ct);
        var progressBar = LevelProgress.Calculate(profile.Experience, await db.ReadThresholdsAsync(version, ct),
            profile.Level);
        return new ProfileResponse(profile.Id, profile.Email, profile.Nickname, profile.Avatar,
            Account.ProfileTimeZone, progressBar.Level, ProfileItems.Frame(profile.EquippedFrameId),
            profile.Items.Select(ProfileItems.Medal).OfType<ShowcaseItem>().ToArray(),
            profile.Experience, progressBar.Earned, progressBar.Required, progressBar.Remaining, progressBar.IsMaxLevel);
    }
}
