using System.Net.Http.Headers;

namespace HabitRaid.Api.Modules.Identity.Infrastructure;

internal sealed class ResendRegistrationSender(HttpClient client, IConfiguration config, IHostEnvironment environment)
{
    public Task<bool> SendAsync(string email, string code, Guid id, CancellationToken ct) =>
        SendAsync(email, "HabitRaid 注册验证码", $"你的 HabitRaid 注册验证码是 {code}，有效期 10 分钟。",
            $"registration/{id}", ct);

    public Task<bool> SendPasswordResetAsync(string email, Uri link, CancellationToken ct) =>
        SendAsync(email, "HabitRaid 密码重置", $"请在 10 分钟内打开以下链接重置 HabitRaid 密码：\n{link.AbsoluteUri}",
            $"password-reset/{Guid.NewGuid()}", ct);

    private async Task<bool> SendAsync(
        string email, string subject, string text, string idempotencyKey, CancellationToken ct)
    {
        var key = config["Resend:ApiKey"];
        var from = config["Resend:From"];
        if (string.IsNullOrWhiteSpace(key) || string.IsNullOrWhiteSpace(from))
            return false;

        var testBaseUrl = environment.IsEnvironment("Testing") ? config["Resend:TestBaseUrl"] : null;
        var baseUrl = testBaseUrl ?? "https://api.resend.com";
        using var request = new HttpRequestMessage(HttpMethod.Post, $"{baseUrl.TrimEnd('/')}/emails");
        request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", key);
        request.Headers.Add("Idempotency-Key", idempotencyKey);
        request.Content = JsonContent.Create(new
        {
            from,
            to = new[] { email },
            subject,
            text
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
