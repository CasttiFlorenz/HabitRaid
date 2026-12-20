namespace HabitRaid.Api.Modules.CheckIns.Domain;

// A tap is an idempotent request, not a completed check-in or an income source.
internal sealed class CountIncrement
{
    public Guid AccountId { get; init; }
    public Guid RequestId { get; init; }
    public Guid HabitId { get; init; }
    public int PlanVersion { get; init; }
    public DateOnly CheckInDate { get; init; }
    public int ActualValue { get; init; }
    public bool Open { get; set; }
    public required string ResponseJson { get; init; }
}
