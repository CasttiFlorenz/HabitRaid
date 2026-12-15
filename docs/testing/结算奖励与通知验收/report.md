# 结算奖励与通知验收

2026-12-15，#226、#227，基线 `974bc8e`。Windows、.NET 10、PostgreSQL 17.12。使用一次性数据库验证空库和升级库。数据源和投递结果由[测试代码](../../../server/HabitRaid.Raids.Tests/SettlementOutputTests.cs)构造，发放登记、外键、查询、回滚和新进程恢复使用真实数据库。未连接推送渠道或 Android 客户端。

## 同场两人的发放结果

测试从原有副本场次构造胜利结算 R。甲原有 leaf 并佩戴 tide，乙没有 leaf。测试输入为每人 10 经验和一个 leaf。R 和甲乙是测试记录的代称。

| 结算 | 成员 | 奖励键 | 数量 | 可追溯的来源 |
| --- | --- | --- | ---: | --- |
| R | 甲 | experience | 10 | 甲的经验流水，SourceId 为 R |
| R | 甲 | leaf | 1 | 甲已有的 leaf，仍佩戴 tide |
| R | 乙 | experience | 10 | 乙的经验流水，SourceId 为 R |
| R | 乙 | leaf | 1 | 乙新获得的 leaf |

按结算编号读取，得到四条发放记录。重复执行登记方法均返回 false。将甲的同一笔奖励改为 11 经验重放，服务拒绝。测试直接写重复记录，PostgreSQL 返回 23505。未参战账号、引用其他人库存、经验流水金额不匹配返回 23503。物品数量为 2 返回 23514。

```csharp
var grants = await rewards.ForSettlementAsync(runId, ct);
var mine = grants.Where(g => g.AccountId == signedInAccountId).ToArray();
```

## 一人在线、一人离线

| 时点 | 甲 | 乙 | 结果 |
| --- | --- | --- | --- |
| 结算未完成 | Pending | Pending | 待投递扫描返回 0 条 |
| 完成后首次尝试 | Delivered，1 次 | Retry，1 次 | 乙延迟 2 分钟，立即扫描返回 0 条 |
| 重复入队 | 保留原状态 | 保留原编号与时间 | 通知共 2 条 |
| 新进程按重试时间扫描 | 不返回 | 仅返回乙，目标为 raid-report | 恢复原场次入口，模拟乙送达 |
| 再次查询 | Delivered，1 次 | Delivered，2 次 | 待发送为 0，发放仍为 4 条，经验流水仍为 2 条 |

通过独立 dotnet 进程重新打开数据库，按测试时间读取到期记录。没有等待真实的两分钟。错误收件人、过期的尝试次数及已送达后的迟到回调均未改变记录。直接写重复通知返回 23505，非法投递状态返回 23514。

## 迁移和回滚

- 升级场景在 AddRaidIncomeAllocations 版本保留既有结算、经验与库存，连续应用两次迁移，未产生历史发放或通知，原有经验流水数量与 leaf 持有关系不变。
- 同一事务内登记奖励和通知后回滚，两表均未留下记录。永久删除乙的数据库测试在事务内验证级联清理和甲的记录隔离，随后回滚。
- EF 未发现待生成的模型变更。打卡、习惯、Agent、身份模块的回归测试通过。

## 复跑

在仓库根目录执行。最后一条传入本机隔离 PostgreSQL 17 的端口，沿用测试项目的数据库凭据，需要建库权限。测试在随机命名的数据库中执行，包括回退及升级。原有 CI 的 raid-catalog 任务使用同一测试入口。

```powershell
dotnet build server/HabitRaid.Raids.Tests
dotnet ef migrations has-pending-model-changes --project server/HabitRaid.Api --no-build
dotnet run --project server/HabitRaid.Raids.Tests --no-build -- 56492
```

生产环境的奖励计算、经验升级、物品发放、投递和后台调度分别由后续任务接入。参见[数据库规约](../../standards/DATABASE.md)。
