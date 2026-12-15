using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Raids.Infrastructure;

internal sealed class RaidCharacterStore(HabitRaidDbContext db)
{
    internal Task<RaidCharacter?> MineAsync(Guid runId, Guid accountId, CancellationToken ct) =>
        db.RaidCharacters.AsNoTracking().SingleOrDefaultAsync(
            x => x.RaidRunId == runId && x.AccountId == accountId, ct);

    internal Task<RaidCharacter[]> TeamAsync(Guid runId, Guid viewerId, CancellationToken ct) =>
        db.RaidCharacters.AsNoTracking().Where(x => x.RaidRunId == runId &&
            db.Set<RaidRunParticipant>().Any(p => p.RaidRunId == runId && p.AccountId == viewerId))
            .OrderBy(x => x.AccountId).ToArrayAsync(ct);
}
