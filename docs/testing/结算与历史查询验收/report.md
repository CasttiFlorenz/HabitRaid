# 结算与历史查询验收（#229、#230、#231、#232、#233、#234、#238）

## 业务规则

采用 SRS 图 7-8 和 Habits 守护者 v1 的冻结奖励配置。在既有 v1 经验奖励为 10、物品为 leaf 的基础上，首版按正贡献判定胜利奖励资格，贡献大小不额外倍率，失败不发胜利奖励。此处采用最小规则以保持不同贡献者有明确可解释的获奖边界，待团队评审扩展更细粒度分配时发布新规则版本。

| 最终结果 | 人物 | 贡献 | 最终生命 | 计算输出 |
| --- | --- | --- | --- | --- |
| 胜利 | 甲 | 12 | 0 | 10 XP，leaf，倒地仍保留贡献 |
| 胜利 | 乙 | 0 | 9 | 0 XP、无物品，no_contribution |
| 团灭 | 甲 | 12 | 0 | 无奖励，raid_wipe |
| 超时 | 甲 | 12 | 9 | 无奖励，raid_timeout |

计算仅读取结束快照和冻结规则，不修改账号。升级 XP 从 0、1 级跨到 10、2 级，原始值随经验入账保存，重放报告不读当前等级代替当时的等级。

## 事务与接口验证

| 场景 | 验收内容 |
| --- | --- |
| 胜利、团灭和到期 | 已接入行动存储的最后一击、夜袭存储的团灭结果及后台到期扫描；截止时间由服务端决定，午夜与截止重合时优先截止。并发到期只能得到一次结算结果。 |
| 注入通知写入错误 | 发奖、库存、打卡锁定、经验及通知全部回滚，结算为 Failed，完成时间为空。 |
| 两个新进程同时恢复 | 只有一个领取，验证 2 条通知、1 笔 XP、2 条奖励来源，重试不重复发放。 |
| 消费与打卡撤回 | 相关打卡完成后应返回 409 check_in_already_settled，未参与且符合条件的打卡仍可以撤回。数据库锁阻止撤回在结算持锁时先行修改。 |
| 已拥有物品 | 一个库存项可引用多个场次，已佩戴潮汐保持原值。 |
| 报告与历史 | 处理中无个人奖励，完成后可重查，旧场跨后续场次保留原经验与等级前后值；时间相同的场次按 UUID 稳定分页。 |
| 账号隔离 | 后加入同队的账号查不到旧报告，原成员退队后继续可见，同队两人的个人奖励各自隔离，未登录返回 401。 |

## 复跑

```powershell
dotnet build server/HabitRaid.Raids.Tests
dotnet run --project server/HabitRaid.Raids.Tests --no-build -- --unit
dotnet run --project server/HabitRaid.Raids.Tests --no-build -- 55229
dotnet ef migrations has-pending-model-changes --project server/HabitRaid.Api --no-build
python scripts/test-raid-settlement.py
```

数据库事务测试使用专用 PostgreSQL 实例，账号 postgres、密码 disposable，需要建库权限。HTTP 脚本默认启动独立 Docker Compose，使用合成注册账号和 SQL 结束快照夹具，后台恢复、鉴权、库存和报告均调用真实 API。最后一击、并发到期和团灭存储入口由独立的 C# PostgreSQL 测试覆盖。Android 战斗入口、救援、夜袭调度及实际通知渠道仍需各自业务任务接入。

本地使用 .NET 10 与一次性 PostgreSQL 16，事务套件在空库和旧库升级后均通过，两个独立恢复进程分别返回 completed 和 already claimed。HTTP 测试验证第二次胜利后经验 20、库存仍为两件、两条场次来源及第一场报告保持相同结果。EF 检查未发现待生成迁移。

接口请求和脱敏响应见[结算与历史 API](../../standards/API.md#f10-结算报告副本历史和本人库存232237238)。
