namespace HabitRaid.Api.Modules.Squads.Domain;

public sealed class Squad
{
    public Guid Id { get; init; }
    public required string Name { get; set; }
    public required string Description { get; set; }
    public required string Visibility { get; set; }
    public int MemberLimit { get; set; }
    public string Status { get; set; } = "Active";
    public int Version { get; set; } = 1;
    public DateTime CreatedAtUtc { get; init; }
    public DateTime? DisbandedAtUtc { get; set; }
}

public sealed class SquadMembership
{
    public Guid Id { get; init; }
    public Guid SquadId { get; init; }
    // Only an ended membership may outlive the permanent deletion of its account.
    public Guid? AccountId { get; init; }
    public required string Role { get; set; }
    public DateTime JoinedAtUtc { get; init; }
    public DateTime? EndedAtUtc { get; set; }
    public string? EndReason { get; set; }
}

public sealed class SquadInvitation
{
    public Guid Id { get; init; }
    public Guid SquadId { get; init; }
    public required string CodeHash { get; init; }
    public string? ProtectedCode { get; init; }
    public DateTime? CreatedAtUtc { get; init; }
    public Guid? CreatedByAccountId { get; init; }
    public Guid? RequestId { get; init; }
    public DateTime ExpiresAtUtc { get; init; }
    public DateTime? RevokedAtUtc { get; set; }
}

internal sealed class SquadCreationRequest
{
    public Guid AccountId { get; init; }
    public Guid RequestId { get; init; }
    public Guid SquadId { get; init; }
    public required string InputHash { get; init; }
}

internal sealed class SquadJoinRequest
{
    public Guid AccountId { get; init; }
    public Guid RequestId { get; init; }
    public Guid MembershipId { get; init; }
    public required string CodeHash { get; init; }
}
