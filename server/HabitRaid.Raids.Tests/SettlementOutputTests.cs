using System.Diagnostics;
using HabitRaid.Api.Modules.Identity.Application;
using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Modules.Notifications.Domain;
using HabitRaid.Api.Modules.Notifications.Infrastructure;
using HabitRaid.Api.Modules.Raids.Application;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Modules.Rewards.Domain;
using HabitRaid.Api.Modules.Rewards.Application;
using HabitRaid.Api.Modules.Rewards.Infrastructure;
using HabitRaid.Api.Modules.Squads.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;
using Microsoft.EntityFrameworkCore.Infrastructure;
using Microsoft.EntityFrameworkCore.Migrations;
using Npgsql;

internal static class SettlementOutputTests
{
    internal static async Task RunAsync(DbContextOptions<HabitRaidDbContext> options, bool upgrade, int port, Guid dbId)
    {
        await using var db = new HabitRaidDbContext(options);
        if (upgrade)
            await db.GetService<IMigrator>().MigrateAsync("20261215072038_AddRaidIncomeAllocations");

        // The previous tests leave a second run with one participant. Add a second live member.
        var run = await db.RaidRuns.Include(r => r.Participants).SingleAsync(r => r.Status == "Active");
        var first = run.Participants.Single().AccountId;
        run.Participants.Single().Contribution = 1;
        var second = Guid.NewGuid();
        var outsider = await db.Accounts.Where(a => a.Email == "calendar@example.test").Select(a => a.Id).SingleAsync();
        var membership = new SquadMembership
        {
            Id = Guid.NewGuid(), SquadId = run.Rules.SquadId, AccountId = second,
            Role = "Member", JoinedAtUtc = run.StartedAt.UtcDateTime
        };
        db.Add(new Account { Id = second, Email = "offline@example.test" });
        db.Add(membership);
        run.Participants.Add(new RaidRunParticipant
        {
            RaidRunId = run.Id, MembershipId = membership.Id, AccountId = second, Contribution = 1
        });
        db.Add(new UserProgress { AccountId = second });
        db.Add(new UserItem { AccountId = first, ItemId = "leaf" });
        db.Add(new UserItem { AccountId = first, ItemId = "tide" });
        var progress = await db.UserProgresses.SingleAsync(p => p.AccountId == first);
        progress.EquippedFrameId = "tide";
        await db.SaveChangesAsync();
        await db.RaidRuns.Where(r => r.Id == run.Id).ExecuteUpdateAsync(s => s
            .SetProperty(r => r.Status, "Ended").SetProperty(r => r.BossHp, 0));
        db.ChangeTracker.Clear();
        var ended = (await new RaidSnapshotStore(db, TimeProvider.System).FindAsync(run.Id, default))!;
        var now = run.EndsAt;
        if (upgrade)
        {
            // The pre-reward schema predates FinalHp. Preserve a real legacy settlement at upgrade.
            await db.Database.ExecuteSqlInterpolatedAsync($"""
                INSERT INTO "RaidSettlements" ("RaidRunId","Reason","EndedAtUtc","FinalBossHp","Phase")
                VALUES ({ended.Id},'Victory',{now},0,'Pending');
                INSERT INTO "RaidSettlementContributions" ("RaidRunId","AccountId","Contribution")
                SELECT "RaidRunId","AccountId","Contribution" FROM "RaidRunParticipants" WHERE "RaidRunId"={ended.Id};
                """);
        }
        else
        {
            new RaidSettlementStore(db).Stage(ended, RaidEndReason.Victory, now);
            await db.SaveChangesAsync();
        }
        db.ChangeTracker.Clear();

        if (upgrade)
        {
            var entries = await db.ExperienceEntries.CountAsync();
            await db.Database.MigrateAsync();
            await db.Database.MigrateAsync();
            if (await db.ExperienceEntries.CountAsync() != entries ||
                !await db.UserItems.AnyAsync(i => i.AccountId == first && i.ItemId == "leaf") ||
                await db.ExperienceEntries.AnyAsync(e => e.ExperienceBefore != null || e.LevelBefore != null || e.LevelAfter != null) ||
                await db.SettlementRewards.AnyAsync() || await db.SettlementNotifications.AnyAsync())
                throw new Exception("Upgrade changed existing sources or created phantom grants");
        }

        var rewards = new SettlementRewardStore(db);
        var notices = new SettlementNotificationStore(db);
        var experience = new ExperienceService(db, TimeProvider.System);
        var grantService = new RaidSettlementGrants(db, experience, rewards);
        var settlement = (await new RaidSettlementStore(db).FindAsync(run.Id, default))!;
        var plan = RaidRewardRules.Calculate(settlement, ended.Rules).ToDictionary(g => g.AccountId);
        var originalProgress = await db.UserProgresses.AsNoTracking().Where(p => p.AccountId == first || p.AccountId == second)
            .ToDictionaryAsync(p => p.AccountId);
        var outsiderItems = await db.UserItems.Where(i => i.AccountId == outsider).CountAsync();
        await using (var tx = await db.Database.BeginTransactionAsync())
        {
            // Model a later configured medal and a failure after both types of posting are staged.
            if (await grantService.GrantExperienceAsync(run.Id, plan[second], 1, default) is not { Amount: 20 } ||
                await grantService.GrantItemAsync(run.Id, plan[second] with { ItemId = "first" }, default) is
                    not { Id: "first", Category: "medal", Resource: "medal_first" } ||
                !await db.UserItems.AnyAsync(i => i.AccountId == second && i.ItemId == "first"))
                throw new Exception("Failed to post XP or medal in the transaction");
            await notices.EnqueueAsync(run.Id, second, now, default);
            await tx.RollbackAsync();
        }
        if (await db.SettlementRewards.AnyAsync() || await db.SettlementNotifications.AnyAsync() ||
            await db.ExperienceEntries.AnyAsync(e => e.SourceId == run.Id) ||
            await db.UserItems.AnyAsync(i => i.AccountId == second) ||
            await db.UserProgresses.Where(p => p.AccountId == second).Select(p => p.Experience).SingleAsync() !=
                originalProgress[second].Experience)
            throw new Exception("Settlement rollback left XP, inventory, a grant or notification");

        // The source FK is checked at commit. Another player's inventory cannot satisfy it.
        await RejectAsync("23503", async () =>
        {
            await using var tx = await db.Database.BeginTransactionAsync();
            await rewards.TryReserveItemAsync(run.Id, second, "leaf", default);
            await tx.CommitAsync();
        });
        await RejectAsync("23503", async () =>
        {
            await using var tx = await db.Database.BeginTransactionAsync();
            await notices.EnqueueAsync(run.Id, outsider, now, default);
        });
        await RejectAsync("23503", async () =>
        {
            await using var tx = await db.Database.BeginTransactionAsync();
            await rewards.TryReserveExperienceAsync(run.Id, outsider, 10, default);
        });

        var experienceReports = new Dictionary<Guid, RaidExperienceReport>();
        await using (var tx = await db.Database.BeginTransactionAsync())
        {
            foreach (var player in new[] { first, second })
            {
                var report = await grantService.GrantExperienceAsync(run.Id, plan[player], 1, default);
                // The returning player starts at 10 XP and reaches level 3, the new member starts at zero.
                if (report is not { Amount: 20 } || report.LevelAfter != (player == first ? 3 : 2) ||
                    report.ExperienceBefore != originalProgress[player].Experience ||
                    report.ExperienceAfter != originalProgress[player].Experience + 20 ||
                    report.LevelBefore != originalProgress[player].Level)
                    throw new Exception("Settlement did not apply the 20 XP hard-mode grant");
                experienceReports[player] = report;
                if (await grantService.GrantItemAsync(run.Id, plan[player], default) is
                    not { Id: "leaf", Category: "avatarFrame", Resource: "frame_leaf" } ||
                    !await notices.EnqueueAsync(run.Id, player, now, default))
                    throw new Exception("First item grant or notification failed");
            }
            await db.SaveChangesAsync();
            if ((await notices.DueAsync(now, 10, default)).Length != 0)
                throw new Exception("Unfinished settlement exposed a report");
            await db.RaidSettlements.Where(s => s.RaidRunId == run.Id).ExecuteUpdateAsync(s => s
                .SetProperty(x => x.Phase, SettlementPhase.Completed).SetProperty(x => x.CompletedAtUtc, now));
            await tx.CommitAsync();
        }

        var grants = await rewards.ForSettlementAsync(run.Id, default);
        var profile = await new ProfileService(db).ReadAsync(second, default);
        if (grants.Length != 4 || grants.Count(r => r.ItemId == "leaf" && r.Amount == 1) != 2 ||
            grants.Count(r => r.ExperienceSourceId == run.Id && r.Amount == 20) != 2 ||
            profile is not { Level: 2 } || profile.Experience != originalProgress[second].Experience + 20 ||
            !await db.UserProgresses.AnyAsync(p => p.AccountId == first && p.EquippedFrameId == "tide") ||
            await db.UserItems.CountAsync(i => (i.AccountId == first || i.AccountId == second) && i.ItemId == "leaf") != 2 ||
            await db.UserItems.CountAsync(i => i.AccountId == outsider) != outsiderItems)
            throw new Exception("Missing provenance or inventory changed");

        await using (var tx = await db.Database.BeginTransactionAsync())
        {
            // A subsequent reward advances the profile; the first raid's report must stay historical.
            await experience.PostAsync(first, Guid.NewGuid(), 20, 1, default);
            foreach (var player in new[] { first, second })
            {
                if (await grantService.GrantExperienceAsync(run.Id, plan[player], 1, default) != experienceReports[player] ||
                    await grantService.GrantItemAsync(run.Id, plan[player], default) is not { Id: "leaf" })
                    throw new Exception("Replay rewrote the historical reward report");
            }
            if (await db.UserProgresses.Where(p => p.AccountId == first).Select(p => p.Experience).SingleAsync() !=
                originalProgress[first].Experience + 40 ||
                await db.UserItems.CountAsync(i => i.AccountId == first && i.ItemId == "leaf") != 1)
                throw new Exception("Reward replay duplicated experience or inventory");
            await tx.CommitAsync();
        }

        await RejectAsync("23505", () => db.Database.ExecuteSqlRawAsync("""
            INSERT INTO "SettlementRewards" SELECT * FROM "SettlementRewards" LIMIT 1
            """));
        await RejectAsync("23505", () => db.Database.ExecuteSqlRawAsync("""
            INSERT INTO "SettlementNotifications" ("Id","RaidRunId","AccountId","Target","Status","Attempts","NextAttemptAtUtc")
            SELECT gen_random_uuid(),"RaidRunId","AccountId","Target",'Pending',0,"NextAttemptAtUtc"
            FROM "SettlementNotifications" LIMIT 1
            """));
        await RejectAsync("23514", () => db.Database.ExecuteSqlRawAsync("""
            UPDATE "SettlementRewards" SET "Amount" = 2 WHERE "ItemId" = 'leaf'
            """));
        await RejectAsync("23503", () => db.Database.ExecuteSqlRawAsync("""
            UPDATE "SettlementRewards" SET "Amount" = 11 WHERE "RewardKey" = 'experience'
            """));
        await RejectAsync("23514", () => db.Database.ExecuteSqlRawAsync("""
            UPDATE "SettlementNotifications" SET "Status" = 'Delivered'
            """));

        var online = (await notices.PendingForAsync(first, default)).Single();
        var offline = (await notices.PendingForAsync(second, default)).Single();
        var retry = now.AddMinutes(2);
        if ((await notices.PendingForAsync(outsider, default)).Length != 0 ||
            await notices.RecordAttemptAsync(online.Id, second, 0, now, null, default) ||
            !await notices.RecordAttemptAsync(online.Id, first, 0, now, null, default) ||
            !await notices.RecordAttemptAsync(offline.Id, second, 0, now, retry, default) ||
            await notices.RecordAttemptAsync(offline.Id, second, 0, retry, null, default) ||
            await notices.RecordAttemptAsync(online.Id, first, 1, now, retry, default) ||
            (await notices.DueAsync(now, 10, default)).Length != 0)
            throw new Exception("Recipient, delivery, stale attempt or retry time check failed");

        await using (var tx = await db.Database.BeginTransactionAsync())
        {
            foreach (var player in new[] { first, second })
                if (await rewards.TryReserveExperienceAsync(run.Id, player, 20, default) ||
                    await rewards.TryReserveItemAsync(run.Id, player, "leaf", default) ||
                    await notices.EnqueueAsync(run.Id, player, now, default))
                    throw new Exception("Settlement replay claimed an existing grant or notice");
            await tx.CommitAsync();
        }

        await using (var tx = await db.Database.BeginTransactionAsync())
        {
            var conflict = false;
            try { await rewards.TryReserveExperienceAsync(run.Id, first, 11, default); }
            catch (InvalidOperationException) { conflict = true; }
            if (!conflict) throw new Exception("A different XP amount was accepted as a replay");
            await tx.RollbackAsync();
        }

        using var child = Process.Start(new ProcessStartInfo("dotnet")
        {
            UseShellExecute = false,
            ArgumentList = { typeof(SettlementOutputTests).Assembly.Location, "--recover-notifications",
                port.ToString(), dbId.ToString(), offline.Id.ToString(), second.ToString() }
        }) ?? throw new Exception("Could not start notification recovery process");
        await child.WaitForExitAsync();
        if (child.ExitCode != 0 || (await notices.DueAsync(retry, 10, default)).Length != 0 ||
            await db.SettlementNotifications.CountAsync(n => n.Status == DeliveryStatus.Delivered) != 2 ||
            await db.ExperienceEntries.CountAsync(e => e.SourceId == run.Id) != 2 ||
            (await rewards.ForSettlementAsync(run.Id, default)).Length != 4)
            throw new Exception("Recovery lost a notification or changed grants");
        if (!await db.SettlementNotifications.AnyAsync(n => n.Id == online.Id && n.Attempts == 1) ||
            !await db.SettlementNotifications.AnyAsync(n => n.Id == offline.Id && n.Attempts == 2))
            throw new Exception("Unexpected final attempt counts");

        // Exercise account deletion with both deferred source constraints and the frozen roster.
        await using (var tx = await db.Database.BeginTransactionAsync())
        {
            await db.SquadMemberships.Where(m => m.Id == membership.Id).ExecuteUpdateAsync(s => s
                .SetProperty(m => m.EndedAtUtc, now.UtcDateTime).SetProperty(m => m.EndReason, "AccountDeleted"));
            await db.Accounts.Where(a => a.Id == second).ExecuteDeleteAsync();
            await db.Database.ExecuteSqlRawAsync("SET CONSTRAINTS ALL IMMEDIATE");
            if (await db.SettlementRewards.AnyAsync(r => r.AccountId == second) ||
                await db.SettlementNotifications.AnyAsync(n => n.AccountId == second) ||
                (await rewards.ForSettlementAsync(run.Id, default)).Length != 2 ||
                !await db.SettlementNotifications.AnyAsync(n => n.Id == online.Id) ||
                !await db.Set<RaidSettlementContribution>().AnyAsync(c => c.RaidRunId == run.Id && c.AccountId == second))
                throw new Exception("Account cleanup orphaned sources or affected another player");
            await tx.RollbackAsync();
        }
        Console.WriteLine($"{(upgrade ? "Upgrade" : "Empty")}: 2 players, 4 grants, 2 deliveries; duplicates, sources, rollback and cleanup checked");
    }

    internal static async Task RecoverAsync(DbContextOptions<HabitRaidDbContext> options, Guid id, Guid recipient)
    {
        await using var db = new HabitRaidDbContext(options);
        var notices = new SettlementNotificationStore(db);
        var pending = (await notices.PendingForAsync(recipient, default)).Single();
        var due = pending.NextAttemptAtUtc!.Value;
        if (pending.Id != id || pending is not { Status: DeliveryStatus.Retry, Attempts: 1, Target: "raid-report" } ||
            pending.LastAttemptAtUtc != due.AddMinutes(-2) ||
            (await notices.DueAsync(due, 10, default)).Single().Id != id ||
            !await notices.RecordAttemptAsync(id, recipient, 1, due, null, default) ||
            (await notices.PendingForAsync(recipient, default)).Length != 0)
            throw new Exception("Wrong pending notification after process restart");
        Console.WriteLine($"Process {Environment.ProcessId}: recovered only offline player, delivered on attempt 2");
    }

    private static async Task RejectAsync(string code, Func<Task> action)
    {
        try { await action(); }
        catch (PostgresException ex) when (ex.SqlState == code) { return; }
        throw new Exception($"Expected PostgreSQL error {code}");
    }
}
