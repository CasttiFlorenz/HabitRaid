# 经验与物品发放验收（#230、#231）

使用 #229 的奖励清单以及 #226 已有的奖励来源记录，将经验交现有升级服务入账，将头像框和勋章登记至个人库存。整个操作由 #234 的结算事务统一提交。

## 调用

```csharp
var rewards = RaidRewardRules.Calculate(settlement, run.Rules);
await using var transaction = await db.Database.BeginTransactionAsync(ct);
foreach (var reward in rewards)
{
    var experience = await grants.GrantExperienceAsync(run.Id, reward, experienceRuleVersion, ct);
    var item = await grants.GrantItemAsync(run.Id, reward, ct);
    // experience 与 item 是本人报告可复用的发放数据。
}
await transaction.CommitAsync(ct);
```

结算编排按账号编号稳定处理。经验规则版本由调用方为本轮入账选定，已登记的奖励复用原数据。迁移新增的经验前值及等级快照全部可为空，以兼容升级前的旧流水。

## 双人验收

v1 正贡献胜利成员各得 10 XP 和 leaf。

| 初始及操作 | 甲 | 乙 |
| --- | --- | --- |
| 初始库存 | 已有 leaf、tide，佩戴 tide | 无物品 |
| 发奖事务成功 | XP 增加 10，等级到 2，原库存及佩戴保持 | XP 由 0 到 10、等级由 1 到 2，新增 leaf |
| 甲后来获得 20 XP | 当前经验再增加 20；旧场报告仍为原 10 XP 及等级前后值 | 未改变 |
| 同场重试 | 不新增经验来源、库存或奖励记录 | 同样不重复发奖 |

此外在回滚测试中，使用测试奖励清单向乙发放 10 XP 与 first 勋章，事务内可见两项，回滚后两者均不存在，经验、库存与来源恢复原值。未参战账号库存不变。历史快照字段在升级前已有经验记录上为 null。

`GrantExperienceAsync` 返回 `Amount`、`ExperienceBefore`、`ExperienceAfter`、`LevelBefore`、`LevelAfter`，`GrantItemAsync` 返回 `Id`、`Category`（avatarFrame 或 medal）、`Name`、`Resource`。私人报告由 #237 接入；当前本人资料通过 `GET /api/v1/auth/me` 返回最新等级和正在佩戴的头像框，#232 补充全部已获得物品的查询。

## 复跑

```powershell
dotnet build server/HabitRaid.Raids.Tests
dotnet run --project server/HabitRaid.Raids.Tests --no-build -- --unit
dotnet run --project server/HabitRaid.Raids.Tests --no-build -- 55233
dotnet ef migrations has-pending-model-changes --project server/HabitRaid.Api --no-build
```

数据库测试使用专用 PostgreSQL 实例，账号 postgres、密码 disposable，具备建库权限。本地 .NET 10 构建零警告、零错误，PostgreSQL 16 空库和旧库升级完整回归通过，EF 无待生成迁移。测试代码位于 `server/HabitRaid.Raids.Tests/SettlementOutputTests.cs`。
