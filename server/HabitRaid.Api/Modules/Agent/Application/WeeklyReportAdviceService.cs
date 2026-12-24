using System.Text.Json;
using System.Text.Json.Serialization;
using HabitRaid.Api.Modules.CheckIns.Application;

namespace HabitRaid.Api.Modules.Agent.Application;

internal sealed record WeeklyHabitAdvice(Guid HabitId, string Text);
internal sealed record WeeklyReportAdvice(WeekStatistics Statistics, WeeklyHabitAdvice[] Advice, string Status, bool CanRetry);

internal sealed class WeeklyReportAdviceService(OpenAiWeeklyAdviceProvider provider)
{
    internal async Task<WeeklyReportAdvice> GenerateAsync(WeekStatistics statistics, CancellationToken ct)
    {
        if (statistics.Habits.Length == 0) return new(statistics, [], "Empty", false);

        try
        {
            return new(statistics, await provider.GenerateAsync(statistics.Habits, ct), "Completed", false);
        }
        catch (AgentModelException)
        {
            return new(statistics, [], "Failed", true);
        }
    }
}

internal sealed class OpenAiWeeklyAdviceProvider(HttpClient client, IConfiguration configuration)
{
    private const string Instructions = """
        你是 HabitRaid 的周报助手。根据每个匿名习惯的完成量与目标，给出简短、可执行的中文建议。
        你只知道完成情况，不要推测习惯内容、身份或原因。仅引用输入中出现的习惯代号，每个代号最多一次。
        用定性建议，不要复述、修改或推算数字。只返回 JSON 对象，格式为
        {"advice":[{"code":"h1","text":"尝试将打卡安排到每天固定的时段。"}]}。
        """;

    private static readonly object Format = new
    {
        type = "json_schema", name = "habitraid_weekly_advice", strict = true,
        schema = new
        {
            type = "object", additionalProperties = false, required = new[] { "advice" },
            properties = new
            {
                advice = new
                {
                    type = "array",
                    items = new
                    {
                        type = "object", additionalProperties = false, required = new[] { "code", "text" },
                        properties = new { code = new { type = "string" }, text = new { type = "string" } }
                    }
                }
            }
        }
    };

    [JsonUnmappedMemberHandling(JsonUnmappedMemberHandling.Disallow)]
    private sealed record ModelAdvice(string? Code, string? Text);

    [JsonUnmappedMemberHandling(JsonUnmappedMemberHandling.Disallow)]
    private sealed record ModelOutput(ModelAdvice?[]? Advice);

    internal async Task<WeeklyHabitAdvice[]> GenerateAsync(HabitStatistics[] habits, CancellationToken ct)
    {
        var byCode = habits.Select((habit, index) => (Code: $"h{index + 1}", Habit: habit))
            .ToDictionary(x => x.Code, x => x.Habit, StringComparer.Ordinal);
        var input = JsonSerializer.Serialize(new
        {
            habits = byCode.Select(pair => new { code = pair.Key, target = pair.Value.Target, completed = pair.Value.Completed })
        });
        var output = await OpenAiAgentTransport.SendAsync<ModelOutput>(client,
            OpenAiAgentTransport.ReadEndpoint(configuration), Instructions, input, Format, ct);
        if (output.Advice is not { Length: > 0 } advice || advice.Length > habits.Length)
            throw new AgentModelException("invalid_output");

        var seen = new HashSet<string>(StringComparer.Ordinal);
        var result = new List<WeeklyHabitAdvice>(advice.Length);
        foreach (var item in advice)
        {
            if (item?.Code is not { } code || !byCode.TryGetValue(code, out var habit) || !seen.Add(code)
                || item.Text?.Trim() is not { Length: > 0 and <= 160 } text || text.Any(char.IsDigit))
                throw new AgentModelException("invalid_output");
            result.Add(new(habit.HabitId, text));
        }
        return [.. result];
    }
}
