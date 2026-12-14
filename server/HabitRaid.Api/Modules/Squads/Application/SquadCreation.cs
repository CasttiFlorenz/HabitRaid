using System.Security.Cryptography;
using System.Text.Json;
using HabitRaid.Api.Modules.Identity.Infrastructure;
using HabitRaid.Api.Modules.Squads.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Squads.Application;

internal sealed record CreateSquadRequest(string? Name, string? Description, string? Visibility,
    int MemberLimit, Guid RequestId)
{
    public bool IsValid() => RequestId != Guid.Empty &&
        SquadSettings.ValidFields(Name, Description, Visibility, MemberLimit);
}

internal sealed class SquadCreation(HabitRaidDbContext db, TimeProvider clock)
{
    public async Task<SquadChange> CreateAsync(Guid accountId, CreateSquadRequest input, CancellationToken ct)
    {
        var normalized = input with { Name = input.Name!.Trim(), Description = input.Description!.Trim() };
        var hash = Convert.ToHexString(SHA256.HashData(JsonSerializer.SerializeToUtf8Bytes(normalized)));

        await using var transaction = await db.Database.BeginTransactionAsync(ct);
        if (await AccountLock.AcquireAsync(db, accountId, ct) is null)
            return new(null, "account_not_found");

        var existing = await db.Set<SquadCreationRequest>().AsNoTracking().SingleOrDefaultAsync(
            request => request.AccountId == accountId && request.RequestId == input.RequestId, ct);
        if (existing is not null)
            return existing.InputHash == hash
                ? new(CreatedView(existing.SquadId, normalized), null)
                : new(null, "squad_request_conflict");

        var squadId = Guid.NewGuid();
        var now = clock.GetUtcNow().UtcDateTime;
        db.Squads.Add(new Squad
        {
            Id = squadId, Name = normalized.Name!, Description = normalized.Description!,
            Visibility = normalized.Visibility!, MemberLimit = normalized.MemberLimit, CreatedAtUtc = now
        });
        db.SquadMemberships.Add(new SquadMembership
        {
            Id = Guid.NewGuid(), SquadId = squadId, AccountId = accountId, Role = "Leader", JoinedAtUtc = now
        });
        db.Add(new SquadCreationRequest
        {
            AccountId = accountId, RequestId = input.RequestId, SquadId = squadId, InputHash = hash
        });
        await db.SaveChangesAsync(ct);
        await transaction.CommitAsync(ct);
        return new(CreatedView(squadId, normalized), null);
    }

    private static SquadView CreatedView(Guid id, CreateSquadRequest input) =>
        new(id, input.Name!, input.Description!, input.Visibility!, input.MemberLimit, 1, "Active", 1,
            "Leader", new(true, true, true));
}
