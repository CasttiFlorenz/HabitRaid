using System.Net;
using System.Text;
using System.Text.Json;
using HabitRaid.Api.Modules.Agent.Application;
using HabitRaid.Api.Modules.Agent.Infrastructure;
using HabitRaid.Api.Modules.CheckIns.Application;
using Microsoft.Extensions.Configuration;

internal static class WeeklyReportAdviceTests
{
    internal static async Task RunAsync()
    {
        var id = Guid.NewGuid();
        var week = new DateOnly(2026, 12, 14);
        var midnight = new DateTimeOffset(2026, 12, 20, 16, 0, 0, TimeSpan.Zero);
        Check(WeeklyReportScheduler.LastClosedWeek(midnight.AddTicks(-1)) == week.AddDays(-7) &&
            WeeklyReportScheduler.LastClosedWeek(midnight) == week &&
            WeeklyReportScheduler.LastClosedWeek(midnight.AddDays(5)) == week &&
            WeeklyReportScheduler.LastClosedWeek(midnight.AddDays(15)) == week.AddDays(14),
            "Shanghai Monday boundary and catch-up only for the most recently closed week");
        var stats = new WeekStatistics(week, week.AddDays(7), [new(id, "Private habit name", 5, "天", 2)]);
        const string good = """ {"advice":[{"code":"h1","text":"把打卡放进现有日程。","suggestedTarget":4}]} """;
        var old = JsonSerializer.Deserialize<WeeklyHabitAdvice>($$"""{"HabitId":"{{id}}","Text":"历史建议"}""");
        Check(old == new WeeklyHabitAdvice(id, "历史建议", null), "Existing reports remain readable");
        foreach (var protocol in new[] { "responses", "chat_completions" })
        {
            using var handler = new ModelHandler(protocol, good);
            using var client = new HttpClient(handler);
            var result = await Service(client, protocol).GenerateAsync(stats, default);
            Check(result is { Status: "Completed", CanRetry: false } && result.Statistics == stats &&
                result.Advice.Single() == new WeeklyHabitAdvice(id, "把打卡放进现有日程。", 4),
                "Known alias resolves to the original habit with untouched statistics");
            using var body = JsonDocument.Parse(handler.Input!);
            var sent = body.RootElement.GetProperty("habits").EnumerateArray().Single();
            Check(sent.EnumerateObject().Select(p => p.Name).ToHashSet().SetEquals(["code", "target", "completed", "unit"]) &&
                sent.GetProperty("unit").GetString() == "天" &&
                sent.GetProperty("code").GetString() == "h1" && sent.GetProperty("target").GetInt32() == 5 &&
                sent.GetProperty("completed").GetInt32() == 2 &&
                !handler.Input!.Contains(id.ToString()) && !handler.Input.Contains(stats.Habits[0].Name),
                "Only the anonymous alias, unit and two numbers enter the request");
            var empty = await Service(client, protocol).GenerateAsync(stats with { Habits = [] }, default);
            Check(empty is { Status: "Empty", CanRetry: false, Advice.Length: 0 } && handler.Requests == 1,
                "Empty weeks skip model calls");
        }

        foreach (var output in new[]
        {
            """ {"advice":[{"code":"h999","text":"试着安排时间","suggestedTarget":3}]} """,
            """ {"advice":[{"code":"h1","text":"改成7天","suggestedTarget":3}]} """,
            """ {"advice":[{"code":"h1","text":"安排提醒","target":9,"suggestedTarget":3}]} """,
            """ {"advice":[{"code":"h1","text":"安排提醒"}]} """,
            """ {"advice":[{"code":"h1","text":"安排提醒","suggestedTarget":0}]} """,
            """ {"advice":[{"code":"h1","text":"安排提醒","suggestedTarget":8}]} """,
            """ {"advice":[{"code":"h1","text":"安排提醒","suggestedTarget":2.5}]} """,
            """ {"advice":[null]} """,
            """ {"advice":[{"code":"h1","text":" ","suggestedTarget":3}]} """,
            """ {"advice":[]} """,
            "{"
        })
        {
            using var client = new HttpClient(new ModelHandler("responses", output));
            VerifyFailure(await Service(client, "responses").GenerateAsync(stats, default), stats);
        }
        // A valid first item cannot mask a missing second habit.
        var pair = stats with { Habits = [stats.Habits[0], new(Guid.NewGuid(), "Another", 3, "次", 1)] };
        using (var partial = new HttpClient(new ModelHandler("responses", good)))
            VerifyFailure(await Service(partial, "responses").GenerateAsync(pair, default), pair);
        const string mixed = """
            {"advice":[{"code":"h2","text":"按周分散安排。","suggestedTarget":10},
                       {"code":"h1","text":"周末留出备用时段。","suggestedTarget":7}]}
            """;
        using (var mixedClient = new HttpClient(new ModelHandler("chat_completions", mixed)))
        {
            var result = await Service(mixedClient, "chat_completions").GenerateAsync(pair, default);
            var byId = result.Advice.ToDictionary(x => x.HabitId);
            Check(result.Status == "Completed" && byId[id].SuggestedTarget == 7 &&
                byId[pair.Habits[1].HabitId].SuggestedTarget == 10, "Mixed targets and reordered advice");
        }
        foreach (var completed in new[] { 5, 6 })
        {
            var reached = stats with { Habits = [stats.Habits[0] with { Completed = completed }] };
            using var wrong = new HttpClient(new ModelHandler("chat_completions", good));
            VerifyFailure(await Service(wrong, "chat_completions").GenerateAsync(reached, default), reached);
            using var maintained = new HttpClient(new ModelHandler("chat_completions",
                """{"advice":[{"code":"h1","text":"维持当前节奏。","suggestedTarget":5}]}"""));
            Check((await Service(maintained, "chat_completions").GenerateAsync(reached, default))
                .Advice.Single().SuggestedTarget == 5, "Reached and exceeded targets stay unchanged");
        }
        using var slow = new HttpClient(new ModelHandler("responses", good, timeout: true))
            { Timeout = TimeSpan.FromMilliseconds(100) };
        VerifyFailure(await Service(slow, "responses").GenerateAsync(stats, default), stats);
        Console.WriteLine("Weekly advice alias, privacy, failure fallback and empty-week tests passed.");
    }

