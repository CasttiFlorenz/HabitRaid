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
        你是 HabitRaid 的周报助手。按输入顺序为每个匿名习惯各写一条简洁的中文建议。
        对比 completed 和 target，先判断未开始、部分完成、刚好达标或超额完成，再给出下周目标和具体时间安排。
        未开始时建议降低起步门槛，完成较少时建议暂调至可持续的频率，接近目标时安排补足缺口的时段；
        达标时建议维持节奏，超额时尊重实际负担，不强制加量。时间安排要给出可操作的日程锚点或备用时段。
        备用时段必须留在同一自然周内，不建议跨周补打。不要假定用户通勤、加班或固定作息。
        不猜测习惯内容、身份、既有作息或未完成的原因。避免空泛鼓励、统一套话、重复建议和占位符。
        每条 text 用自然语言写成一至两句话，不含数字、代号、标题或列表。仅在 code 中使用原输入代号。
        只返回 JSON 对象，advice 数组中每个元素仅含 code 和 text，每个输入代号恰好出现一次。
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
        if (output.Advice is not { Length: > 0 } advice || advice.Length != habits.Length)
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
