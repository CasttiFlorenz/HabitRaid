using System.Text.Json;
using System.Text.Json.Serialization;
using HabitRaid.Api.Modules.CheckIns.Application;

namespace HabitRaid.Api.Modules.Agent.Application;

internal sealed record WeeklyHabitAdvice(Guid HabitId, string Text, int? SuggestedTarget = null);
internal sealed record WeeklyReportAdvice(WeekStatistics Statistics, WeeklyHabitAdvice[] Advice, string Status, bool CanRetry);

internal sealed class WeeklyReportAdviceService(OpenAiWeeklyAdviceProvider provider)
{
    internal async Task<WeeklyReportAdvice> GenerateAsync(WeekStatistics statistics, CancellationToken ct,
        Guid accountId = default)
    {
        if (statistics.Habits.Length == 0) return new(statistics, [], "Empty", false);

        try
        {
            return new(statistics, await provider.GenerateAsync(statistics.Habits, ct, accountId),
                "Completed", false);
        }
        catch (AgentModelException)
        {
            return new(statistics, [], "Failed", true);
        }
    }
}

internal sealed class OpenAiWeeklyAdviceProvider(HttpClient client, IAgentEndpointSource settings)
{
    private const string Instructions = """
        你是 HabitRaid 的周报助手。按输入顺序为每个匿名习惯各写一条简洁的中文建议。
        对比 completed 和 target，先判断未开始、部分完成、刚好达标或超额完成，再给出下周目标和具体时间安排。
        为每项选择合理的下周频率 suggestedTarget，单位与 unit 一致。天为一至七的整数，次为正整数且可超过七次。
        达标或超额时必须维持原目标，suggestedTarget 等于 target。仅在未达标时可调整频率。
        文字须与建议频率一致，界面另行展示数值。
        建议可执行的排期动作，如周初圈定空档，遇冲突改至同周备用时段。
        不建议跨周补打。不假定习惯适合睡前、通勤等特定场景，也不假定用户有固定作息。
        不猜测习惯内容、身份、既有作息或未完成的原因。避免空泛鼓励、统一套话、重复建议和占位符。
        每条 text 用自然语言写成一至两句话，不含数字、代号、标题或列表。仅在 code 中使用原输入代号。
        只返回 JSON 对象，advice 数组中每个元素仅含 code、suggestedTarget 和 text，每个输入代号恰好出现一次。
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
                        type = "object", additionalProperties = false, required = new[] { "code", "text", "suggestedTarget" },
                        properties = new { code = new { type = "string" }, text = new { type = "string" },
                            suggestedTarget = new { type = "integer", minimum = 1 } }
                    }
                }
            }
        }
    };

    [JsonUnmappedMemberHandling(JsonUnmappedMemberHandling.Disallow)]
    private sealed record ModelAdvice(string? Code, string? Text, int? SuggestedTarget);

    [JsonUnmappedMemberHandling(JsonUnmappedMemberHandling.Disallow)]
    private sealed record ModelOutput(ModelAdvice?[]? Advice);

    internal async Task<WeeklyHabitAdvice[]> GenerateAsync(HabitStatistics[] habits, CancellationToken ct,
        Guid accountId)
    {
        var byCode = habits.Select((habit, index) => (Code: $"h{index + 1}", Habit: habit))
            .ToDictionary(x => x.Code, x => x.Habit, StringComparer.Ordinal);
        var input = JsonSerializer.Serialize(new
        {
            habits = byCode.Select(pair => new { code = pair.Key, target = pair.Value.Target,
                completed = pair.Value.Completed, unit = pair.Value.Unit })
        });
        var output = await OpenAiAgentTransport.SendAsync<ModelOutput>(client,
            await settings.ResolveAsync(accountId, ct),
            Instructions, input, Format, ct);
        if (output.Advice is not { Length: > 0 } advice || advice.Length != habits.Length)
            throw new AgentModelException("invalid_output");

        var seen = new HashSet<string>(StringComparer.Ordinal);
        var result = new List<WeeklyHabitAdvice>(advice.Length);
        foreach (var item in advice)
        {
            if (item?.Code is not { } code || !byCode.TryGetValue(code, out var habit) || !seen.Add(code)
                || item.SuggestedTarget is not > 0 || (habit.Unit == "天" && item.SuggestedTarget > 7)
                || (habit.Completed >= habit.Target && item.SuggestedTarget != habit.Target)
                || item.Text?.Trim() is not { Length: > 0 and <= 160 } text || text.Any(char.IsDigit))
                throw new AgentModelException("invalid_output");
            result.Add(new(habit.HabitId, text, item.SuggestedTarget));
        }
        return [.. result];
    }
}