    private static WeeklyReportAdviceService Service(HttpClient client, string protocol) =>
        new(new(client, new TestAgentEndpoint(new ConfigurationBuilder().AddInMemoryCollection(new Dictionary<string, string?>
        {
            ["Agent:ApiKey"] = "test-key", ["Agent:Model"] = "test-model", ["Agent:Protocol"] = protocol
        }).Build())));

    private static void VerifyFailure(WeeklyReportAdvice result, WeekStatistics original) =>
        Check(result is { Status: "Failed", CanRetry: true, Advice.Length: 0 } && result.Statistics == original,
            "Failed advice must keep the exact statistics available for retry");

    private static void Check(bool value, string message)
    {
        if (!value) throw new InvalidOperationException(message);
    }

    private sealed class ModelHandler(string protocol, string output, bool timeout = false) : HttpMessageHandler
    {
        internal int Requests { get; private set; }
        internal string? Input { get; private set; }

        protected override async Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken ct)
        {
            Requests++;
            if (timeout) await Task.Delay(Timeout.InfiniteTimeSpan, ct);
            using var payload = JsonDocument.Parse(await request.Content!.ReadAsStringAsync(ct));
            var chat = protocol == "chat_completions";
            Check(request.RequestUri!.AbsolutePath == (chat ? "/v1/chat/completions" : "/v1/responses") &&
                request.Headers.Authorization?.Parameter == "test-key", "Uses the configured Agent transport");
            Input = chat ? payload.RootElement.GetProperty("messages")[1].GetProperty("content").GetString()
                : payload.RootElement.GetProperty("input").GetString();
            object envelope = chat ? new { choices = new[] { new { message = new { content = output } } } }
                : new { status = "completed", output = new[]
                    { new { type = "message", content = new[] { new { type = "output_text", text = output } } } } };
            return new(HttpStatusCode.OK)
            {
                Content = new StringContent(JsonSerializer.Serialize(envelope), Encoding.UTF8, "application/json")
            };
        }
    }
}
