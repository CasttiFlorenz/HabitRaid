namespace HabitRaid.Api.Modules.CheckIns.Application;

// Check-ins and raid nights share the same civil day, independent of account/device settings.
internal static class CheckInCalendar
{
    internal const string Zone = "Asia/Shanghai";
    private static readonly TimeSpan BeijingOffset = TimeSpan.FromHours(8);

    internal static DateOnly DateAt(DateTime utc) => DateOnly.FromDateTime(utc + BeijingOffset);

    internal static DateTime StartUtc(DateOnly date) =>
        date.ToDateTime(TimeOnly.MinValue, DateTimeKind.Utc) - BeijingOffset;
}
