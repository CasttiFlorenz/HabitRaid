using System.Security.Claims;
using HabitRaid.Api.Modules.CheckIns.Application;
using Microsoft.AspNetCore.Mvc;

namespace HabitRaid.Api.Modules.CheckIns.Presentation;

internal static class EvidenceImageEndpoints
{
    internal static void MapEvidenceImageEndpoints(this WebApplication app)
    {
        var images = app.MapGroup("/api/v1/evidence-images").RequireAuthorization();
        images.MapPost("", UploadAsync)
            .WithMetadata(new RequestSizeLimitAttribute(EvidenceImageStore.MaxBytes + 64 * 1024));
        images.MapGet("/{id:guid}", DownloadAsync);
    }

    private static async Task<IResult> DownloadAsync(Guid id, HttpContext http, ClaimsPrincipal user,
        EvidenceImageStore store, CancellationToken ct)
    {
        http.Response.Headers.CacheControl = "private, no-store";
        http.Response.Headers["X-Content-Type-Options"] = "nosniff";
        if (!Guid.TryParse(user.FindFirstValue(ClaimTypes.NameIdentifier), out var accountId))
            return Results.Unauthorized();
        var image = await store.ReadAsync(accountId, id, ct);
        return image == null ? Results.NotFound() : Results.Stream(new MemoryStream(image.Bytes, writable: false), image.ContentType);
    }

    private static async Task<IResult> UploadAsync(HttpRequest request, ClaimsPrincipal user,
        EvidenceImageStore store, CancellationToken ct)
    {
        if (!Guid.TryParse(user.FindFirstValue(ClaimTypes.NameIdentifier), out var accountId))
            return Results.Unauthorized();
        if (!request.HasFormContentType) return Results.StatusCode(415);
        IFormCollection form;
        try { form = await request.ReadFormAsync(ct); }
        catch (InvalidDataException) { return Results.BadRequest(new { code = "invalid_multipart" }); }
        if (form.Files.Count != 1 || form.Files.GetFile("file") is not { } file)
            return Results.BadRequest(new { code = "image_required" });
        if (file.Length > EvidenceImageStore.MaxBytes) return Results.StatusCode(413);
        var uploaded = await store.UploadAsync(accountId, file, ct);
        return uploaded == null ? Results.BadRequest(new { code = "invalid_image" }) : Results.Ok(uploaded);
    }
}
