using System.Net;
using System.Net.Sockets;

namespace HabitRaid.Api.Modules.Agent.Infrastructure;

internal static class AgentGateway
{
    private static readonly System.Net.IPNetwork[] Reserved = new[]
    {
        "0.0.0.0/8", "10.0.0.0/8", "100.64.0.0/10", "127.0.0.0/8", "169.254.0.0/16",
        "172.16.0.0/12", "192.0.0.0/24", "192.0.2.0/24", "192.88.99.0/24", "192.168.0.0/16",
        "198.18.0.0/15", "198.51.100.0/24", "203.0.113.0/24", "224.0.0.0/3", "168.63.129.16/32",
        "2001::/23", "2001:db8::/32", "2002::/16", "3fff::/20"
    }.Select(System.Net.IPNetwork.Parse).ToArray();

    internal static bool IsPublic(IPAddress address)
    {
        if (address.IsIPv4MappedToIPv6) address = address.MapToIPv4();
        if (address.AddressFamily == AddressFamily.InterNetworkV6 &&
            ((address.GetAddressBytes()[0] & 0xe0) != 0x20 || address.ScopeId != 0)) return false;
        return !Reserved.Any(network => network.Contains(address));
    }

    internal static string? Normalize(string? raw, string? testGateway)
    {
        var value = raw?.Trim().TrimEnd('/');
        if (value is not { Length: > 0 and <= 512 } || value.Any(char.IsWhiteSpace) ||
            value.IndexOfAny(['?', '#', '\\', '@']) >= 0 ||
            !Uri.TryCreate(value, UriKind.Absolute, out var uri) || uri.Port == 0) return null;
        if (value == testGateway) return value;
        if (uri.Scheme != Uri.UriSchemeHttps || uri.IsLoopback || uri.UserInfo.Length != 0 ||
            uri.HostNameType == UriHostNameType.Basic) return null;
        var host = uri.IdnHost.TrimEnd('.');
        if (IPAddress.TryParse(host, out var ip) ? !IsPublic(ip) :
            !host.Contains('.') || host.EndsWith(".local", StringComparison.OrdinalIgnoreCase) ||
            host.EndsWith(".localhost", StringComparison.OrdinalIgnoreCase)) return null;
        var normalized = uri.AbsoluteUri.TrimEnd('/');
        return normalized.Length <= 512 ? normalized : null;
    }

    internal static SocketsHttpHandler Handler(IServiceProvider services)
    {
        var testGateway = services.GetRequiredService<IHostEnvironment>().IsEnvironment("Testing")
            ? services.GetRequiredService<IConfiguration>()["Testing:AgentGateway"]?.TrimEnd('/') : null;
        return new SocketsHttpHandler
        {
            AllowAutoRedirect = false, UseProxy = false, UseCookies = false,
            ConnectCallback = async (context, ct) =>
            {
                var endpoint = context.DnsEndPoint;
                var testing = testGateway != null &&
                    context.InitialRequestMessage.RequestUri?.AbsoluteUri is { } url &&
                    (url == testGateway + "/responses" || url == testGateway + "/chat/completions");
                var addresses = await Dns.GetHostAddressesAsync(endpoint.Host, ct);
                if (addresses.Length == 0 || (!testing && !addresses.All(IsPublic)))
                    throw new HttpRequestException("Gateway must resolve exclusively to public addresses.");
                // Connect to the exact validated addresses without a second hostname lookup.
                var socket = new Socket(SocketType.Stream, ProtocolType.Tcp) { NoDelay = true };
                try
                {
                    await socket.ConnectAsync(addresses, endpoint.Port, ct);
                    return new NetworkStream(socket, ownsSocket: true);
                }
                catch { socket.Dispose(); throw; }
            }
        };
    }
}
