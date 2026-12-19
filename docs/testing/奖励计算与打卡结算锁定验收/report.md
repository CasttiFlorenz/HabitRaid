# 奖励计算与打卡结算锁定验收（#229、#233）

基线为 `f50b7fa`，复用 #228 保存的胜负、最终生命与逐人贡献，奖励参数取开战时保存的规则。

## #229 规则算例

| 结束原因 | 冻结名单 | 贡献 | 最终生命 | 经验 | 物品 | 未获奖原因 |
| --- | --- | --- | --- | --- | --- | --- |
| 胜利（Victory） | 甲 | 1 | 0 | 10 | leaf | null |
| 胜利（Victory） | 乙 | 0 | 16 | 0 | null | no_contribution |
| 团灭（Wipe） | 甲、乙 | 任意 | 0 | 0 | null | raid_wipe |
| 超时（Timeout） | 甲、乙 | 任意 | 任意 | 0 | null | raid_timeout |

v1 配置为 `VictoryExperience = 10`、`VictoryItemId = "leaf"`。先判断胜负，再检查冻结贡献是否大于零。甲和乙均有正贡献时各得 10 XP、leaf，倒地者留存已有贡献。规则测试另传入 v2 的 15 XP、tide，旧场保留 v1 输出。重复计算结果及顺序保持一致，计算过程无账户读写。

```csharp
var rewards = RaidRewardRules.Calculate(settlement, run.Rules);
```

`settlement` 为 #228 保存的冻结结果，`run.Rules` 为该场开战快照。#230、#231 使用这份清单分别发经验和物品。原设计考虑队长及贡献倍率，当前配置仅包含胜利经验和物品，因此首版采用正贡献统一资格。

## #233 事务调用

在结算编排（#234）领取场次之后、提交完成标记之前，在同一 `DbContext` 和数据库事务中调用。以下示例假设 `runId` 为已冻结的场次，`completedAt` 为结算完成时间。

```csharp
await using var transaction = await db.Database.BeginTransactionAsync(ct);
var marked = await checkIns.LockForSettlementAsync(runId, completedAt, ct);
// 在该事务内完成结算的其他写入与阶段更新。
await transaction.CommitAsync(ct);
```

使用真实打卡服务在一次性 PostgreSQL 中取得两条各 1 点收入，再由副本行动用掉最早的一点并冻结胜利结果。另一位成员也有打卡作为隔离对照。测试代码 `RaidSettlementIncomeTests.cs` 记录下列状态。

| 场景 | 已使用打卡 A | 未使用打卡 B | 余额 / 本人流水 |
| --- | --- | --- | --- |
| 副本扣点后、结算前 | Valid，未锁定，撤回返回前置已消费错误 | Valid，未锁定 | 1 / 3 |
| 结算事务加锁后故障回滚 | SettledAtUtc 恢复 null | 仍未锁定 | 1 / 3 |
| 成功结算且撤回并发等待 | 锁定为首次 UTC 时间，撤回返回 `409 check_in_already_settled` | 仍未锁定 | 1 / 3 |
| 用更晚时间重试结算 | 仍为首次时间 | 仍未锁定 | 1 / 3 |
| 撤回 B | Valid、已锁定 | Withdrawn | 0 / 4 |

已锁定的 A 保留原收入，副本支出与分摊不变。第二个数据库连接持有真实撤回请求，测试通过 PostgreSQL `pg_blocking_pids` 核对它正在等待结算事务。另验证活动场次拒绝提前锁定，以及数据库状态已经无效时拒绝写入。奖励和结算锁定不需要迁移。

## 复跑

```powershell
dotnet build server/HabitRaid.Raids.Tests
dotnet run --project server/HabitRaid.Raids.Tests --no-build -- --unit
dotnet run --project server/HabitRaid.Raids.Tests --no-build -- 55233
dotnet ef migrations has-pending-model-changes --project server/HabitRaid.Api --no-build
```

数据库测试实例需要专用于测试，账号 postgres、密码 disposable、建库权限。本地使用 .NET 10 和 WSL 的一次性 PostgreSQL 16，完整构建为 0 警告、0 错误，规则单测通过，空库和旧库升级两套事务回归均通过。EF 未发现待生成的迁移。实际发奖编排依赖 #230、#231 和 #234。
