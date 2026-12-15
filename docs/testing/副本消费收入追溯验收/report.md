# 副本消费收入追溯验收

#171，基线 `1f4939a`，2026-12-15。Windows、.NET 10、PostgreSQL 17.12。使用本机隔离实例，覆盖空库、已有流水的升级库和失败回滚。测试通过服务方法和数据库执行，未运行 Android 或 HTTP 联调。

## 两次打卡只用一笔

[测试源码](../../../server/HabitRaid.Raids.Tests/RaidIncomeAllocationTests.cs) 复用已有场次与账号。第一场原有一笔已消费的打卡 X 和一笔已撤回的打卡。然后在同一天依次新增收入 A、B，各 1 点。新行动只消费 1 点，因此 A 被使用，B 保持可用。第二场开始前另加收入 C，共 3 点。C 是用于验证部分分摊的测试数据，当前正常打卡仍发 1 点。

| 操作 | 分摊结果 | 操作后余额 | 该场应交给结算的打卡 |
| --- | --- | ---: | --- |
| 第一场消费 1 点 | A 取 1 | 1 | X、A |
| 撤回 A | 409 check_in_already_spent | 1 | X、A |
| 新增 C 后第二场消费 3 点 | B 取 1，C 从起点 0 取 2 | 1 | B、C |
| 第二场再申请 2 点 | 收入不足，事务回滚 | 1 | B、C |
| 两个连接各申请最后 1 点 | 一次成功，C 从起点 2 取 1 | 0 | B、C，C 只出现一次 |

复核单个行动和全场的调用如下。参数来自当前账号与实际场次，明细保留收入、支出、打卡编号及分摊点数。

```csharp
var shares = await service.ActionIncomeAsync(accountId, firstRunId, firstActionId, ct);
var firstIds = await service.UsedCheckInIdsAsync(firstRunId, ct);
var secondIds = await service.UsedCheckInIdsAsync(secondRunId, ct);
```

## 约束和回滚

- 切换账号或场次查询同一行动，返回空集合。本人额度耗尽时，其他账号仍有余额也不能继续分摊。
- 超额消费不会留下支出或部分分摊。有效支出在事务内即可查到对应收入，主动回滚后两者一起消失。
- 修改或删除分摊、追加已完整分摊的支出明细、改写支出金额均被 PostgreSQL 拒绝。按账号整批删除流水后无孤立明细，测试事务随后回滚。
- 将隔离库回退到 AddRaidDayTargets，注入缺少收入的历史支出。升级失败后原支出仍在。仅移除该测试数据后重新升级，跨场归属、逐笔金额、打卡集合和余额与升级前一致。

## 复跑

在仓库根目录执行，最后一条命令将端口替换为本机一次性 PostgreSQL 17 实例的实际端口。测试使用仓库既有的测试账号配置并创建随机数据库，回退仅针对测试库。现有 CI 的 raid-catalog 任务会调用相同测试入口。

```powershell
dotnet build server/HabitRaid.Raids.Tests
dotnet ef migrations has-pending-model-changes --project server/HabitRaid.Api --no-build
dotnet run --project server/HabitRaid.Raids.Tests --no-build -- 56491
```
