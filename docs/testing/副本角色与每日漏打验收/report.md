# 副本角色、每日漏打与等级计算验收

2026-12-15，基线 `5e07c03`。Windows、.NET SDK 10.0.202、EF 10.0.9、PostgreSQL 17.12。使用独立的本机测试实例，分别跑空库和已有数据升级。Docker Desktop 启动超时，本次直接执行数据库测试程序，未运行 Docker HTTP 场景或 Android 联调。

## #160 等级计算

调用方按规则版本取门槛。#161 入账和 #162 查询可以共用以下计算，调用本身不改余额或资料。

```csharp
var curve = await db.ReadThresholdsAsync(1, ct);
var progress = LevelProgress.Calculate(35, curve);
```

v1 门槛为 0、10、30、60、100。下表为 [LevelProgressTests](../../../server/HabitRaid.Raids.Tests/LevelProgressTests.cs) 通过的对照值。Required 是本级到下级的完整跨度。满级保留超过门槛的经验，Required 为空，界面应隐藏升级提示。

| 累计经验 | 等级 | 本级已积累 | 本级升级总需求 | 满级 |
| ---: | ---: | ---: | ---: | --- |
| 9 | 1 | 9 | 10 | 否 |
| 10 | 2 | 0 | 20 | 否 |
| 35 | 3 | 5 | 30 | 否 |
| 99 | 4 | 39 | 40 | 否 |
| 100 | 5 | 0 | 空 | 是 |

另测自定义曲线、长整型上限、负经验、空配置、非零起点、重复门槛、缺级和混用版本。全部通过。

## #184 场内角色

[RaidCharacterTests](../../../server/HabitRaid.Raids.Tests/RaidCharacterTests.cs) 使用并发开战得到的真实场次。两名一级玩家各有 16 HP、6 攻击和 4 防御。四级成长为 22、9、5。同一账号在第二场倒地时，第一场仍有 16 HP。非参战者读取队伍返回空数组，查询本人返回空值。

| PostgreSQL 检查 | 实测 |
| --- | --- |
| 场次内重复角色 | 23505 |
| 角色不属于参战名单 | 23503 |
| 生命越界、零血存活、有血倒地、超额救援、修改已发布成长配置 | 各返回 23514 |
| 隔离库回退至 AddRaidSettlements 后重新升级 | 两场共补齐三条角色记录，现有二级玩家初始 18 HP，已删除账号仍有角色 |

## #179 北京时间漏打

[RaidAttendanceTests](../../../server/HabitRaid.Raids.Tests/RaidAttendanceTests.cs) 用可控时钟和真实数据库执行提交、重放、计时、撤回、修改方案、归档、恢复及删除。首日按开战时刻，后续按当天 00:00 冻结有效的正式方案及该版周目标。周一为一周起点。只按有效打卡的不同业务日期计数。已打优先于周达标豁免。

| 场景 | 实测 |
| --- | --- |
| 12 月 13 日周日 09:00 开战 | 8 项应打。1 项当日已打且周达标，余下 7 项中 2 项豁免，实际漏打 5 项 |
| 周日 23:59:59 撤回，周一 00:00 及 01:00 再撤回不同记录 | 第一笔不计入周日，后两笔仍计入周日。周一重查和首次延迟重建的逐项结果都与截止前一致 |
| 计时未完成、提交重试 | 计时仍属漏打，重试只算一天 |
| 开战后周目标从 1 改为 7，归档一项、删除一项 | 周日仍按原清单，周一 6 项应打、无周豁免，使用新版目标 7 |
| 周一恢复一项 | 周二清单有 7 项，提醒保持关闭 |
| 另一账号查明细 | 拒绝访问。其本人无清单时漏打为 0 |

## 复跑

在仓库根目录执行。数据库参数为本机一次性 PostgreSQL 17 的监听端口，测试程序沿用仓库测试账号配置，需具备建库能力。每次创建随机测试库，最后的迁移回退只在测试库中执行。

```powershell
dotnet build server/HabitRaid.Raids.Tests
dotnet run --project server/HabitRaid.Raids.Tests --no-build -- --unit
dotnet run --project server/HabitRaid.Raids.Tests --no-build -- 56489
dotnet ef migrations has-pending-model-changes --project server/HabitRaid.Api --no-build
```

上述检查通过，EF 无待生成变更。已有打卡日界、开战并发、真实入账、结算恢复及守护者数值演算通过。场内动作、实际夜袭扣血和经验入账由后续功能接入。
