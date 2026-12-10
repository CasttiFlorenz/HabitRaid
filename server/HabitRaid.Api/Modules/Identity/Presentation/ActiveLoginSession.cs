using System.Security.Claims;
using HabitRaid.Api.Modules.Identity.Application;
using Microsoft.AspNetCore.Authentication;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Authorization.Policy;

namespace HabitRaid.Api.Modules.Identity.Presentation;

internal sealed class ActiveLoginSessionRequirement : IAuthorizationRequirement
{
    public const string SessionIdClaim = "habitraid:session-id";

    public static (Guid AccountId, Guid SessionId)? ReadSession(ClaimsPrincipal user)
    {
        if (user.Identity?.IsAuthenticated != true ||
            !Guid.TryParse(user.FindFirstValue(ClaimTypes.NameIdentifier), out var accountId) ||
            !Guid.TryParse(user.FindFirstValue(SessionIdClaim), out var sessionId))
            return null;

        return (accountId, sessionId);
    }
}

internal sealed class ActiveLoginSessionHandler(ILoginSessionRepository sessions)
    : AuthorizationHandler<ActiveLoginSessionRequirement>
{
    protected override async Task HandleRequirementAsync(
        AuthorizationHandlerContext context, ActiveLoginSessionRequirement requirement)
    {
        if (ActiveLoginSessionRequirement.ReadSession(context.User) is not { } session)
            return;

        var ct = (context.Resource as HttpContext)?.RequestAborted ?? CancellationToken.None;
        if (await sessions.IsActiveAsync(session.SessionId, session.AccountId, ct))
            context.Succeed(requirement);
    }
}

internal sealed class ActiveLoginSessionResultHandler : IAuthorizationMiddlewareResultHandler
{
    private readonly AuthorizationMiddlewareResultHandler fallback = new();

    public Task HandleAsync(RequestDelegate next, HttpContext context, AuthorizationPolicy policy,
        PolicyAuthorizationResult result) =>
        result.Forbidden &&
        result.AuthorizationFailure?.FailedRequirements.Any(requirement => requirement is ActiveLoginSessionRequirement) == true
            ? context.ChallengeAsync()
            : fallback.HandleAsync(next, context, policy, result);
}
