using System.Text.Json;
using HabitRaid.Api.Modules.CheckIns.Application;
using HabitRaid.Api.Modules.Raids.Infrastructure;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

internal static partial class RaidActionPostgresTests
{
    internal static async Task SpendWithdrawalRegressionAsync(string connection, string reportPath)
    {
        var options = new DbContextOptionsBuilder<HabitRaidDbContext>().UseNpgsql(connection).Options;
        var cases = new List<object>();
        var states = new List<object>();
        string status = "failed";
        string? failure = null;
        try
        {
            await using (var schema = new HabitRaidDbContext(options)) await schema.Database.MigrateAsync();
            foreach (var scenario in new[] { "last-point-race", "duplicate-action", "failure-retry" })
            {
                await using var setup = new HabitRaidDbContext(options);
                var (run, owner, _) = await SeedAsync(setup, scenario);
                await FundAsync(options, owner); // Existing real SubmitAsync fixture: two one-point credits.
                var ids = await setup.DailyCheckIns.Where(c => c.AccountId == owner)
                    .OrderBy(c => c.CheckInDate).Select(c => c.Id).ToArrayAsync();
                var clock = new Clock(Start.AddMinutes(2));
                async Task<CheckInResult<WithdrawCheckInResponse>> Withdraw(Guid id)
                {
                    await using var db = new HabitRaidDbContext(options);
                    return await new CheckInService(db, clock).WithdrawAsync(owner, id, default);
                }
                Require((await Withdraw(ids[0])).Value?.PointsReversed == 1, "Fixture withdrawal failed");
                var request = Guid.NewGuid();
                var write = new RaidActionWrite(run, owner, request, 0, "Attack", 20, 4, 1, EffectAmount: 4);
                async Task<Guid?> Append(bool inject = false)
                {
                    await using var db = new HabitRaidDbContext(options);
                    var action = await new RaidActionStore(db, clock).AppendAsync(write, async (context, id, input, ct) =>
                    {
                        var debit = await new CheckInService(context, clock).DebitRaidAsync(owner, run, id, 1, ct);
                        if (inject)
                        {
                            Require(debit.Status == RaidDebitStatus.Posted, "Fault must occur after posting");
                            throw new InjectedPostingFailure();
                        }
                        return debit.LedgerEntryId;
                    }, default);
                    return action?.Id;
                }
                async Task<string> Snapshot(string stage)
                {
                    await using var db = new HabitRaidDbContext(options);
                    var balance = await db.ActionPointAccounts.Where(a => a.AccountId == owner).Select(a => a.Balance).SingleAsync();
                    var ledger = await db.ActionPointLedgerEntries.AsNoTracking().Where(e => e.AccountId == owner)
                        .OrderBy(e => e.Id).Select(e => new { e.Id, e.CheckInId, e.RaidActionId, e.Direction, e.Amount, e.Reason }).ToArrayAsync();
                    var checkIns = await db.DailyCheckIns.AsNoTracking().Where(c => c.AccountId == owner)
                        .OrderBy(c => c.Id).Select(c => new { c.Id, c.RequestId, c.Status }).ToArrayAsync();
                    var actions = await db.RaidActions.AsNoTracking().Where(a => a.RaidRunId == run)
                        .OrderBy(a => a.Id).Select(a => new { a.Id, a.RequestId, a.LedgerEntryId }).ToArrayAsync();
                    var allocations = await db.RaidIncomeAllocations.AsNoTracking().Where(a => a.AccountId == owner)
                        .OrderBy(a => a.DebitId).ThenBy(a => a.CreditId).ToArrayAsync();
                    var raid = await db.RaidRuns.AsNoTracking().Where(r => r.Id == run)
                        .Select(r => new { r.BossHp, r.StateVersion }).SingleAsync();
                    var net = ledger.Sum(e => e.Direction == "Credit" ? e.Amount : -e.Amount);
                    var state = new { balance, net, checkIns, ledger, allocations, actions, raid };
                    states.Add(new { scenario, stage, requestId = request, accountId = owner, checkInId = ids[1], runId = run, state });
                    Require(allocations.Sum(a => a.Amount) == ledger.Where(e => e.Reason == "RaidAction").Sum(e => e.Amount)
                        && actions.All(a => ledger.Any(e => e.Id == a.LedgerEntryId && e.RaidActionId == a.Id)),
                        $"Action/allocation mismatch request={request}, checkIn={ids[1]}");
                    Require(balance == net && balance >= 0,
                        $"Inconsistent records: scenario={scenario}, request={request}, account={owner}, checkIn={ids[1]}, ledger={string.Join(',', ledger.Select(e => e.Id))}");
                    return JsonSerializer.Serialize(state);
                }
                var before = await Snapshot("before");
                if (scenario == "last-point-race")
                {
                    using var gate = new Barrier(2);
                    var spending = Task.Run(async () => { Require(gate.SignalAndWait(TimeSpan.FromSeconds(15)), "Spend barrier timeout"); return await Append(); });
                    var withdrawal = Task.Run(async () => { Require(gate.SignalAndWait(TimeSpan.FromSeconds(15)), "Withdraw barrier timeout"); return await Withdraw(ids[1]); });
                    await Task.WhenAll(spending, withdrawal);
                    var spent = spending.Result is not null;
                    Require(spent ? withdrawal.Result.Error?.ErrorCode == "check_in_already_spent"
                        : withdrawal.Result.Value?.Status == "Withdrawn", $"Race outcomes request={request}, checkIn={ids[1]}");
                    var after = await Snapshot("after-race");
                    Require((await Append()) == spending.Result, "Action retry changed winner");
                    var retry = await Withdraw(ids[1]);
                    Require(spent ? retry.Error?.ErrorCode == withdrawal.Result.Error?.ErrorCode : retry.Value == withdrawal.Result.Value,
                        $"Withdrawal retry changed result checkIn={ids[1]}");
                    Require(after == await Snapshot("after-retries"), "Race retries changed stored records");
                    using var state = JsonDocument.Parse(after);
                    Require(state.RootElement.GetProperty("balance").GetInt64() == 0, "Race did not consume exactly one point");
                    cases.Add(new { scenario, requestId = request, checkInId = ids[1], winner = spent ? "action" : "withdrawal",
                        actionStatus = spent ? "Posted" : "InsufficientBalance", actionId = spending.Result, withdrawalStatus = withdrawal.Result.Status, withdrawalError = withdrawal.Result.Error?.ErrorCode });
                }
                else if (scenario == "duplicate-action")
                {
                    var results = await Task.WhenAll(Append(), Append());
                    Require(results[0] != null && results[0] == results[1], $"Duplicate action request={request}");
                    var after = await Snapshot("after-concurrent-replay");
                    Require(await Append() == results[0] && after == await Snapshot("after-replay"), "Replay wrote additional records");
                    using var state = JsonDocument.Parse(after);
                    Require(state.RootElement.GetProperty("actions").GetArrayLength() == 1 &&
                        state.RootElement.GetProperty("balance").GetInt64() == 0, "Duplicate action charged twice");
                    cases.Add(new { scenario, requestId = request, result = "one posting, concurrent and sequential replay", actionId = results[0], replayActionId = results[1] });
                }
                else
                {
                    try { await Append(inject: true); throw new Exception("Injected fault did not occur"); }
                    catch (InjectedPostingFailure) { }
                    Require(before == await Snapshot("after-rollback"), $"Partial debit survived rollback request={request}");
                    var retry = await Append();
                    Require(retry != null, "Rollback retry did not succeed");
                    var after = await Snapshot("after-successful-retry");
                    Require(await Append() == retry && after == await Snapshot("after-replay"), "Failed action retried more than once");
                    cases.Add(new { scenario, requestId = request, injectedAfter = "DebitRaidAsync posted ledger, FIFO allocation and updated balance", actionId = retry });
                }
                Console.WriteLine($"PASS {scenario} request={request} checkIn={ids[1]}");
            }
            status = "passed";
        }
        catch (Exception error)
        {
            failure = error.ToString();
            Console.Error.WriteLine(failure);
            Console.Error.WriteLine("Last record IDs and state: " + JsonSerializer.Serialize(states.LastOrDefault()));
            throw;
        }
        finally
        {
            Directory.CreateDirectory(Path.GetDirectoryName(Path.GetFullPath(reportPath))!);
            await File.WriteAllTextAsync(reportPath, JsonSerializer.Serialize(new { status, cases, states, failure }, new JsonSerializerOptions { WriteIndented = true }));
        }
    }
    private sealed class InjectedPostingFailure : Exception;
}
