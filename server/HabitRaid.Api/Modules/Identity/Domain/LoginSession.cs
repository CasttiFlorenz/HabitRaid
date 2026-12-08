namespace HabitRaid.Api.Modules.Identity.Domain;

// A row represents one login. Ending it does not remove the owning account.
public sealed class LoginSession
{
    public Guid Id { get; init; }
    public Guid AccountId { get; init; }
    public DateTime StartedAtUtc { get; init; }
    public DateTime? EndedAtUtc { get; private set; }

    public bool IsActive => EndedAtUtc is null;

    public void End(DateTime endedAtUtc)
    {
        if (endedAtUtc.Kind != DateTimeKind.Utc || endedAtUtc < StartedAtUtc)
            throw new ArgumentOutOfRangeException(nameof(endedAtUtc));
        EndedAtUtc ??= endedAtUtc;
    }
}
