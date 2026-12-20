using System.Net;
using System.Text;
using System.Text.RegularExpressions;

[assembly: System.Runtime.CompilerServices.InternalsVisibleTo("HabitRaid.Agent.Tests")]

namespace HabitRaid.Api.Modules.Agent.Application;

internal static class HabitKnowledge
{
    private sealed record Source(string[] Topics, string Name, string Url, string[] Required)
    {
        public readonly SemaphoreSlim Gate = new(1, 1);
        public string? Excerpt;
        public DateTimeOffset Expires;
    }

    // Classify locally. Only editorially selected public pages are requested, never user URLs.
    private static readonly Source[] Sources =
    [
        new(["喝水", "饮水", "补水", "白开水", "drink water", "hydration"],
            "中国疾控中心", "https://www.chinacdc.cn/jkkp/yyjk/swyy/202408/t20240825_295596.html",
            ["温和", "低身体活动", "成年男性", "1700", "女性", "1500", "毫升"]),
        new(["睡眠", "睡觉", "早睡", "熬夜", "作息", "sleep", "bedtime"],
            "中国疾控中心", "https://www.chinacdc.cn/jkkp/mxfcrb/shfk/202609/t20260910_1839986.html",
            ["成年人", "7", "9", "小时睡眠", "规律作息"]),
        new(["运动", "快走", "跑步", "游泳", "骑行", "慢跑", "健身", "有氧", "exercise", "running", "jogging", "cycling"],
            "中国疾控中心", "https://literature.chinacdc.cn/xuekefuwu/gonggongweishengxueshuredianzhuiz/202507/t20250731_309094.html",
            ["成年人", "每周", "150", "300", "中等强度", "运动"]),
        new(["护眼", "远眺", "用眼", "眼疲劳", "eye strain"],
            "中国疾控中心", "https://www.chinacdc.cn/jkkp/mxfcrb/zlaz_14302/202603/t20260303_315262.html",
            ["用眼", "20分钟", "远眺", "20秒"])
    ];

    private static readonly HttpClient Client = new(new SocketsHttpHandler
    {
        AllowAutoRedirect = false, UseCookies = false, ActivityHeadersPropagator = null,
        AutomaticDecompression = DecompressionMethods.All, PooledConnectionLifetime = TimeSpan.FromMinutes(5)
    });

    internal static Task<string?> LookupAsync(string goal, CancellationToken cancellationToken) =>
        LookupAsync(goal, Client, cancellationToken);

    internal static async Task<string?> LookupAsync(string goal, HttpClient client, CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();
        var source = Sources.FirstOrDefault(s => s.Topics.Any(word => goal.Contains(word, StringComparison.OrdinalIgnoreCase)));
        if (source is null) return null;

        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        timeout.CancelAfter(TimeSpan.FromSeconds(2));
        var cache = ReferenceEquals(client, Client);
        try
        {
            await source.Gate.WaitAsync(timeout.Token);
            try
            {
                if (cache && source.Expires > DateTimeOffset.UtcNow) return source.Excerpt;
                if (cache)
                {
                    source.Excerpt = null;
                    source.Expires = DateTimeOffset.UtcNow.AddSeconds(30);
                }
                var text = await FetchAsync(source, client, timeout.Token);
                if (cache && text != null)
                {
                    source.Excerpt = text;
                    source.Expires = DateTimeOffset.UtcNow.AddHours(6);
                }
                return text;
            }
            finally { source.Gate.Release(); }
        }
        catch (OperationCanceledException) when (!cancellationToken.IsCancellationRequested) { return null; }
        catch (Exception ex) when (ex is HttpRequestException or IOException or RegexMatchTimeoutException) { return null; }
    }

    private static async Task<string?> FetchAsync(Source source, HttpClient client, CancellationToken token)
    {
        using var response = await client.GetAsync(source.Url, HttpCompletionOption.ResponseHeadersRead, token);
        const int limit = 256 * 1024;
        if (response.StatusCode != HttpStatusCode.OK || response.Content.Headers.ContentLength > limit) return null;
        await response.Content.LoadIntoBufferAsync(limit, token);
        var html = Encoding.UTF8.GetString(await response.Content.ReadAsByteArrayAsync(token));
        var plain = Regex.Replace(html, @"<(script|style)\b[^>]*>.*?</\1>|<!--.*?-->|(?<boundary></?(?:p|div|li|section|h[1-6]|br|td)\b[^>]*>)|<[^>]+>",
            match => match.Groups["boundary"].Success ? "\n" : "",
            RegexOptions.IgnoreCase | RegexOptions.Singleline, TimeSpan.FromMilliseconds(100));
        foreach (var line in WebUtility.HtmlDecode(plain).Split(['。', '！', '？', '\n', '\r']))
        {
            var sentence = line.Trim();
            if (sentence.Length is 0 or > 180 || sentence.Contains('<') || sentence.Contains('>')) continue;
            var normalized = string.Concat(sentence.Where(c => !char.IsWhiteSpace(c)));
            if (source.Required.All(term => normalized.Contains(term, StringComparison.Ordinal)))
                return $"来源：{source.Name}\n{source.Url}\n{sentence}。";
        }
        return null;
    }
}
