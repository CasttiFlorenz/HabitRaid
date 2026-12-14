namespace HabitRaid.Api.Modules.Raids.Domain;

internal sealed class RaidPreparation
{
    public Guid Id { get; init; }
    public Guid SquadId { get; init; }
    public int CurrentVersion { get; set; }
    public bool IsClosed { get; set; }
}

internal sealed class RaidPreparationVersion
{
    public Guid RaidPreparationId { get; init; }
    public int Version { get; init; }
    public int? PreviousVersion { get; init; }
    public Guid RaidRuleVersionId { get; init; }
    public DateTimeOffset CreatedAt { get; init; }
    public required string Objective { get; init; }
    public int DurationMinutes { get; init; }
    public required string Difficulty { get; init; }
}

internal sealed class RaidPreparationMember
{
    public Guid RaidPreparationId { get; init; }
    public int Version { get; init; }
    public Guid AccountId { get; init; }
    public Guid MembershipId { get; init; }
    public bool? Participating { get; set; }
    public DateTimeOffset? ConfirmedAt { get; set; }
}
