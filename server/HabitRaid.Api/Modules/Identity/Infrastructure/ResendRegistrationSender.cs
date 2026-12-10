using System.Net.Http.Headers;

namespace HabitRaid.Api.Modules.Identity.Infrastructure;

internal sealed class ResendRegistrationSender(HttpClient client, IConfiguration config)
{
    public async Task<bool> SendAsync(string email, string code, Guid id, CancellationToken ct)
    {
        var key = config["Resend:ApiKey"];
        var from = config["Resend:From"];
        if (string.IsNullOrWhiteSpace(key) || string.IsNullOrWhiteSpace(from))
            return false;

        using var request = new HttpRequestMessage(HttpMethod.Post, "https://api.resend.com/emails");
        request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", key);
        request.Headers.Add("Idempotency-Key", $"registration/{id}");
        request.Content = JsonContent.Create(new
        {
            from,
            to = new[] { email },
            subject = "HabitRaid 注册验证码",
            text = $"你的 HabitRaid 注册验证码是 {code}，有效期 10 分钟。"
        });

        try
        {
            using var response = await client.SendAsync(request, ct);
            return response.IsSuccessStatusCode;
        }
        catch (HttpRequestException)
        {
            return false;
        }
        catch (OperationCanceledException) when (!ct.IsCancellationRequested)
        {
            return false;
        }
    }
}
