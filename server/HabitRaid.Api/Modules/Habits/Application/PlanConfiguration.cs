namespace HabitRaid.Api.Modules.Habits.Application;

internal sealed record SavePlanRequest(Guid? RequestId, int? ExpectedVersion, string? Method,
    int? WeeklyTargetDays, int? TargetCount, int? TargetDurationSeconds, string? Unit, int? WeeklyTargetCount = null)
{
    public string? Validate()
    {
        if (RequestId is null || RequestId == Guid.Empty)
            return "invalid_request_id";
        if (ExpectedVersion is null or < 1 or int.MaxValue)
            return "invalid_expected_version";
        if (Method == "review")
            return WeeklyTargetCount is > 0 && WeeklyTargetDays == null && TargetCount == null &&
                TargetDurationSeconds == null && Unit is null or "次" ? null : "invalid_weekly_target";
        if (WeeklyTargetCount != null) return "invalid_weekly_target";
        if (WeeklyTargetDays is null or < 1 or > 7)
            return "invalid_weekly_target";
        return Method switch
        {
            "count" when TargetCount is >= 1 and <= 100000 && TargetDurationSeconds is null &&
                (Unit is null || Unit.Trim() is { Length: >= 1 and <= 40 } unit && !unit.Contains('\0')) => null,
            "timed" when TargetDurationSeconds is >= 60 and <= 86400 && TargetCount is null &&
                string.IsNullOrWhiteSpace(Unit) => null,
            "count" => "invalid_count_target",
            "timed" => "invalid_duration_target",
            _ => "unsupported_method"
        };
    }
}
