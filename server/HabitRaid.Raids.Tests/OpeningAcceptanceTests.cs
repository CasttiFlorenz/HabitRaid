using System.Text.Json;
using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.Habits.Domain;
using HabitRaid.Api.Modules.Identity.Domain;
using HabitRaid.Api.Modules.Raids.Application;
using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Modules.Rewards.Domain;
using HabitRaid.Api.Modules.Squads.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;
using Npgsql;

internal static class OpeningAcceptanceTests
{
    private sealed class Clock : TimeProvider
    {
        public override DateTimeOffset GetUtcNow() => new(2026,12,11,10,0,0,TimeSpan.Zero);
    }
    private static void Check(bool value,string message) { if (!value) throw new Exception(message); }
    internal static async Task RunAsync(string connection,string report)
    {
        var options=new DbContextOptionsBuilder<HabitRaidDbContext>().UseNpgsql(connection).Options;
        var clock=new Clock();
        await using var db=new HabitRaidDbContext(options);
        await db.Database.MigrateAsync();
        var definition=(await new RaidCatalog(db).ListAvailableAsync(default)).Single();
        var balance=RaidBalance.Get(definition);
        foreach(var (difficulty,players,hp,defense) in new[]{("normal",2,16,1),("normal",3,24,1),("hard",2,24,2),("hard",3,36,2)})
        {
            var boss=balance.BossStats(difficulty,players);
            Check(boss.MaxHp==hp && boss.Defense==defense,"Independent boss table mismatch");
        }
        Check(balance.PlayerStats(1)==(16,6,4) && balance.PlayerStats(4)==(22,9,5),"Independent growth table mismatch");
        RaidBalanceSimulation.Run(); // Existing fixed-input winning and wipe calculations.
        var owners=Enumerable.Range(0,2).Select(i=>new Account { Id=Guid.NewGuid(),Email=$"opening202-{i}@example.test",PasswordHash="fixture",Nickname=$"Player {i}" }).ToArray();
        db.AddRange(owners);await db.SaveChangesAsync();
        var initialBalances=await db.ActionPointAccounts.CountAsync();
        Check(initialBalances==0,"New players did not begin at zero");
        for(var i=0;i<2;i++) for(var h=0;h<2;h++)
        {
            var habit=new Habit {Id=Guid.NewGuid(),AccountId=owners[i].Id,Name=$"Earn {h}",CreatedAtUtc=clock.GetUtcNow().UtcDateTime.AddHours(-1)};
            db.Add(habit);db.Add(new CheckInPlan {Id=Guid.NewGuid(),HabitId=habit.Id,Version=1,Method="Count",WeeklyTargetDays=3,TargetCount=1,TargetUnit="page",CreatedAtUtc=habit.CreatedAtUtc});
            await db.SaveChangesAsync();
            var posted=await new CheckInService(db,clock).SubmitAsync(owners[i].Id,habit.Id,new(Guid.NewGuid(),1,1,"page",null),default);
            Check(posted.Status==201 && posted.Value?.PointsAwarded==1,"Genuine income failed");db.ChangeTracker.Clear();
        }
        async Task<(Squad Squad,Guid Prep)> Prepare(string difficulty)
        {
            var squad=new Squad {Id=Guid.NewGuid(),Name="Opening acceptance",Description="",MemberLimit=3,CreatedAtUtc=clock.GetUtcNow().UtcDateTime};
            var prep=Guid.NewGuid();db.Add(squad);
            var roster=owners.Select((a,i)=>new SquadMembership {Id=Guid.NewGuid(),SquadId=squad.Id,AccountId=a.Id,Role=i==0?"Leader":"Member",JoinedAtUtc=squad.CreatedAtUtc}).ToArray();db.AddRange(roster);
            db.Add(new RaidPreparation {Id=prep,SquadId=squad.Id,CurrentVersion=1});
            db.Add(new RaidPreparationVersion {RaidPreparationId=prep,Version=1,RaidRuleVersionId=definition.Rules.Id,CreatedAt=clock.GetUtcNow(),Objective="defeat-boss",Difficulty=difficulty,DurationMinutes=1440});
            db.AddRange(roster.Select(m=>new RaidPreparationMember {RaidPreparationId=prep,Version=1,MembershipId=m.Id,AccountId=m.AccountId!.Value,Participating=true,ConfirmedAt=clock.GetUtcNow()}));
            await db.SaveChangesAsync();db.ChangeTracker.Clear();return(squad,prep);
        }
        async Task<(RaidOpeningPreview Preview,RaidStarted Receipt,RaidCharacter[] Characters)> Launch(Squad squad,Guid prep,int hp,int level)
        {
            var preview=await new RaidSnapshotStore(db,clock, new(true)).PreviewAsync(squad.Id,prep,1,owners[0].Id,default) ?? throw new Exception("Missing preview");
            var result=await new RaidPreparationService(db,new RaidCatalog(db),clock, policy: new(true)).StartAsync(squad.Id,owners[0].Id,new(prep,1),default);
            var receipt=result.Value ?? throw new Exception(result.Error);
            var chars=await db.RaidCharacters.AsNoTracking().Where(c=>c.RaidRunId==receipt.RunId).OrderBy(c=>c.AccountId).ToArrayAsync();
            Check(preview.BossMaxHp==receipt.BossHp && receipt.BossHp==hp && receipt.Participants.All(p=>p.Contribution==0),"Preview/start boss or initial contribution mismatch");
            foreach(var c in chars)
            {
                var expected=preview.Characters.Single(p=>p.AccountId==c.AccountId);
                Check(c.Level==level && c.MaxHp==expected.MaxHp && c.CurrentHp==expected.MaxHp && c.Attack==expected.Attack && c.Defense==expected.Defense,"Preview/start/database character mismatch");
            }
            return(preview,receipt,chars);
        }
        var normalPrep=await Prepare("normal");
        var normal=await Launch(normalPrep.Squad,normalPrep.Prep,16,1);
        var frozen=JsonSerializer.Serialize(normal.Characters);
        var xp=await db.Set<LevelThreshold>().Where(t=>t.Level==4 && t.RuleVersion==1).Select(t=>t.MinimumExperience).SingleAsync();
        db.AddRange(owners.Select(a=>new UserProgress {AccountId=a.Id,Level=4,Experience=xp}));await db.SaveChangesAsync();db.ChangeTracker.Clear();
        var hardPrep=await Prepare("hard");
        var hard=await Launch(hardPrep.Squad,hardPrep.Prep,24,4);
        Check(hard.Characters.All(c=>c.MaxHp==22 && c.Attack==9 && c.Defense==5),"New run did not take new level");
        var old=await db.RaidCharacters.AsNoTracking().Where(c=>c.RaidRunId==normal.Receipt.RunId).OrderBy(c=>c.AccountId).ToArrayAsync();
        Check(JsonSerializer.Serialize(old)==frozen,"Old opening snapshot changed");
        var rounds=new List<object>();
        for(var turn=0;turn<3;turn++)
        {
            await using var actor=new HabitRaidDbContext(options);
            var input=new SubmitRaidAction(Guid.NewGuid(),"attack",turn);
            var result=await new RaidActionService(actor,clock,new CheckInService(actor,clock)).SubmitAsync(normalPrep.Squad.Id,normal.Receipt.RunId,owners[turn%2].Id,input,default);
            var hit=result.Value ?? throw new Exception(result.Error);
            Check(hit.Damage==(turn==2?4:6) && hit.BossHp==new[]{10,4,0}[turn],"Minimum affordable route failed");
            rounds.Add(hit);
        }
        Check(await db.ActionPointAccounts.SumAsync(a=>a.Balance)==1 && await db.RaidActions.CountAsync()==3,"Route overspent or duplicated an action");
        Console.WriteLine("PASS minimum-route: two real check-ins each, three paid hits 6/6/4, victory");
        var nightBuilder=new NpgsqlConnectionStringBuilder(connection) {Database="opening_night"};
        var nightOptions=new DbContextOptionsBuilder<HabitRaidDbContext>().UseNpgsql(nightBuilder.ConnectionString).Options;
        await RaidRiskTests.RunAsync(nightOptions); // Existing real three-player Sunday/Monday, shield and wipe integration.
        await using var nightDb=new HabitRaidDbContext(nightOptions);
        var nights=await nightDb.RaidNights.AsNoTracking().Include(n=>n.Results).OrderBy(n=>n.BusinessDate).Select(n=>new {n.BusinessDate,n.StateVersion,Players=n.Results.Select(r=>new {r.AccountId,r.WeeklyExempt,r.Missed,r.HpBefore,r.HpAfter,r.Mitigated})}).ToArrayAsync();
        Directory.CreateDirectory(Path.GetDirectoryName(Path.GetFullPath(report))!);
        await File.WriteAllTextAsync(report,JsonSerializer.Serialize(new {status="passed",minimumPreparation=new {players=2,habitsEach=2,earned=4,attackCost=1},normal,hard,rounds,nights},new JsonSerializerOptions{WriteIndented=true,IncludeFields=true}));
        Console.WriteLine("PASS opening-preview-start-database; new level/difficulty, old snapshot frozen; three-player fixed night damage");
    }
}
