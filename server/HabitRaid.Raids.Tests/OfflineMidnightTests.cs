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

internal static class OfflineMidnightTests
{
    private sealed class Clock(DateTimeOffset now) : TimeProvider
    {
        public DateTimeOffset Now = now;
        public override DateTimeOffset GetUtcNow() => Now;
    }
    private static void Check(bool condition, string message) { if (!condition) throw new Exception(message); }

    internal static async Task RunAsync(string connection, string report)
    {
        var cases = new List<object>();
        foreach (var checkInBeforeMidnight in new[] { false, true })
        {
            var scenario = checkInBeforeMidnight ? "check-in-before-midnight" : "offline-down-and-rescue";
            var builder = new NpgsqlConnectionStringBuilder(connection) { Database = checkInBeforeMidnight ? "midnight_prevention" : "midnight_rescue" };
            var options = new DbContextOptionsBuilder<HabitRaidDbContext>().UseNpgsql(builder.ConnectionString).Options;
            await using var db = new HabitRaidDbContext(options);
            await db.Database.MigrateAsync();
            var midnight = new DateTimeOffset(2026,12,13,16,0,0,TimeSpan.Zero);
            var clock = new Clock(midnight.AddDays(-2));
            var actors = new[] { "A", "B" }.Select(name => new Account { Id=Guid.NewGuid(),Email=$"{scenario}-{name}@example.test",PasswordHash="fixture",Nickname="Player "+name }).ToArray();
            var squad = new Squad { Id=Guid.NewGuid(),Name=scenario,Description="",MemberLimit=2,CreatedAtUtc=clock.Now.UtcDateTime };
            var roster = actors.Select((a,i) => new SquadMembership { Id=Guid.NewGuid(),SquadId=squad.Id,AccountId=a.Id,Role=i==0?"Leader":"Member",JoinedAtUtc=clock.Now.UtcDateTime }).ToArray();
            var habits = actors.Select(a => new Habit { Id=Guid.NewGuid(),AccountId=a.Id,Name="Daily responsibility",CreatedAtUtc=clock.Now.UtcDateTime }).ToArray();
            db.AddRange(actors);db.Add(squad);db.AddRange(roster);db.AddRange(habits);
            db.AddRange(habits.Select((h,i) => new CheckInPlan { Id=Guid.NewGuid(),HabitId=h.Id,Version=1,Method="Count",TargetCount=1,TargetUnit="page",WeeklyTargetDays=i==0?7:1,CreatedAtUtc=clock.Now.UtcDateTime }));
            await db.SaveChangesAsync();db.ChangeTracker.Clear();
            async Task Submit(int i)
            {
                await using var context = new HabitRaidDbContext(options);
                var result = await new CheckInService(context,clock).SubmitAsync(actors[i].Id,habits[i].Id,new(Guid.NewGuid(),1,1,"page",null),default);
                Check(result.Status==201 && result.Value?.PointsAwarded==1,"Real check-in did not award one point");
            }
            clock.Now=midnight.AddDays(-1).AddHours(-4);await Submit(1);
            clock.Now=midnight.AddMinutes(-10);
            var definition=(await new RaidCatalog(db).ListAvailableAsync(default)).Single();
            var prep=Guid.NewGuid();db.Add(new RaidPreparation {Id=prep,SquadId=squad.Id,CurrentVersion=1});
            db.Add(new RaidPreparationVersion {RaidPreparationId=prep,Version=1,RaidRuleVersionId=definition.Rules.Id,CreatedAt=clock.Now,Objective="defeat-boss",Difficulty="normal",DurationMinutes=1440});
            db.AddRange(roster.Select(m=>new RaidPreparationMember {RaidPreparationId=prep,Version=1,MembershipId=m.Id,AccountId=m.AccountId!.Value,Participating=true,ConfirmedAt=clock.Now}));
            await db.SaveChangesAsync();db.ChangeTracker.Clear();
            var run=await new RaidSnapshotStore(db,clock, new(true)).StartAsync(squad.Id,prep,1,default) ?? throw new Exception("Start failed");
            // Low HP is the only health fixture; midnight damage and rescue use production services.
            await db.RaidCharacters.Where(c=>c.RaidRunId==run.Id&&c.AccountId==actors[0].Id).ExecuteUpdateAsync(s=>s.SetProperty(c=>c.CurrentHp,2));
            db.ChangeTracker.Clear();
            async Task<RaidBattle> Read(int actor)
            {
                await using var context=new HabitRaidDbContext(options);
                return (await new RaidPreparationService(context,new RaidCatalog(context),clock).BattleAsync(squad.Id,actors[actor].Id,run.Id,default)).Value ?? throw new Exception("Read failed");
            }
            var beforeA=await Read(0);var beforeB=await Read(1);
            Check(beforeA.MyRisk?.ExpectedDamage==3 && beforeB.MyRisk?.ExpectedDamage==3 && beforeB.MyRiskSummary==null,"Normal damage must be independent of weekly progress");
            if(checkInBeforeMidnight)
            {
                clock.Now=midnight.AddSeconds(-1);await Submit(0);
                Check((await Read(0)).Effects is { InspirationStacks: 1, BonusPercent: 10, Attack: 6 },
                    "Pre-midnight check-in did not grant inspiration");
                var defense=await new RaidActionService(db,clock,new CheckInService(db,clock))
                    .SubmitAsync(squad.Id,run.Id,actors[0].Id,new(Guid.NewGuid(),"defense",0,roster[0].Id),default);
                Check(defense.Value?.Shield==4 && (await Read(0)).MyRisk?.ExpectedDamage==0,"Defense failed");
                db.ChangeTracker.Clear();
            }
            // No A reads or actions occur while the background midnight service runs.
            clock.Now=midnight;
            async Task<int> Resolve()
            {
                await using var context=new HabitRaidDbContext(options);
                return await new RaidNightService(context,clock).ResolveThroughAsync(run.Id,new DateOnly(2026,12,13),default);
            }
            Check(await Resolve()==1 && await Resolve()==0,"Midnight should apply once");
            var rows=await db.RaidNightResults.AsNoTracking().Where(n=>n.RaidRunId==run.Id).ToArrayAsync();
            var ar=rows.Single(n=>n.AccountId==actors[0].Id);var br=rows.Single(n=>n.AccountId==actors[1].Id);
            Check(ar.HpBefore==2 && ar.HpAfter==(checkInBeforeMidnight?2:0) && ar.RawDamage==3 && ar.Mitigated==(checkInBeforeMidnight?3:0),"Wrong A midnight result");
            Check(br.HpBefore==16 && br.HpAfter==13 && br.RawDamage==3 && br.WeeklyExempt==0,"Wrong fixed damage on B");
            var observedB=await Read(1);var reenteredA=await Read(0);
            string Shared(RaidBattle view)=>JsonSerializer.Serialize(new {view.Version,view.TeamContribution,members=view.Members.Select(m=>new {m.MembershipId,m.CurrentHp,m.MaxHp,m.Down,m.Contribution,m.Shield,m.RescuesRemaining})});
            Check(Shared(observedB)==Shared(reenteredA),"Fresh-context reentry disagrees with observer");
            RaidActionReceipt? receipt=null;
            if(!checkInBeforeMidnight)
            {
                Check(observedB.Members.Single(m=>m.MembershipId==roster[0].Id).Down && observedB.Actions.Rescue,"Observer did not see A down or rescue available");
                var input=new SubmitRaidAction(Guid.NewGuid(),"rescue",observedB.Version,roster[0].Id);
                async Task<RaidActionReceipt> Rescue()
                {
                    await using var context=new HabitRaidDbContext(options);
                    return (await new RaidActionService(context,clock,new CheckInService(context,clock)).SubmitAsync(squad.Id,run.Id,actors[1].Id,input,default)).Value ?? throw new Exception("Rescue failed");
                }
                receipt=await Rescue();Check(receipt==await Rescue() && receipt.Charged==1 && receipt.Healed==4 && receipt.Balance==0,"Rescue replay duplicated charge or changed receipt");
                Check(await Resolve()==0,"Reconnect/rescue replayed the same night");
            }
            var finalA=await Read(0);var finalB=await Read(1);
            var aState=finalA.Members.Single(m=>m.IsMe);var bState=finalB.Members.Single(m=>m.IsMe);
            Check(aState.CurrentHp==(checkInBeforeMidnight?2:4) && !aState.Down && bState.CurrentHp==13,"Final HP mismatch");
            Check(Shared(finalA)==Shared(finalB),"Final clients disagree");
            var debitCount=await db.ActionPointLedgerEntries.CountAsync(l=>l.RaidRunId==run.Id);
            Check(debitCount==1 && await db.RaidNights.CountAsync()==1,"Extra debit or duplicated night");
            cases.Add(new {scenario,runId=run.Id,midnightUtc=midnight,night=new {aHpBefore=ar.HpBefore,aHpAfter=ar.HpAfter,aDamage=ar.RawDamage-ar.Mitigated,bHpAfter=br.HpAfter,bWeeklyExempt=br.WeeklyExempt},freshContextReentryMatches=true,final=new {version=finalA.Version,aHp=aState.CurrentHp,bHp=bState.CurrentHp,aBalance=finalA.MyBalance,bBalance=finalB.MyBalance,contribution=finalA.TeamContribution,debitCount},rescue=receipt});
        }
        Directory.CreateDirectory(Path.GetDirectoryName(Path.GetFullPath(report))!);
        await File.WriteAllTextAsync(report,JsonSerializer.Serialize(new {status="passed",scope="Controlled-clock PostgreSQL service integration; physical device disconnect/relogin and recordings are separate",cases},new JsonSerializerOptions {WriteIndented=true}));
        Console.WriteLine("PASS #224 low-HP offline midnight, fixed damage for observer, fresh-context reentry, once-only paid rescue and pre-midnight shield");
    }
}
