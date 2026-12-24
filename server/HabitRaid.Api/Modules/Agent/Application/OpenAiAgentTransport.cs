using System.Net;
using System.Net.Http.Headers;
using System.Text;
using System.Text.Json;

namespace HabitRaid.Api.Modules.Agent.Application;

internal static class OpenAiAgentTransport
{
    internal sealed record Endpoint(string BaseUrl, string Key, string Model, string Protocol);

    internal static Endpoint ReadEndpoint(IConfiguration configuration)
    {
        var key = configuration["Agent:ApiKey"];
        var model = configuration["Agent:Model"];
        var baseUrl = configuration["Agent:BaseUrl"]?.TrimEnd('/') ?? "https://api.openai.com/v1";
        var protocol = configuration["Agent:Protocol"] ?? "responses";
        if (string.IsNullOrWhiteSpace(key) || string.IsNullOrWhiteSpace(model))
            throw new AgentModelException("model_unavailable");

        if (protocol is not ("responses" or "chat_completions"))
            throw new AgentModelException("model_unavailable");
        return new(baseUrl, key, model, protocol);
    }

    internal static async Task<T> SendAsync<T>(HttpClient client, Endpoint endpoint,
        string instructions, string input, object format, CancellationToken cancellationToken) where T : class
    {
        var model = endpoint.Model;
        var protocol = endpoint.Protocol;
        var responsesPayload = new { model, store = false, instructions, text = new { format }, input };
        object payload = protocol == "chat_completions" ? new
        {
            model,
            temperature = 0.2,
            messages = new[]
            {
                new { role = "system", content = instructions },
                new { role = "user", content = input }
            }
        } : responsesPayload;
        var path = protocol == "chat_completions" ? "/chat/completions" : "/responses";
        using var request = new HttpRequestMessage(HttpMethod.Post, endpoint.BaseUrl + path)
        {
            Content = new StringContent(JsonSerializer.Serialize(payload), Encoding.UTF8, "application/json")
        };
        request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", endpoint.Key);
        try
        {
            using var response = await client.SendAsync(request, cancellationToken);
            if (response.StatusCode == HttpStatusCode.Unauthorized)
                throw new AgentModelException("model_key_invalid");
            if (response.StatusCode == HttpStatusCode.Forbidden)
            {
                // Keep upstream text private; classify only known actionable errors.
                var error = await response.Content.ReadAsStringAsync(cancellationToken);
                if (error.Contains("当前网络环境不支持", StringComparison.Ordinal))
                    throw new AgentModelException("model_network_forbidden");
                if (error.Contains("API密钥不存在", StringComparison.Ordinal))
                    throw new AgentModelException("model_key_invalid");
                throw new AgentModelException("model_forbidden");
            }
            if (!response.IsSuccessStatusCode) throw new AgentModelException("model_unavailable");
            using var json = JsonDocument.Parse(await response.Content.ReadAsStringAsync(cancellationToken));
            string output;
            if (protocol == "chat_completions")
            {
                var choice = json.RootElement.GetProperty("choices").EnumerateArray().First();
                output = choice.GetProperty("message").GetProperty("content").GetString()!;
            }
            else
            {
                if (json.RootElement.GetProperty("status").GetString() != "completed")
                    throw new AgentModelException("invalid_output");
                var content = json.RootElement.GetProperty("output").EnumerateArray()
                    .Where(item => item.TryGetProperty("type", out var type) && type.GetString() == "message")
                    .SelectMany(item => item.GetProperty("content").EnumerateArray())
                    .FirstOrDefault(item => item.TryGetProperty("type", out var type) && type.GetString() == "output_text");
                if (content.ValueKind == JsonValueKind.Undefined)
                    throw new AgentModelException("invalid_output");
                output = content.GetProperty("text").GetString()!;
            }
            if (string.IsNullOrWhiteSpace(output)) throw new AgentModelException("invalid_output");
            return JsonSerializer.Deserialize<T>(output, new JsonSerializerOptions { PropertyNameCaseInsensitive = true })
                ?? throw new AgentModelException("invalid_output");
        }
        catch (OperationCanceledException) when (!cancellationToken.IsCancellationRequested)
        {
            throw new AgentModelException("model_timeout");
        }
        catch (HttpRequestException)
        {
            throw new AgentModelException("model_unavailable");
        }
        catch (JsonException)
        {
            throw new AgentModelException("invalid_output");
        }
        catch (KeyNotFoundException)
        {
            throw new AgentModelException("invalid_output");
        }
        catch (InvalidOperationException)
        {
            throw new AgentModelException("invalid_output");
        }
    }
}

public sealed class AgentModelException(string code) : Exception(code)
{
    public string Code { get; } = code;
}
