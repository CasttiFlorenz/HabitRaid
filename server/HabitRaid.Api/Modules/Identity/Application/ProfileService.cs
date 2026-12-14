using HabitRaid.Api.Modules.Rewards.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Identity.Application;

internal sealed record ProfileResponse(Guid Id, string Email, string? Nickname, string? Avatar,
    string TimeZone, int Level, ShowcaseItem AvatarFrame, IReadOnlyList<ShowcaseItem> Medals);

internal sealed class ProfileService(HabitRaidDbContext db)
{
    public async Task<ProfileResponse?> ReadAsync(Guid accountId, CancellationToken ct)
    {
        var profile = await (
            from account in db.Accounts.AsNoTracking()
            where account.Id == accountId
            join progress in db.UserProgresses on account.Id equals progress.AccountId into progressRows
            from progress in progressRows.DefaultIfEmpty()
            select new
            {
                account.Id, account.Email, account.Nickname, account.Avatar, account.TimeZone,
                Level = (int?)progress.Level ?? 1,
                progress.EquippedFrameId,
                Items = db.UserItems.Where(i => i.AccountId == account.Id)
                    .OrderBy(i => i.ItemId).Select(i => i.ItemId).ToList()
            }).SingleOrDefaultAsync(ct);

        if (profile is null) return null;
        return new ProfileResponse(profile.Id, profile.Email, profile.Nickname, profile.Avatar,
            profile.TimeZone, profile.Level, ProfileItems.Frame(profile.EquippedFrameId),
            profile.Items.Select(ProfileItems.Medal).OfType<ShowcaseItem>().ToArray());
    }
}
