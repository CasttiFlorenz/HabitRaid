using System.Net;
using System.Text.Json;
using System.Text.Json.Serialization;
using System.Text.RegularExpressions;

[assembly: System.Runtime.CompilerServices.InternalsVisibleTo("HabitRaid.Agent.Tests")]

namespace HabitRaid.Api.Modules.Agent.Application;

internal static class HabitKnowledge
{
    private sealed record Response([property: JsonPropertyName("message")] Results? Message);
    private sealed record Results([property: JsonPropertyName("items")] Work?[]? Items);
    private sealed record Work(
        [property: JsonPropertyName("title")] string?[]? Titles,
        [property: JsonPropertyName("DOI")] string? Doi,
        [property: JsonPropertyName("abstract")] string? Abstract);

    private static readonly HttpClient Client = new(new SocketsHttpHandler
    {
        AllowAutoRedirect = false, UseCookies = false, ActivityHeadersPropagator = null,
        AutomaticDecompression = DecompressionMethods.All, PooledConnectionLifetime = TimeSpan.FromMinutes(5)
    });
    private static readonly SemaphoreSlim Gate = new(1, 1);
    private static readonly Dictionary<string, (DateTimeOffset Expires, string? Text)> Cache = new();

    internal static Task<string?> LookupAsync(string topic, CancellationToken cancellationToken) =>
        LookupAsync(topic, Client, cancellationToken);

    // The provider supplies an anonymized search phrase, never the original goal or preferences.
    internal static async Task<string?> LookupAsync(string topic, HttpClient client, CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();
        if (string.IsNullOrEmpty(topic) || topic.Length > 48 ||
            !Regex.IsMatch(topic, @"\A[a-z]{2,20}( [a-z]{2,20}){0,2}\z")) return null;

        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        timeout.CancelAfter(TimeSpan.FromSeconds(4));
        try
        {
            if (client != Client) return await FetchAsync(topic, client, timeout.Token);
            await Gate.WaitAsync(timeout.Token);
            try
            {
                if (Cache.TryGetValue(topic, out var entry) && entry.Expires > DateTimeOffset.UtcNow)
                    return entry.Text;
                if (Cache.Count >= 128) Cache.Remove(Cache.Keys.First());
                Cache[topic] = (DateTimeOffset.UtcNow.AddSeconds(30), null);
                var text = await FetchAsync(topic, client, timeout.Token);
                if (text != null) Cache[topic] = (DateTimeOffset.UtcNow.AddHours(6), text);
                return text;
            }
            finally { Gate.Release(); }
        }
        catch (OperationCanceledException) when (!cancellationToken.IsCancellationRequested) { return null; }
        catch (Exception ex) when (ex is HttpRequestException or IOException or RegexMatchTimeoutException or JsonException)
        {
            return null;
        }
    }

    private static async Task<string?> FetchAsync(string topic, HttpClient client, CancellationToken token)
    {
        var url = $"https://api.crossref.org/works?query.title={Uri.EscapeDataString(topic)}" +
                  "&filter=has-abstract:true&rows=12&select=title,DOI,abstract";
        using var request = new HttpRequestMessage(HttpMethod.Get, url);
        request.Headers.UserAgent.ParseAdd("HabitRaid/1.0 (https://github.com/CasttiFlorenz/HabitRaid)");
        using var response = await client.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, token);
        const int limit = 256 * 1024;
        if (response.StatusCode != HttpStatusCode.OK || response.Content.Headers.ContentLength > limit) return null;
        await response.Content.LoadIntoBufferAsync(limit, token);
        var json = await response.Content.ReadAsByteArrayAsync(token);
        var works = JsonSerializer.Deserialize<Response>(json)?.Message?.Items;
        if (works == null) return null;

        string? best = null;
        var bestScore = 0;
        var words = topic.Split(' ').Distinct().ToArray();
        // Without evidence of a personal activity, require the terms to occur close together in order.
        var phrase = @"\b" + string.Join(@"\b(?:\W+\w+){0,5}\W+\b", words) + @"\b";
        foreach (var work in works.Take(12))
        {
            token.ThrowIfCancellationRequested();
            if (work?.Titles?.FirstOrDefault() is not { Length: <= 512 } rawTitle ||
                work.Abstract is not { Length: >= 40 and <= 16000 } ||
                work.Doi is not { Length: <= 180 } ||
                !Regex.IsMatch(work.Doi, @"\A10\.\d{4,9}/[-._;()/:a-zA-Z0-9]+\z") ||
                work.Doi.Contains("..")) continue;

            var title = Clean(rawTitle);
            if (title.Length > 160 || Matches(title, words) != words.Length) continue;
            var text = Clean(work.Abstract);
            const RegexOptions options = RegexOptions.IgnoreCase | RegexOptions.CultureInvariant;
            var humanContext = Regex.IsMatch(text,
                @"\b(daily|individuals?|students?|participants?|players?|learners?|teachers?|beginners?|novices?|adults?|people|humans?|skills?|habits?|routines?)\b", options);
            if (!humanContext && !Regex.IsMatch(title, phrase, options)) continue;
            var synthesis = Regex.IsMatch(title + " " + text,
                @"\b(guidelines?|recommendations?|systematic review|meta.analysis|consensus|this review)\b", options);
            foreach (var sentence in Regex.Split(text, @"(?<=[.!?]) +"))
            {
                if (sentence.Length is < 40 or > 320) continue;
                var hits = Matches(sentence, words);
                if (hits == 0) continue;
                var actionable = Regex.IsMatch(sentence,
                    @"\b(recommend\w*|guideline\w*|improv\w*|strateg\w*|benefit\w*|daily|should|helps?|regular\w*)\b",
                    RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);
                var score = hits * 4 + (humanContext ? 6 : 0) + (actionable ? 5 : 0) + (synthesis ? 6 : 0)
                    + (title.Contains(topic, StringComparison.OrdinalIgnoreCase) ? 2 : 0)
                    + (sentence.Contains(topic, StringComparison.OrdinalIgnoreCase) ? 1 : 0);
                if (score <= bestScore) continue;
                bestScore = score;
                // Only cite the identifier. Never fetch result links or follow redirects.
                best = $"来源：{title}（Crossref 文献索引）\nhttps://doi.org/{work.Doi}\n摘要摘录：{sentence}";
            }
        }
        return best;
    }

    private static int Matches(string text, string[] words) =>
        words.Count(word => Regex.IsMatch(text, $@"\b{word}\b", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant));

    private static string Clean(string raw)
    {
        var text = Regex.Replace(WebUtility.HtmlDecode(raw),
            @"<(script|style)\b[^>]*>.*?</\1>|<!--.*?-->|<[^>]+>", " ",
            RegexOptions.IgnoreCase | RegexOptions.Singleline, TimeSpan.FromMilliseconds(100));
        return Regex.Replace(text, @"\s+", " ").Trim();
    }
}
