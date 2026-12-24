using HabitRaid.Api.Modules.CheckIns.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;
using SkiaSharp;

namespace HabitRaid.Api.Modules.CheckIns.Application;

internal sealed record UploadedEvidence(Guid ImageId, DateTimeOffset ExpiresAt);
internal sealed record EvidenceContent(string ContentType, byte[] Bytes);

internal sealed class EvidenceImageStore(HabitRaidDbContext db, TimeProvider clock)
{
    internal const int MaxBytes = 5 * 1024 * 1024;
    private const int MaxPixels = 16_000_000;

    internal Task<EvidenceContent?> ReadAsync(Guid viewer, Guid id, CancellationToken ct)
    {
        var now = clock.GetUtcNow();
        var readable = new ReviewAccess(db).ReadableBy(viewer, CheckInCalendar.DateAt(now.UtcDateTime), now);
        // Evaluate access and select the bytes in the same database statement.
        return db.EvidenceImages.AsNoTracking().Where(i => i.Id == id &&
            (i.SubmissionId == null
                ? i.AccountId == viewer && i.ExpiresAt > now
                : readable.Any(s => s.Id == i.SubmissionId)))
            .Select(i => new EvidenceContent(i.ContentType, i.Content)).SingleOrDefaultAsync(ct);
    }

    internal async Task<UploadedEvidence?> UploadAsync(Guid accountId, IFormFile file, CancellationToken ct)
    {
        if (file.Length is <= 0 or > MaxBytes) return null;
        var type = file.ContentType.ToLowerInvariant();
        if (type is not ("image/jpeg" or "image/png")) return null;
        using var input = new MemoryStream((int)file.Length);
        await file.CopyToAsync(input, ct);
        input.Position = 0;
        var format = type == "image/jpeg" ? SKEncodedImageFormat.Jpeg : SKEncodedImageFormat.Png;
        using var codec = SKCodec.Create(input);
        if (codec == null || codec.EncodedFormat != format || codec.FrameCount > 1) return null;
        var (width, height) = (codec.Info.Width, codec.Info.Height);
        if (width is <= 0 or > 8192 || height is <= 0 or > 8192 || (long)width * height > MaxPixels) return null;

        using var bitmap = new SKBitmap(new SKImageInfo(width, height));
        if (codec.GetPixels(bitmap.Info, bitmap.GetPixels()) != SKCodecResult.Success) return null;
        using var normalized = NormalizeOrientation(bitmap, codec.EncodedOrigin);
        using var output = (normalized ?? bitmap).Encode(format, 90);
        if (output == null || output.Size > MaxBytes) return null;
        var imageId = Guid.NewGuid();
        var expires = clock.GetUtcNow().AddHours(24);
        db.EvidenceImages.Add(new EvidenceImage
        {
            Id = imageId, AccountId = accountId, ContentType = type, Content = output.ToArray(), ExpiresAt = expires
        });
        await db.SaveChangesAsync(ct);
        return new(imageId, expires);
    }

    // Encode a fresh pixel buffer so embedded EXIF, GPS and text chunks never reach storage.
    private static SKBitmap? NormalizeOrientation(SKBitmap bitmap, SKEncodedOrigin origin)
    {
        if (origin == SKEncodedOrigin.TopLeft) return null;
        var (width, height) = (bitmap.Width, bitmap.Height);
        var swap = origin is SKEncodedOrigin.LeftTop or SKEncodedOrigin.RightTop
            or SKEncodedOrigin.RightBottom or SKEncodedOrigin.LeftBottom;
        var rotated = new SKBitmap(swap ? height : width, swap ? width : height);
        using var canvas = new SKCanvas(rotated);
        canvas.SetMatrix(origin switch
        {
            SKEncodedOrigin.TopRight => new(-1, 0, width, 0, 1, 0, 0, 0, 1),
            SKEncodedOrigin.BottomRight => new(-1, 0, width, 0, -1, height, 0, 0, 1),
            SKEncodedOrigin.BottomLeft => new(1, 0, 0, 0, -1, height, 0, 0, 1),
            SKEncodedOrigin.LeftTop => new(0, 1, 0, 1, 0, 0, 0, 0, 1),
            SKEncodedOrigin.RightTop => new(0, -1, height, 1, 0, 0, 0, 0, 1),
            SKEncodedOrigin.RightBottom => new(0, -1, height, -1, 0, width, 0, 0, 1),
            SKEncodedOrigin.LeftBottom => new(0, 1, 0, -1, 0, width, 0, 0, 1),
            _ => SKMatrix.Identity
        });
        using var image = SKImage.FromBitmap(bitmap);
        canvas.DrawImage(image, 0, 0, new SKSamplingOptions());
        return rotated;
    }

