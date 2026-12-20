namespace HabitRaid.Api.Modules.CheckIns.Application;

internal sealed record SubmitCheckInRequest(Guid RequestId, int PlanVersion, int? Count, string? Unit, Guid? TimerId,
    bool Increment = false);
internal sealed record TodayProgress(Guid HabitId, int PlanVersion, DateOnly CheckInDate, int ActualValue,
    int TargetValue, bool Completed);
internal sealed record StartTimerRequest(Guid RequestId, int PlanVersion);
internal sealed record ChangeTimerRequest(string? Action, int StateVersion);

internal sealed record CheckInResponse(Guid Id, Guid HabitId, int PlanVersion, DateOnly CheckInDate,
    DateTime SubmittedAtUtc, string Status, string Method, int ActualValue, int TargetValue, string? Unit,
    Guid? TimerId, decimal CompletionRatio, WeeklyProgress Week, int PointsAwarded, long ActionPointBalance,
    int RuleVersion);

internal sealed record WeeklyProgress(DateOnly Start, DateOnly EndExclusive, int TargetDays, int AchievedDays,
    bool TargetMet);

internal sealed record TimerResponse(Guid Id, Guid HabitId, int PlanVersion, string Status, int StateVersion,
    DateTime StartedAtUtc, DateTime? RunningSinceUtc, int ElapsedSeconds, DateTime ExpiresAtUtc);

internal sealed record CheckInError(string ErrorCode, int? ActualValue = null, int? TargetValue = null,
    decimal? CompletionRatio = null);

internal sealed record CheckInResult<T>(T? Value, int Status, CheckInError? Error) where T : class
{
    internal static CheckInResult<T> Ok(T value, int status = 200) => new(value, status, null);
    internal static CheckInResult<T> Reject(int status, string code) => new(null, status, new(code));
}
