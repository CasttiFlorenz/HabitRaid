# 午夜风险试算（F09-14）

`RaidRiskService.MineAsync(runId, viewerId, shield, ct)` 返回本场当前业务日的本人风险。`EvaluateDateAsync` 可对场次内已结束的业务日使用同一算法，截止之后的打卡与撤回不会改写其结果。试算基于已锁定的场次伤害参数和当天应打目标，按每次查询时的有效打卡重新计算，无写入、无扣血。如午夜等于截止时间或更晚，则没有此夜袭，返回空。

护盾由调用者提供为本人本夜有效护盾值，护盾的储存、消费和实际生命变更属于午夜结算。队友无法使用其他成员账号查看其风险，战况查询应传入登录账号。队伍战报使用 `RaidNightStore.TeamAsync` 的公共字段。

## 个人明细样例

| 项目 | 已达周天数 | 周目标 | 当日打卡 | 漏打 |
| --- | ---: | ---: | --- | --- |
| 习惯 A | 2 | 3 | 是 | 否 |
| 习惯 B | 5 | 5 | 否 | 否 |
| 习惯 C | 2 | 7 | 否 | 是 |

1 项漏打，基础伤害 2，护盾 1，预计伤害 1。补齐 C 当日打卡后漏打 0、基础伤害 0、预计伤害 0。当周已达标的 B 单独豁免，不影响 C。

## 伤害与匿名化队伍结果样例

按场次参数 2/20、无护盾、每人初始生命 16 计算，甲乙丙分别预计漏打 3/5/7 项，伤害 6/10/14。若丙两项豁免，则该成员伤害为 10。下面是队伍公共战报的示例，使用匿名成员名，不公开习惯名称、清单或周目标。

| 成员 | 伤害 | 原生命 | 结算后生命 |
| --- | ---: | ---: | ---: |
| 甲 | 6 | 16 | 10 |
| 乙 | 10 | 16 | 6 |
| 丙 | 14 | 16 | 2 |

基础伤害 = min(20, 2 × 漏打数)，预计伤害 = max(0, 基础伤害 − 护盾)。实际扣血由后续结算负责限制生命最低为 0。

## 本地验收与复跑

2026-12-18 使用 .NET 10、PostgreSQL 17 及临时 Compose 项目。测试入口沿用 CI 的 raid-catalog 和 raid-preparation 作业。

- `dotnet run --project server/HabitRaid.Raids.Tests -- --unit` 运行 RaidPreparationRulesTests 与 RaidRiskTests 的人数、确认、等级、费用、上限和护盾边界。
- `dotnet run --project server/HabitRaid.Raids.Tests -- <测试端口>` 使用独立 PostgreSQL，用户 postgres、密码 disposable。RaidOpeningTests 验证零余额开战预览及真实启动后甲乙读回同一场次。RaidRiskTests 在护盾 3 下核对三人预计扣血 3、7、11，甲打卡前为 5。跨周、撤回截止、非参战者隔离和试算不落库均通过。
- `python scripts/test-raid-preparation.py` 运行带身份 HTTP 回归。本地通过 `--api-image habitraid-readiness:local` 使用本次发布的 API。覆盖无身份、队外账号、缺确认、成员离队或重入、启动后入口隔离。启动 HTTP 由 #192 提供，本次 HTTP 测试直接在隔离库准备已开战场次，实际启动另由上述事务测试覆盖。

[脱敏请求与三份响应](../../standards/RAID_PREPARATION.md#查询开战条件191)。
