using System.Globalization;

namespace HabitRaid.Api.Testing;

// Activated only in Testing with an explicit local file; no HTTP clock-control endpoint.
internal sealed class FileClock(string path) : TimeProvider
{
    public override DateTimeOffset GetUtcNow() => DateTimeOffset.Parse(
        File.ReadAllText(path).Trim(), CultureInfo.InvariantCulture,
        DateTimeStyles.AssumeUniversal).ToUniversalTime();
}
