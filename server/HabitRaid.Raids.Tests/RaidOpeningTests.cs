using HabitRaid.Api.Modules.Raids.Application;
using HabitRaid.Api.Modules.CheckIns.Domain;
using HabitRaid.Api.Modules.Habits.Domain;
using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Modules.Rewards.Domain;
using HabitRaid.Api.Modules.Squads.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;
using Npgsql;

internal static class RaidOpeningTests
{
    internal static async Task RunAsync(DbContextOptions<HabitRaidDbContext> options)
    {
        var now = new DateTimeOffset(2026, 12, 14, 12, 0, 0, TimeSpan.Zero);
        var clock = new Clock(now);
        var squad = new Squad { Id = Guid.NewGuid(), Name = "Opening squad", Description = "",
            MemberLimit = 5, CreatedAtUtc = now.UtcDateTime };
        var owners = Enumerable.Range(0, 2).Select(i => new Account
        {
            Id = Guid.NewGuid(), Email = $"opening-{i}@example.test", PasswordHash = "fixture", Nickname = $"Player {i}"
        }).ToArray();
        var roster = owners.Select((owner, i) => new SquadMembership
        {
            Id = Guid.NewGuid(), SquadId = squad.Id, AccountId = owner.Id,
            Role = i == 0 ? "Leader" : "Member", JoinedAtUtc = now.UtcDateTime
        }).ToArray();
        var preparation = Guid.NewGuid();
        var habit = Guid.NewGuid();

        await using var db = new HabitRaidDbContext(options);
        await db.Database.MigrateAsync();
        var definition = (await new RaidCatalog(db).ListAvailableAsync(default)).Single();
        db.Add(squad);
        db.AddRange(owners);
        db.AddRange(roster);
        db.Add(new UserProgress { AccountId = owners[1].Id, Level = 4, Experience = 60 });
        db.Add(new Habit { Id = habit, AccountId = owners[0].Id, Name = "Opening habit", CreatedAtUtc = now.AddDays(-1).UtcDateTime });
        db.Add(new HabitTargetRevision { AccountId = owners[0].Id, HabitId = habit,
            EffectiveAtUtc = now.AddDays(-1).UtcDateTime, PlanVersion = 1, WeeklyTargetDays = 7 });
        await db.SaveChangesAsync();
        await using (var liveDb = new HabitRaidDbContext(options))
        {
            var live = new RaidPreparationService(liveDb, new RaidCatalog(liveDb), clock);
            var optionsResult = await live.OptionsAsync(squad.Id, owners[0].Id, default);
            Require(optionsResult.Value!.Single().Objectives.SequenceEqual(["timed-contribution"]),
                "Legacy objective advertised to a normal client");
            var legacy = new SaveRaidPreparation(definition.Template.Id, definition.Rules.Version, null, null,
                roster.Select(m => m.Id).ToArray(), "defeat-boss", 1440, "normal");
            Require((await live.SaveAsync(squad.Id, owners[0].Id, legacy, default)).Error == "invalid_raid_configuration"
                && !await liveDb.RaidPreparations.AnyAsync(), "Legacy preparation persisted on a normal server");
        }
        await PrepareAsync(preparation);

        async Task PrepareAsync(Guid id)
        {
            await using var context = new HabitRaidDbContext(options);
            context.Add(new RaidPreparation { Id = id, SquadId = squad.Id, CurrentVersion = 1 });
            context.Add(new RaidPreparationVersion { RaidPreparationId = id, Version = 1,
                RaidRuleVersionId = definition.Rules.Id, CreatedAt = now, Objective = "defeat-boss",
                Difficulty = "normal", DurationMinutes = 1440 });
            context.AddRange(roster.Select(member => new RaidPreparationMember
            {
                RaidPreparationId = id, Version = 1, MembershipId = member.Id,
                AccountId = member.AccountId!.Value, Participating = true, ConfirmedAt = now
            }));
            await context.SaveChangesAsync();
        }

        async Task<RaidOpeningPreview?> PreviewAsync(Guid viewer)
        {
            await using var context = new HabitRaidDbContext(options);
            return await new RaidSnapshotStore(context, clock, new(true)).PreviewAsync(squad.Id, preparation, 1, viewer, default);
        }

        async Task<RaidRun?> StartAsync(Guid id, DateTimeOffset startedAt)
        {
            await using var context = new HabitRaidDbContext(options);
            return await new RaidSnapshotStore(context, new Clock(startedAt), new(true)).StartAsync(squad.Id, id, 1, default);
        }

        async Task<RaidReadiness?> ReadinessAsync(Guid actor)
        {
            await using var context = new HabitRaidDbContext(options);
            var service = new RaidPreparationService(context, new RaidCatalog(context), clock, policy: new(true));
            return (await service.ReadinessAsync(squad.Id, actor, default)).Value;
        }

        async Task<RaidStarted?> LaunchAsync()
        {
            await using var context = new HabitRaidDbContext(options);
            var service = new RaidPreparationService(context, new RaidCatalog(context), clock, policy: new(true));
            return (await service.StartAsync(squad.Id, owners[0].Id, new(preparation, 1), default)).Value;
        }

        await using (var liveDb = new HabitRaidDbContext(options))
        {
            var live = new RaidPreparationService(liveDb, new RaidCatalog(liveDb), clock);
            Require((await live.ReadinessAsync(squad.Id, owners[0].Id, default)).Value is { CanStart: false, Preview: null },
                "Unstarted legacy preparation must not advertise launch");
            Require((await live.StartAsync(squad.Id, owners[0].Id, new(preparation, 1), default)).Error == "raid_requirements_not_met",
                "Normal service started an unlaunched legacy preparation");
        }
        var ready = await ReadinessAsync(owners[0].Id);
        Require(ready is { CanStart: true, CanChoose: true, CanConfigure: true, RunId: null,
                CanAfford.Attack: false, Preview.MyRisk.MissedHabits: 0, Preview.MyRisk.NightDamage: 3 }
            && ready.Preview.Characters.Length == 2 && ready.Blockers.Length == 0,
            "A zero balance should warn only the caller, without blocking launch");
        Require(await ReadinessAsync(owners[1].Id) is { CanStart: false, CanConfigure: false,
            Preview.MyRisk.MissedHabits: 0 }, "Member received leader privileges or another player's risk");

        await using (var midnightDb = new HabitRaidDbContext(options))
        {
            var atMidnight = new RaidPreparationService(midnightDb, new RaidCatalog(midnightDb), new Clock(now.AddHours(4)), policy: new(true));
            var result = await atMidnight.ReadinessAsync(squad.Id, owners[0].Id, default);
            Require(result.Value?.Preview is { NextMidnight: null, MyRisk: null },
                "A night at the exact deadline must not deal damage");
        }

        var first = await PreviewAsync(owners[0].Id) ?? throw new InvalidOperationException("Missing participant preview");
        var second = await PreviewAsync(owners[1].Id) ?? throw new InvalidOperationException("Missing participant preview");
        var balance = RaidBalance.Get(definition);
        var expected = balance.BossStats("normal", 2);
        Require(first.BossMaxHp == expected.MaxHp && first.BossDefense == expected.Defense &&
            first.NextMidnight == now.AddHours(4) && first.MissedHabits == 0 && first.NightDamage == 3 &&
            second.MissedHabits == 0 && second.NightDamage == 3 &&
            second.BossMaxHp == first.BossMaxHp && second.BossDefense == first.BossDefense && second.NextMidnight == first.NextMidnight,
            "Preview did not calculate shared boss and fixed damage independent of attendance");
        Require(first.Characters.Length == 2 && first.Characters.Single(c => c.AccountId == owners[0].Id).Level == 1 &&
            first.Characters.Single(c => c.AccountId == owners[1].Id).Level == 4 && first.Characters.All(c => c.Alive && c.CurrentHp == c.MaxHp),
            "Preview did not reflect full-health level-based characters");
        Require(await PreviewAsync(Guid.NewGuid()) is null, "Nonparticipant received preview");
        await RequireEmptyAsync();

        await db.Database.ExecuteSqlRawAsync("""ALTER TABLE "RaidCharacters" ADD CONSTRAINT "CK_TestOpening" CHECK ("Level" <> 4)""");
        try
        {
            try
            {
                await LaunchAsync();
                throw new InvalidOperationException("Expected character insert failure");
            }
            catch (DbUpdateException error) when (error.InnerException is PostgresException pg && pg.ConstraintName == "CK_TestOpening")
            {
                await RequireEmptyAsync();
            }
        }
        finally
        {
            await db.Database.ExecuteSqlRawAsync("""ALTER TABLE "RaidCharacters" DROP CONSTRAINT "CK_TestOpening" """);
        }

        var receipt = await LaunchAsync() ?? throw new InvalidOperationException("Opening retry failed");
        await using (var liveDb = new HabitRaidDbContext(options))
        {
            var live = new RaidPreparationService(liveDb, new RaidCatalog(liveDb), clock);
            var oldReceipt = await live.StartAsync(squad.Id, owners[0].Id, new(preparation, 1), default);
            Require(oldReceipt.Value?.RunId == receipt.RunId && oldReceipt.Value.BossHp == receipt.BossHp,
                "Normal service rejected historical opening receipt");
        }
        var run = await new RaidSnapshotStore(db, clock).FindAsync(receipt.RunId, default)
            ?? throw new InvalidOperationException("Missing opening");
        foreach (var owner in owners)
        {
            var launched = await ReadinessAsync(owner.Id);
            Require(launched is { CanStart: false, CanChoose: false, CanConfigure: false, Preview: null }
                && launched.RunId == run.Id, "Participant could not resume the original run");
        }
        var replay = await StartAsync(preparation, now.AddMinutes(1));
        Require(replay?.Id == run.Id && await PreviewAsync(owners[0].Id) is null,
            "Closed preparation generated another opening");
        await using (var reread = new HabitRaidDbContext(options))
        {
            var characters = await reread.RaidCharacters.AsNoTracking().Where(c => c.RaidRunId == run.Id).ToArrayAsync();
            Require(run.BossHp == first.BossMaxHp && run.Rules.BossDefense == first.BossDefense &&
                RaidOpening.NextMidnight(run.StartedAt) == first.NextMidnight &&
                run.Participants.Count == 2 && run.Participants.All(p => p.Contribution == 0) &&
                characters.Length == 2 && !await reread.RaidDayTargets.AnyAsync() &&
                await reread.RaidPreparations.AnyAsync(p => p.Id == preparation && p.IsClosed),
                "Opening must persist the previewed state without freezing attendance");
            foreach (var preview in first.Characters)
            {
                var actual = characters.Single(c => c.AccountId == preview.AccountId);
                Require(actual.Level == preview.Level && actual.DisplayName == preview.DisplayName &&
                    actual.MaxHp == preview.MaxHp && actual.CurrentHp == preview.CurrentHp && actual.Attack == preview.Attack &&
                    actual.Defense == preview.Defense && actual.Alive == preview.Alive && actual.RescuesUsed == preview.RescuesUsed &&
                    actual.RescueLimit == preview.RescueLimit, "Persisted character differed from preview");
            }
            await reread.RaidCharacters.Where(c => c.RaidRunId == run.Id && c.AccountId == owners[0].Id)
                .ExecuteUpdateAsync(set => set.SetProperty(c => c.CurrentHp, 0).SetProperty(c => c.Alive, false));
        }

        var reader = new RaidPreparationService(db, new RaidCatalog(db), clock);
        var battle = (await reader.BattleAsync(squad.Id, owners[1].Id, null, default)).Value;
        Require(battle is { Phase: "active", Version: 0, MyRisk.MissedHabits: 0 } && battle.RunId == run.Id &&
            battle.Members.Single(m => !m.IsMe) is { Down: true, CanRescue: true, CurrentHp: 0 } &&
            !battle.Actions.Rescue && battle.NextMidnight == first.NextMidnight,
            "Reentry must show live HP, target eligibility and private risk independently of balance");
        var retry = await LaunchAsync();
        Require(retry?.RunId == run.Id && retry.Participants.SequenceEqual(receipt.Participants) &&
            retry.Participants.All(p => p.CurrentHp == p.MaxHp), "Retry returned live instead of initial HP");

        var nextPreparation = Guid.NewGuid();
        await PrepareAsync(nextPreparation);
        var nextRun = await StartAsync(nextPreparation, now.AddDays(1)) ?? throw new InvalidOperationException("Second opening failed");
        await using (var reread = new HabitRaidDbContext(options))
        {
            var next = await reread.RaidCharacters.AsNoTracking().SingleAsync(c => c.RaidRunId == nextRun.Id && c.AccountId == owners[0].Id);
            Require(next.Alive && next.CurrentHp == next.MaxHp && next.RescuesUsed == 0 &&
                await reread.RaidCharacters.AnyAsync(c => c.RaidRunId == run.Id && c.AccountId == owners[0].Id && !c.Alive),
                "The preceding run's fallen character affected the next opening");
        }

        await db.RaidRuns.Where(r => r.Id == run.Id || r.Id == nextRun.Id)
            .ExecuteUpdateAsync(set => set.SetProperty(r => r.Status, "Ended"));
        var settlement = new RaidSettlementStore(db).Stage(nextRun, RaidEndReason.Timeout, nextRun.EndsAt);
        await db.SaveChangesAsync();
        Require(await RaidRosterLock.BlocksAsync(db, squad.Id, null, default) &&
            await RaidRosterLock.BlocksAsync(db, squad.Id, roster[1].Id, default) &&
            !await RaidRosterLock.BlocksAsync(db, squad.Id, Guid.NewGuid(), default) &&
            (await ReadinessAsync(owners[0].Id))?.RunId == nextRun.Id, "Settlement lost the roster lock");
        Require((await reader.LobbyAsync(squad.Id, owners[0].Id, default)).Value is
            { Phase: "settling", CanCreate: false }, "No new raid before settlement");
        settlement.Phase = SettlementPhase.Completed;
        settlement.CompletedAtUtc = nextRun.EndsAt;
        await db.SaveChangesAsync();
        Require(!await RaidRosterLock.BlocksAsync(db, squad.Id, null, default), "Completed settlement left roster locked");

        Require((await reader.LobbyAsync(squad.Id, owners[0].Id, default)).Value is
            { Phase: "completed", CanCreate: true } &&
            (await reader.BattleAsync(squad.Id, owners[1].Id, nextRun.Id, default)).Value is
            { Phase: "completed", EndReason: "Timeout", NextMidnight: null }, "Settlement history unavailable");

        async Task RequireEmptyAsync()
        {
            await using var context = new HabitRaidDbContext(options);
            Require(!await context.RaidRuns.AnyAsync() && !await context.RaidCharacters.AnyAsync() &&
                !await context.Set<RaidRunParticipant>().AnyAsync() && !await context.RaidDayTargets.AnyAsync() &&
                await context.RaidPreparations.AnyAsync(p => p.Id == preparation && !p.IsClosed),
                "Preview or failed opening left writes");
        }
        Console.WriteLine("Opening preview, atomic start rollback and fresh character health verified");
    }

    private static void Require(bool condition, string message)
    {
        if (!condition) throw new InvalidOperationException(message);
    }

    private sealed class Clock(DateTimeOffset now) : TimeProvider
    {
        public override DateTimeOffset GetUtcNow() => now;
    }
}
