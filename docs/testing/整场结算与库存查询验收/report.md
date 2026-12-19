# 整场结算与本人库存查询验收（#232、#234）

## 服务端结算

#228 统一保存击败、团灭和超时的冻结结果。正常结束后的 Pending 任务和服务重启后遗留的 Pending、Processing、Failed 任务由同一个 `RaidSettlementService.ProcessAsync(runId, ct)` 处理。该操作使用同一个 DbContext 和数据库事务，按以下顺序写入。

1. 以 `FOR UPDATE SKIP LOCKED` 领取唯一未完成结算行，按冻结名单计算奖励并锁定参战者账号。
2. 调用 #233 锁定实际参与消费的打卡。
3. 调用 #230、#231 记录经验、原等级变化及物品来源，调用 #227 建立逐人待投递通知。
4. 写入 Completed 和完成时间后提交。失败回滚上述所有写入，另将未完成任务标为 Failed。

无需人工调用 HTTP 写入入口。服务启动后立刻恢复未完成结算，每 5 秒扫描一次。若出现数据库写入异常，排除故障后等待恢复扫描或重新启动服务。该流程仅入队通知，实际投递由 #235 负责。报告读取使用 #237 的接口及既有奖励来源。

## 事务验收

两名参战者各完成两次打卡收入，然后分别花费 1 点完成最后两次攻击。甲原有并佩戴 tide，乙无物品。胜利后两人均有正贡献。

| 阶段 | 经验来源 | 奖励记录 | 待通知 | 实际消费的打卡锁定 |
| --- | ---: | ---: | ---: | ---: |
| Pending | 0 | 0 | 0 | 0 |
| 通知写入故障，Failed | 0 | 0 | 0 | 0 |
| 两个新进程同时恢复，Completed | 2 | 4 | 2 | 2 |
| 重复尝试结算 | 2 | 4 | 2 | 2 |

失败时完全回滚账户及库存更新，完成时间为空。恢复后两人各得 10 XP、等级 2、leaf。每人未使用的另一条打卡仍无结算时间。甲已佩戴的潮汐保留。

## HTTP 验收（#232）

通过真实注册、登录和本人查询验证空库存、旧库存及已佩戴物品。两场胜利中的重复新叶奖励合并为一件库存物品，包含两条场次来源。服务端按登录人隔离物品，改换账号参数及无凭据均不能读取他人库存。

HTTP 脚本通过隔离数据库制造冻结胜利结果及暂时的通知写入故障，结算由真实部署的后台服务自动完成。实际最后一击、扣点、结算行及新进程恢复由 C# 回归测试覆盖。请求及脱敏响应示例见[API 契约](../../standards/API.md#本人已获得的装饰物品232)。

## 复跑

```powershell
dotnet build server/HabitRaid.Raids.Tests
dotnet run --project server/HabitRaid.Raids.Tests --no-build -- 55233
dotnet ef migrations has-pending-model-changes --project server/HabitRaid.Api --no-build
python scripts/test-raid-settlement.py
python scripts/test-raid-preparation.py
```

数据库事务测试使用专用 PostgreSQL 实例，账号 postgres、密码 disposable，具备建库权限。HTTP 脚本使用隔离的 Compose 项目。本地通过 WSL 的一次性 PostgreSQL 16 和真实 API 执行相同验收函数，.NET 10 构建零警告、零错误，EF 无模型漂移，空库和旧库升级完整事务回归通过。库存与结算 HTTP 专项和既有 30 组开战战斗 HTTP 回归也全部通过，后者使用真实 API 进程重启。
