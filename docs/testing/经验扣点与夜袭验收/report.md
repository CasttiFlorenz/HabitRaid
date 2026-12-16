# 经验、行动扣点与夜袭记录验收

2026-12-16 在 Windows、.NET SDK 10.0.202、EF Core 10.0.9、PostgreSQL 17.12 上验证，基线为 `48da3fe`。Docker Desktop 初始化失败，使用仅监听本机的临时 PostgreSQL 实例。没有新增 HTTP 入口，未运行 Docker HTTP 联调。

## #161 结算经验

在结算事务中使用同一个 DbContext。首版每人每场汇总一笔经验，来源编号沿用场次编号。首次入账的返回值供结算保存报告。重放时 `Added` 为 false，前后值均为当前进度，调用方保留首次报告。

```csharp
var change = await new ExperienceService(db, clock).PostAsync(accountId, runId, 10, 1, ct);
```

| 操作 | 经验及等级 | 该账号来源行数 |
| --- | --- | ---: |
| 首次 +10 后调用方回滚 | 无进度行 | 0 |
| 两个连接同时提交同一来源 +10 | 0 → 10，1 → 2 级。另一次返回 10 → 10 | 1 |
| 两个连接分别提交新来源 +7、+13 | 10 → 30，2 → 3 级 | 3 |
| 原来源改发 +11 | 拒绝，仍为 30 经验、3 级 | 3 |

[规则和并发测试](../../../server/HabitRaid.Raids.Tests/PostingServiceTests.cs)另验溢出、非正数、缺少事务和旧账号等级保护。v1 门槛为 0、10、30、60、100。旧账号已有等级高于计算值时保留已有等级，47 经验的 6 级账号收到 10 经验后保持 6 级。[结算测试](../../../server/HabitRaid.Raids.Tests/SettlementOutputTests.cs)核对来源外键、实际入账与佩戴保留。

## #172 按行动扣点

[行动存储测试](../../../server/HabitRaid.Raids.Tests/RaidActionPostgresTests.cs)将下列调用放在 `RaidActionStore.AppendAsync` 的扣点回调中。费用取自服务端，行动编号由存储层生成。付款失败时回调返回空流水编号，调用方放弃本次行动。

```csharp
var debit = await new CheckInService(db, clock)
    .DebitRaidAsync(write.AccountId, write.RaidRunId, actionId, write.PointCost, ct);
return debit.LedgerEntryId;
```

| 余额仅剩 1 点，两笔不同的行动各需 1 点 | 实扣 | 返回余额 | 流水编号 |
| --- | ---: | ---: | --- |
| Posted | 1 | 0 | 新编号 D |
| InsufficientBalance | 0 | 0 | 空 |
| 成功行动重放 Replay | 0 | 0 | 原编号 D |

并发顺序不固定。两笔合计新增一条支出和一条 1 点收入分摊，余额为零。行动编号复用但账号、场次或费用不一致时返回 Conflict，隐藏原流水编号。另验回调拒绝和返回错误流水编号，均保留原余额和战况，没有残留支出或分摊。

## #205 每日夜袭

[存储与重启测试](../../../server/HabitRaid.Raids.Tests/RaidNightTests.cs)使用两场各两名角色。北京 2026 年 12 月 15 日 00:00 对应 UTC 12 月 14 日 16:00，业务日期为 12 月 14 日。另一场延迟 5 分钟写入，仍归同一个业务日。

```csharp
var nights = new RaidNightStore(db);
var date = new DateOnly(2026, 12, 14);
var saved = await nights.FindAsync(runId, date, ct);
var mine = await nights.MineAsync(runId, date, authenticatedAccountId, ct);
var team = await nights.TeamAsync(runId, date, authenticatedAccountId, ct);
```

- 恢复时按场次和日期查找整晚数据，仅供内部使用。写入方加载完整参战名单，在持有场次锁的事务中调用 `nights.Stage(run, date, recordedAtUtc, results)` 并与战况一起保存。重复事件和重复角色由主键拒绝，均为 23505。
- 独立进程读回第一场本人的规则版本 1、漏打 3、周豁免 2、原始伤害 6、实际减免 4、生命 16 → 14。队伍战报仅含场内名称、实际损血和前后生命，另一人 16 → 16。第一场玩家查询第二场时，本人结果为空，队伍列表为空。
- 两场共两条事件、四条结果，行动和流水数量不变。无有效事件或角色的外键错误为 23503，负豁免数和损血不符为 23514。回滚后两表均为空。升级前已有四名角色和两条行动，升级后保留原记录，没有补造夜袭。
- 测试传入已计算的逐人结果。午夜调度、扣血执行及对外战报接口由后续流程接入。

## 复跑

在仓库根目录执行。数据库测试使用专用空实例，端口按实际替换。测试账号为 postgres，密码为 disposable，需要建库权限。程序创建随机命名的测试库，结束后销毁临时实例。

```powershell
dotnet build server/HabitRaid.Raids.Tests
dotnet ef migrations has-pending-model-changes --project server/HabitRaid.Api --no-build
dotnet run --project server/HabitRaid.Raids.Tests --no-build -- --unit
dotnet run --project server/HabitRaid.Raids.Tests --no-build -- 55172
```

构建零警告、零错误，EF 无待迁移变更。空库、旧库升级和独立进程恢复均通过。另运行守护者数值模拟及 Agent、Identity、CheckIns、Habits 测试程序，均通过。