    // The caller inserts the submission in the same transaction. Lock in stable order, then
    // bind the full set in the original display order. No image bytes are loaded here.
    internal async Task<bool> BindAsync(Guid accountId, Guid submissionId, Guid[] imageIds, CancellationToken ct)
    {
        if (imageIds.Length is < 1 or > 5 || imageIds.Distinct().Count() != imageIds.Length) return false;
        await using var tx = db.Database.CurrentTransaction == null
            ? await db.Database.BeginTransactionAsync(ct) : null;
        var submission = await db.Database.SqlQuery<Guid>($"""
            SELECT "Id" AS "Value" FROM "ReviewSubmissions"
            WHERE "Id" = {submissionId} AND "AccountId" = {accountId} AND "Status" = 'Pending' FOR UPDATE
            """).ToListAsync(ct);
        if (submission.Count == 0) return false;
        var bound = await db.EvidenceImages.Where(i => i.SubmissionId == submissionId)
            .OrderBy(i => i.Position).Select(i => i.Id).ToArrayAsync(ct);
        if (bound.Length != 0) return bound.SequenceEqual(imageIds);
        var now = clock.GetUtcNow();
        var available = await db.Database.SqlQuery<Guid>($"""
            SELECT "Id" AS "Value" FROM "EvidenceImages"
            WHERE "Id" = ANY({imageIds}) AND "AccountId" = {accountId}
                AND "SubmissionId" IS NULL AND "ExpiresAt" > {now}
            ORDER BY "Id" FOR UPDATE
            """).ToListAsync(ct);
        if (available.Count != imageIds.Length) return false;
        await db.Database.ExecuteSqlInterpolatedAsync($"""
            UPDATE "EvidenceImages" SET "SubmissionId" = {submissionId}, "Position" = array_position({imageIds}, "Id") - 1
            WHERE "Id" = ANY({imageIds}) AND "AccountId" = {accountId}
            """, ct);
        if (tx != null) await tx.CommitAsync(ct);
        return true;
    }

    internal Task<int> CleanExpiredAsync(CancellationToken ct)
    {
        var now = clock.GetUtcNow();
        return db.EvidenceImages.Where(i => i.SubmissionId == null && i.ExpiresAt <= now).ExecuteDeleteAsync(ct);
    }
}

internal sealed class EvidenceCleanupWorker(IServiceScopeFactory scopes, TimeProvider clock,
    ILogger<EvidenceCleanupWorker> logger) : BackgroundService
{
    protected override async Task ExecuteAsync(CancellationToken ct)
    {
        using var timer = new PeriodicTimer(TimeSpan.FromHours(1), clock);
        do
        {
            try
            {
                await using var scope = scopes.CreateAsyncScope();
                await scope.ServiceProvider.GetRequiredService<EvidenceImageStore>().CleanExpiredAsync(ct);
            }
            catch (Exception error) when (!ct.IsCancellationRequested)
            {
                logger.LogError(error, "Could not remove expired evidence images");
            }
        } while (await timer.WaitForNextTickAsync(ct));
    }
}
