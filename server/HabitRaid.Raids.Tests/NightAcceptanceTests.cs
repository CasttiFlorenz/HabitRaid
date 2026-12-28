using System.Text.Json;
using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.Habits.Domain;
using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Modules.Raids.Application;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Modules.Squads.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;
using Npgsql;

internal static class NightAcceptanceTests
{
    private sealed class Clock(DateTimeOffset now) : TimeProvider
    {
        public DateTimeOffset Now = now;
        public override DateTimeOffset GetUtcNow() => Now;
    }
    private static void Check(bool value, string message) { if (!value) throw new Exception(message); }

    internal static async Task RunAsync(string connection, string report)
    {
        var records = new List<object>();
        foreach (var scenario in new[] { "baseline", "two-weekly-exemptions", "full-attendance" })
        {
            var builder = new NpgsqlConnectionStringBuilder(connection) { Database = "night_" + scenario.Replace('-', '_') };
            var options = new DbContextOptionsBuilder<HabitRaidDbContext>().UseNpgsql(builder.ConnectionString).Options;
            await using var db = new HabitRaidDbContext(options);
            await db.Database.MigrateAsync();
            var sunday = new DateTimeOffset(2026,12,13,4,0,0,TimeSpan.Zero);
            var clock = new Clock(sunday.AddDays(-2));
            var actors = Enumerable.Range(0,3).Select(i => new Account { Id=Guid.NewGuid(),Email=$"{scenario}-{i}@example.test",PasswordHash="fixture" }).ToArray();
            var squad = new Squad { Id=Guid.NewGuid(),Name=scenario,Description="",MemberLimit=3,CreatedAtUtc=clock.Now.UtcDateTime };
            var roster = actors.Select((a,i) => new SquadMembership { Id=Guid.NewGuid(),SquadId=squad.Id,AccountId=a.Id,Role=i==0?"Leader":"Member",JoinedAtUtc=clock.Now.UtcDateTime }).ToArray();
            db.AddRange(actors);db.Add(squad);db.AddRange(roster);
            var habits = new[] { 3,5,7 }.Select(n => Enumerable.Range(0,n).Select(_ => Guid.NewGuid()).ToArray()).ToArray();
            for(var i=0;i<3;i++) for(var h=0;h<habits[i].Length;h++)
            {
                db.Add(new Habit { Id=habits[i][h],AccountId=actors[i].Id,Name=$"Habit {h}",CreatedAtUtc=clock.Now.UtcDateTime });
                db.Add(new CheckInPlan { Id=Guid.NewGuid(),HabitId=habits[i][h],Version=1,CreatedAtUtc=clock.Now.UtcDateTime,Method="Count",WeeklyTargetDays=scenario=="two-weekly-exemptions"&&i==2&&h<2?1:7,TargetCount=1,TargetUnit="page" });
            }
            await db.SaveChangesAsync();
            async Task Submit(int i,int h)
            {
                var result=await new CheckInService(db,clock).SubmitAsync(actors[i].Id,habits[i][h],new(Guid.NewGuid(),1,1,"page",null),default);
                Check(result.Status==201,"Real check-in income failed");db.ChangeTracker.Clear();
            }
            clock.Now=sunday.AddDays(-1);
            for(var h=0;h<3;h++) await Submit(0,h);
            if(scenario=="two-weekly-exemptions") for(var h=0;h<2;h++) await Submit(2,h);
            clock.Now=sunday;
            if(scenario=="full-attendance") for(var i=0;i<3;i++) for(var h=0;h<habits[i].Length;h++) await Submit(i,h);
            var definition=(await new RaidCatalog(db).ListAvailableAsync(default)).Single();
            var prep=Guid.NewGuid();db.Add(new RaidPreparation { Id=prep,SquadId=squad.Id,CurrentVersion=1 });
            db.Add(new RaidPreparationVersion { RaidPreparationId=prep,Version=1,RaidRuleVersionId=definition.Rules.Id,CreatedAt=clock.Now,Objective="defeat-boss",Difficulty="hard",DurationMinutes=10080 });
            db.AddRange(roster.Select(m=>new RaidPreparationMember { RaidPreparationId=prep,Version=1,MembershipId=m.Id,AccountId=m.AccountId!.Value,Participating=true,ConfirmedAt=clock.Now }));
            await db.SaveChangesAsync();db.ChangeTracker.Clear();
            var run=await new RaidSnapshotStore(db,clock, new(true)).StartAsync(squad.Id,prep,1,default) ?? throw new Exception("Start failed");
            async Task<int[]> Hp() => await db.RaidCharacters.AsNoTracking().Where(c=>c.RaidRunId==run.Id).OrderBy(c=>c.AccountId).Select(c=>c.CurrentHp).ToArrayAsync();
            if(scenario=="baseline")
            {
                var before=await Hp();
                for(var version=0;version<3;version++)
                {
                    await using var actionDb=new HabitRaidDbContext(options);
                    var result=await new RaidActionService(actionDb,clock,new CheckInService(actionDb,clock)).SubmitAsync(squad.Id,run.Id,actors[0].Id,new(Guid.NewGuid(),"attack",version),default);
                    Check(result.Value!=null,"Daytime action failed");db.ChangeTracker.Clear();
                    var afterAction=await Hp();
                    Check(before.SequenceEqual(afterAction),"Daytime action caused retaliation");
                }
            }
            var midnight=new DateTimeOffset(2026,12,13,16,0,0,TimeSpan.Zero);
            clock.Now=midnight;
            async Task<int> Night(DateOnly through)
            {
                await using var nightDb=new HabitRaidDbContext(options);
                return await new RaidNightService(nightDb,clock).ResolveThroughAsync(run.Id,through,default);
            }
            Check(await Night(new DateOnly(2026,12,13))==1,"Missing midnight");
            db.ChangeTracker.Clear();
            var expected=new[]{8,8,8};
            var rows=await db.RaidNightResults.AsNoTracking().Where(n=>n.RaidRunId==run.Id).ToArrayAsync();
            for(var i=0;i<3;i++)
            {
                var row=rows.Single(n=>n.AccountId==actors[i].Id);
                Check(row.HpBefore==16&&row.HpAfter==16-expected[i]&&row.RawDamage==expected[i],"Fixed hard damage must be independent of attendance");
                Check(row.WeeklyExempt==0 && row.Missed==0,"Fixed damage must not reveal attendance");
            }
            var snapshot=await Hp();
            var duplicate=await Night(new DateOnly(2026,12,13));
            var afterDuplicate=await Hp();
            Check(duplicate==0&&snapshot.SequenceEqual(afterDuplicate),"Duplicate midnight damaged twice");
            records.Add(new {scenario,runId=run.Id,firstNight=actors.Select((a,i)=>new {player=i,damage=expected[i],hp=16-expected[i]}),daytimeActionsWithoutRetaliation=scenario=="baseline"?3:0});
            if(scenario=="two-weekly-exemptions")
            {
                // One shield keeps the rescuer alive through the second hard night.
                await using var guardDb=new HabitRaidDbContext(options);
                var defense=await new RaidActionService(guardDb,clock,new CheckInService(guardDb,clock))
                    .SubmitAsync(squad.Id,run.Id,actors[0].Id,new(Guid.NewGuid(),"defense",1,roster[0].Id),default);
                Check(defense.Value?.Shield==4,"Second-night defense failed");
                clock.Now=midnight.AddDays(1);
                await Night(new DateOnly(2026,12,14));db.ChangeTracker.Clear();
                var second=await db.RaidNightResults.AsNoTracking().Where(n=>n.RaidRunId==run.Id&&n.BusinessDate==new DateOnly(2026,12,14)).ToArrayAsync();
                Check(second.Length==3 && second.All(n=>n.WeeklyExempt==0 && n.Missed==0 && n.RawDamage==8) && second.Single(n=>n.AccountId==actors[0].Id).HpAfter==4,"Wrong fixed damage after week rollover");
                var version=await db.RaidRuns.Where(r=>r.Id==run.Id).Select(r=>r.StateVersion).SingleAsync();
                await using var rescueDb=new HabitRaidDbContext(options);
                var rescued=await new RaidActionService(rescueDb,clock,new CheckInService(rescueDb,clock)).SubmitAsync(squad.Id,run.Id,actors[0].Id,new(Guid.NewGuid(),"rescue",version,roster[1].Id),default);
                Check(rescued.Value!=null,"Real rescue after midnight failed");db.ChangeTracker.Clear();
                Check(await db.RaidCharacters.AnyAsync(c=>c.RaidRunId==run.Id&&c.AccountId==actors[1].Id&&c.CurrentHp==4&&c.RescuesUsed==1),"Wrong rescue HP or count");
                clock.Now=midnight.AddDays(2);await Night(new DateOnly(2026,12,15));db.ChangeTracker.Clear();
                Check((await new RaidSettlementStore(db).FindAsync(run.Id,default))?.Reason==RaidEndReason.Wipe,"Missing wipe after rescue");
                Check(await db.ActionPointLedgerEntries.CountAsync(l=>l.RaidRunId==run.Id)==2,"Night charged points or rescue posted twice");
                records.Add(new {scenario="week-reset-rescue-wipe",weeklyExempt=0,rescueHp=4,defenseCost=1,rescueCost=1,nights=3});
            }
        }
        Directory.CreateDirectory(Path.GetDirectoryName(Path.GetFullPath(report))!);
        await File.WriteAllTextAsync(report,JsonSerializer.Serialize(new {status="passed",cases=records},new JsonSerializerOptions {WriteIndented=true}));
        Console.WriteLine("PASS #222 fixed hard damage, varying attendance, daytime actions, all-attendance, week reset, paid rescue and wipe; shield and rescue verified");
    }
}
