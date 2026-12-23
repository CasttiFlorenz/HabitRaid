using HabitRaid.Api.Modules.CheckIns.Domain;
using HabitRaid.Api.Modules.Rewards.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;
using Microsoft.EntityFrameworkCore.Infrastructure;
using Microsoft.EntityFrameworkCore.Migrations;
using Npgsql;

internal static class CheckInUpgradeTests
{
    internal static async Task RunAsync(HabitRaidDbContext db)
    {
        await db.GetService<IMigrator>().MigrateAsync("20261214133653_AddRaidPreparationAndRuns");
        var account = await db.Accounts.Select(a => a.Id).SingleAsync();
        var habit = Guid.NewGuid();
        var saturday = new DateTime(2026, 12, 12, 17, 0, 0, DateTimeKind.Utc);
        db.Add(new UserItem { AccountId = account, ItemId = "leaf" });
        db.Add(new UserProgress { AccountId = account, Experience = 47, Level = 6, EquippedFrameId = "leaf" });
        // Write the old schema explicitly. Current EF types lack Visibility and include the later HabitName field.
        await db.Database.ExecuteSqlInterpolatedAsync($"""
            INSERT INTO "Habits" ("Id","AccountId","Name","CreatedAtUtc","Status","ReminderEnabled","Visibility")
            VALUES ({habit},{account},'Legacy',{saturday.AddDays(-7)},'Active',false,'Detail')
            """);
        await db.Database.ExecuteSqlInterpolatedAsync($"""
            INSERT INTO "CheckInPlans" ("Id","HabitId","Version","Method","WeeklyTargetDays","TargetCount",
                "TargetUnit","CreatedAtUtc")
            VALUES ({Guid.NewGuid()},{habit},1,'Count',2,1,'page',{saturday.AddDays(-7)})
            """);
        db.Add(new ActionPointAccount { AccountId = account, Balance = 2 });
        DailyCheckIn Legacy(DateTime at, int days, string status = "Valid") => new()
        {
            Id = Guid.NewGuid(), HabitId = habit, AccountId = account, PlanVersion = 1, RequestId = Guid.NewGuid(),
            CheckInDate = DateOnly.FromDateTime(at), SubmittedAtUtc = at, Status = status,
            Method = "Count", ActualValue = 1, TargetValue = 1, Unit = "page", RuleVersion = 1,
            WeeklyTargetDays = 2, AchievedDaysAfterSubmit = days, BalanceAfterSubmit = days, PointsAwarded = 1
        };
        var second = Legacy(saturday.AddHours(8), 2);
        await db.SaveChangesAsync();
        foreach (var row in new[] { Legacy(saturday.AddHours(-1), 1, "Withdrawn"), Legacy(saturday, 1), second })
            await db.Database.ExecuteSqlInterpolatedAsync($"""
                INSERT INTO "DailyCheckIns" ("Id","HabitId","AccountId","PlanVersion","RequestId","CheckInDate",
                    "SubmittedAtUtc","Status","Method","ActualValue","TargetValue","Unit","RuleVersion",
                    "WeeklyTargetDays","AchievedDaysAfterSubmit","BalanceAfterSubmit","PointsAwarded","Visibility")
                VALUES ({row.Id},{habit},{account},1,{row.RequestId},{row.CheckInDate},{row.SubmittedAtUtc},
                    {row.Status},'Count',1,1,'page',1,2,{row.AchievedDaysAfterSubmit},{row.BalanceAfterSubmit},1,'Summary')
                """);
        db.ChangeTracker.Clear();
        await db.Database.ExecuteSqlRawAsync("""
            INSERT INTO "ActionPointLedgerEntries"
                ("Id","AccountId","CheckInId","Direction","Amount","RuleVersion","Reason","PostedAtUtc")
            SELECT gen_random_uuid(),"AccountId","Id",'Credit',1,1,'CheckInCompleted',"SubmittedAtUtc" FROM "DailyCheckIns"
            UNION ALL
            SELECT gen_random_uuid(),"AccountId","Id",'Debit',1,1,'CheckInWithdrawn',"SubmittedAtUtc" + interval '1 minute'
                FROM "DailyCheckIns" WHERE "Status" = 'Withdrawn';
            """);

        async Task<string> Ledger() => await db.Database.SqlQueryRaw<string>("""
            SELECT jsonb_agg(jsonb_build_array("Id","AccountId","CheckInId","Direction","Amount",
                "RuleVersion","Reason","PostedAtUtc") ORDER BY "Id")::text AS "Value" FROM "ActionPointLedgerEntries"
            """).SingleAsync();

        var before = await Ledger();
        try
        {
            await db.Database.MigrateAsync();
            throw new Exception("Expected a Beijing date collision");
        }
        catch (PostgresException error) when (error.SqlState == "23505" &&
            error.MessageText.Contains(habit.ToString()) && error.MessageText.Contains(second.Id.ToString()))
        {
            if (await Ledger() != before || await db.DailyCheckIns.AnyAsync(c => c.Id == second.Id &&
                c.CheckInDate != second.CheckInDate) || (await db.Database.GetAppliedMigrationsAsync())
                .Any(m => m.EndsWith("_AlignBeijingCheckInDates")))
                throw new Exception("Failed preflight mutated legacy data");
        }

        // Supply a different, non-colliding fixture. Production migrations never adjust source instants.
        var next = saturday.AddDays(1);
        await db.Database.ExecuteSqlInterpolatedAsync($"""
            UPDATE "DailyCheckIns" SET "SubmittedAtUtc" = {next} WHERE "Id" = {second.Id};
            UPDATE "ActionPointLedgerEntries" SET "PostedAtUtc" = {next} WHERE "CheckInId" = {second.Id};
            """);
        before = await Ledger();
        var instants = await db.DailyCheckIns.OrderBy(c => c.Id).Select(c => c.SubmittedAtUtc).ToListAsync();
        await db.Database.MigrateAsync();
        var progress = await db.UserProgresses.AsNoTracking().SingleAsync();
        var records = await db.DailyCheckIns.AsNoTracking().OrderBy(c => c.Id).ToListAsync();
        var valid = records.Where(c => c.Status == "Valid").OrderBy(c => c.SubmittedAtUtc).ToArray();
        if (progress is not { Level: 6, Experience: 47, EquippedFrameId: "leaf" } ||
            !instants.SequenceEqual(records.Select(c => c.SubmittedAtUtc)) ||
            !valid.Select(c => c.CheckInDate).SequenceEqual([new DateOnly(2026, 12, 13), new DateOnly(2026, 12, 14)]) ||
            valid.Any(c => c.AchievedDaysAfterSubmit != 1) || before != await Ledger() ||
            await db.ActionPointAccounts.Select(a => a.Balance).SingleAsync() != 2 ||
            await db.ActionPointLedgerEntries.SumAsync(e => e.Direction == "Credit" ? e.Amount : -e.Amount) != 2)
            throw new Exception("Upgrade changed progress, money or timestamps, or assigned the wrong week");
        Console.WriteLine("Upgrade: collision 23505 rolled back, 47 XP/L6/leaf preserved, 3 credits - 1 reversal = 2 before/after, Sat/Sun -> Sun/Mon");
    }
}
