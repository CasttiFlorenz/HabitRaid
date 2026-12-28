using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Modules.Squads.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;
using Npgsql;

internal static class RaidSnapshotPostgresTests
{
    public static async Task RunAsync(DbContextOptions<HabitRaidDbContext> options, HabitRaidDbContext db, bool upgrade)
    {
        var now = new DateTimeOffset(2026, 12, 14, 12, 0, 0, TimeSpan.Zero);
        var clock = new FixedClock(now);
        var squad = new Squad
        {
            Id = Guid.NewGuid(), Name = "Original squad", Description = "",
            MemberLimit = 5, CreatedAtUtc = now.UtcDateTime
        };
        var accounts = Enumerable.Range(0, 2).Select(index => new Account
        {
            Id = Guid.NewGuid(), Email = $"snapshot-{index}@example.test", PasswordHash = "fixture"
        }).ToArray();
        var roster = accounts.Select((account, index) => new SquadMembership
        {
            Id = Guid.NewGuid(), SquadId = squad.Id, AccountId = account.Id,
            Role = index == 0 ? "Leader" : "Member", JoinedAtUtc = now.UtcDateTime
        }).ToArray();
        db.Add(squad);
        db.AddRange(accounts);
        db.AddRange(roster);
        var definition = (await new RaidCatalog(db).ListAvailableAsync(default)).Single();
        var preparation = new RaidPreparation { Id = Guid.NewGuid(), SquadId = squad.Id, CurrentVersion = 1 };
        db.Add(preparation);

        RaidPreparationVersion Version(int version, int? previous, int duration) => new()
        {
            RaidPreparationId = preparation.Id, Version = version, PreviousVersion = previous,
            RaidRuleVersionId = definition.Rules.Id, CreatedAt = now, Objective = "defeat-boss",
            Difficulty = "hard", DurationMinutes = duration
        };
        RaidPreparationMember Member(SquadMembership membership, int version, bool confirmed) => new()
        {
            RaidPreparationId = preparation.Id, Version = version, MembershipId = membership.Id,
            AccountId = membership.AccountId!.Value, Participating = confirmed ? true : null,
            ConfirmedAt = confirmed ? now : null
        };
        db.Add(Version(1, null, 1440));
        db.AddRange(roster.Select(membership => Member(membership, 1, true)));
        await db.SaveChangesAsync();

        preparation.CurrentVersion = 2;
        db.Add(Version(2, 1, 2880));
        db.AddRange(roster.Select(membership => Member(membership, 2, false)));
        await db.SaveChangesAsync();

        await using (var reread = new HabitRaidDbContext(options))
        {
            var history = await reread.RaidPreparationMembers.AsNoTracking().Where(row => row.RaidPreparationId == preparation.Id)
                .OrderBy(row => row.Version).ThenBy(row => row.AccountId).ToListAsync();
            Require(history.Count == 4 && history.Take(2).All(row => row.Participating == true)
                && history.Skip(2).All(row => row.Participating is null), "Expected confirmed v1 and pending v2 after reload");
            var version = await reread.RaidPreparationVersions.SingleAsync(row => row.RaidPreparationId == preparation.Id
                && row.Version == 2);
            Require(version.PreviousVersion == 1, "Missing v2 history link");
            var store = new RaidSnapshotStore(reread, clock, new(true));
            Require(await store.StartAsync(squad.Id, preparation.Id, 1, default) is null, "Accepted stale configuration");
            Require(await store.StartAsync(squad.Id, preparation.Id, 2, default) is null, "Counted old confirmations");
        }

        await RejectAsync("23505", context => context.Add(Member(roster[0], 2, true)));
        await RejectAsync("23503", context => context.Add(Member(roster[0], 3, false)));
        await RejectAsync("23514", context =>
        {
            var broken = Member(roster[0], 2, false);
            broken.Participating = true;
            context.Add(broken);
        });
        await db.RaidPreparationMembers.Where(row => row.RaidPreparationId == preparation.Id && row.Version == 2)
            .ExecuteUpdateAsync(update => update.SetProperty(row => row.Participating, true)
                .SetProperty(row => row.ConfirmedAt, now));

        var ready = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        async Task<RaidRun> Start()
        {
            await using var contender = new HabitRaidDbContext(options);
            await contender.Database.OpenConnectionAsync();
            await ready.Task;
            return await new RaidSnapshotStore(contender, clock, new(true)).StartAsync(squad.Id, preparation.Id, 2, default)
                ?? throw new InvalidOperationException("Confirmed preparation did not start");
        }

        var first = Start();
        var second = Start();
        ready.SetResult();
        var runs = await Task.WhenAll(first, second);
        Require(runs[0].Id == runs[1].Id && await db.RaidRuns.CountAsync() == 1, "Concurrent start duplicated run");

        var original = runs[0];
        await RejectAsync("23505", context => context.Add(new RaidRun
        {
            Id = Guid.NewGuid(), RaidPreparationId = preparation.Id, PreparationVersion = 1,
            StartedAt = now, EndsAt = now.AddDays(1), BossHp = original.BossHp, Rules = original.Rules
        }));

        await db.Squads.Where(row => row.Id == squad.Id).ExecuteUpdateAsync(update => update.SetProperty(row => row.Name, "Renamed squad"));
        await db.RaidTemplates.Where(row => row.Id == definition.Template.Id)
            .ExecuteUpdateAsync(update => update.SetProperty(row => row.Name, "Renamed template"));
        await db.SquadMemberships.Where(row => row.Id == roster[1].Id).ExecuteUpdateAsync(update => update
            .SetProperty(row => row.EndedAtUtc, now.UtcDateTime).SetProperty(row => row.EndReason, "AccountDeleted"));
        await db.Accounts.Where(row => row.Id == accounts[1].Id).ExecuteDeleteAsync();

        await using (var reread = new HabitRaidDbContext(options))
        {
            var restored = await new RaidSnapshotStore(reread, clock).FindAsync(original.Id, default);
            var expectedBoss = RaidBalance.Get(definition).BossStats("hard", 2);
            Require(restored is not null && restored.Rules == original.Rules && restored.BossHp == expectedBoss.MaxHp
                && restored.Rules.BossMaxHp == expectedBoss.MaxHp && restored.Rules.BossDefense == expectedBoss.Defense
                && restored.Rules.VictoryExperience == definition.Rules.VictoryExperience * 2
                && restored.StartedAt == now && restored.EndsAt == now.AddDays(2) && restored.Status == "Active"
                && restored.PreparationVersion == 2 && restored.Participants.Count == 2
                && restored.Participants.All(row => row.Contribution == 0)
                && restored.Participants.Any(row => row.AccountId == accounts[1].Id && row.MembershipId == roster[1].Id),
                "Recovered state depended on mutable squad, template or account");
            reread.Add(new RaidPreparation { Id = Guid.NewGuid(), SquadId = squad.Id, CurrentVersion = 1 });
            await reread.SaveChangesAsync();
        }

        await db.RaidTemplates.Where(row => row.Id == definition.Template.Id)
            .ExecuteUpdateAsync(update => update.SetProperty(row => row.Name, definition.Template.Name));
        db.ChangeTracker.Clear();
        Console.WriteLine($"{(upgrade ? "Upgrade" : "Empty")}: v1 confirmations retained, v2 pending after reload, parallel starts share one frozen run");

        async Task RejectAsync(string state, Action<HabitRaidDbContext> attach)
        {
            await using var context = new HabitRaidDbContext(options);
            attach(context);
            try { await context.SaveChangesAsync(); }
            catch (DbUpdateException error) when (error.InnerException is PostgresException pg && pg.SqlState == state)
            {
                return;
            }
            throw new InvalidOperationException($"Expected PostgreSQL constraint error {state}");
        }
    }

    private static void Require(bool condition, string message)
    {
        if (!condition) throw new InvalidOperationException(message);
    }

    private sealed class FixedClock(DateTimeOffset now) : TimeProvider
    {
        public override DateTimeOffset GetUtcNow() => now;
    }
}
