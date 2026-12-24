using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.CheckIns.Domain;
using System.Text.Json;

static void Check(bool assertion, string message)
{
    if (!assertion)
        throw new InvalidOperationException(message);
}

var monday = new DateOnly(2026, 12, 7);
var sunday = monday.AddDays(6);
Check(CheckInRules.WeekOf(monday) == (monday, monday.AddDays(7)), "Monday starts the week");
Check(CheckInRules.WeekOf(sunday) == (monday, monday.AddDays(7)), "Sunday is part of the same week");
Check(CheckInRules.WeekOf(sunday.AddDays(1)) == (monday.AddDays(7), monday.AddDays(14)), "Monday rolls over");

foreach (var count in new int?[] { null, -1, 0, CheckInRules.MaximumCount + 1 })
    Check(!CheckInRules.IsCountInputValid(count, "pages"), $"Count {count} is invalid");
foreach (var count in new[] { 1, 10, CheckInRules.MaximumCount })
    Check(CheckInRules.IsCountInputValid(count, "pages"), $"Count {count} is valid");
Check(CheckInRules.IsCountInputValid(10, null), "New clients can omit the count unit");
Check(!CheckInRules.IsCountInputValid(0, null), "An omitted unit must not bypass count bounds");
foreach (var unit in new[] { "", new string('a', 41) })
    Check(!CheckInRules.IsCountInputValid(10, unit), "Malformed explicit units are rejected");
Check(CheckInRules.CompletionRatio(9, 10) == 0.9m && CheckInRules.CompletionRatio(10, 10) == 1m &&
    CheckInRules.CompletionRatio(12, 10) == 1.2m, "Completion ratio reflects the submitted amount");
Check(CheckInRules.PointsFor("Count") == 1 && CheckInRules.PointsFor("Timer") == 1, "Version 1 awards one point");

var start = new DateTime(2026, 12, 7, 12, 0, 0, DateTimeKind.Utc);
var timer = new CheckInTimer { StartedAtUtc = start, RunningSinceUtc = start };
Check(!CheckInRules.TryTransition(timer, "resume", start), "Cannot resume a running timer");
Check(CheckInRules.TryTransition(timer, "pause", start.AddSeconds(20)), "Can pause a running timer");
Check(timer.StateVersion == 2 && timer.Status == TimerStatus.Paused, "Pause advances the state");
Check(!CheckInRules.TryTransition(timer, "pause", start.AddSeconds(30)), "A second pause is rejected");
Check(CheckInRules.TimerTicks(timer, start.AddMinutes(5)) == TimeSpan.FromSeconds(20).Ticks,
    "Pausing freezes the recorded time");
Check(CheckInRules.TryTransition(timer, "resume", start.AddMinutes(5)), "Can resume a paused timer");
Check(timer.StateVersion == 3 && timer.Status == TimerStatus.Running, "Resume advances the state");
Check(CheckInRules.TimerTicks(timer, start.AddMinutes(6)) == TimeSpan.FromSeconds(80).Ticks,
    "Elapsed time excludes paused time");
Check(CheckInRules.TimerTicks(timer, start.AddHours(25)) == TimeSpan.FromDays(1).Ticks,
    "Elapsed time is capped at the maximum plan duration");
Console.WriteLine("Check-in rules, calendar and timer transition unit tests passed.");

WeeklyProgressTests.Run();
ReviewDecisionTests.Run();
ReviewSubmissionSelectionTests.Run();

var checkInId = Guid.NewGuid();
var raidRunId = Guid.NewGuid();
var raidActionId = Guid.NewGuid();
var credit = new ActionPointLedgerResponse(Guid.NewGuid(), checkInId, "Credit", 1, 1,
    "CheckInCompleted", start, null, null);
var reversal = credit with { Id = Guid.NewGuid(), Direction = "Debit", Reason = "CheckInWithdrawn" };
var spend = new ActionPointLedgerResponse(Guid.NewGuid(), null, "Debit", 1, 1, "RaidAction", start,
    raidRunId, raidActionId);
var json = new JsonSerializerOptions(JsonSerializerDefaults.Web);
foreach (var entry in new[] { credit, reversal })
{
    var body = JsonSerializer.SerializeToElement(entry, json);
    Check(body.GetProperty("sourceId").GetGuid() == checkInId && body.GetProperty("checkInId").GetGuid() == checkInId
        && !body.TryGetProperty("raidRunId", out _) && !body.TryGetProperty("raidActionId", out _),
        "Check-in postings refer to the original check-in");
}
var spendBody = JsonSerializer.SerializeToElement(spend, json);
Check(spendBody.GetProperty("sourceId").GetGuid() == raidActionId
    && spendBody.GetProperty("checkInId").ValueKind == JsonValueKind.Null
    && spendBody.GetProperty("raidRunId").GetGuid() == raidRunId
    && spendBody.GetProperty("raidActionId").GetGuid() == raidActionId,
    "Raid spending refers to the action and retains a null check-in ID");
Console.WriteLine("Action-point ledger source contract passed.");
