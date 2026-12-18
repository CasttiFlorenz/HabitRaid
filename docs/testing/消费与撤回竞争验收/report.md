# 消费与撤回竞争验收记录

关联任务：[Issue #177：回归消费与撤回竞争](https://github.com/CasttiFlorenz/HabitRaid/issues/177)

## 1. 测试目的与环境

验证行动消费与打卡撤回竞争时账目守恒，以及重复行动和扣点中途失败后的重试不会重复扣点或冲销。

2026-12-18，在独立 PostgreSQL 17 和 .NET SDK 10 容器中执行，源码基线为 `93529f7`，测试分支为 `test/177-spend-withdrawal-race`。三项专项回归通过。测试容器和网络已清理，现有账号、小队和行动点保持不变。

复用现有 RaidActionPostgresTests 的队伍、场次和真实 SubmitAsync 打卡造数方法。每个场景使用新账号，两次达标各赚 1 点，再通过 WithdrawAsync 撤回第一条，得到余额仅 1 点的前置状态；未直接改余额。固定测试时钟为 2026-12-14，确保场次处于有效期。

通过生产 CheckInService 与 RaidActionStore 调用服务，使用独立 DbContext 和真实数据库事务，不新增业务接口或修改规则。

## 2. 测试过程与实际结果

### TC-01 最后 1 点消费与撤回竞争

**操作步骤：** 两个任务经 Barrier 同步启动；一方通过行动存储及扣点服务消费 1 点，另一方撤回剩余有效打卡。竞争完成后分别重试行动和撤回。

**预期结果：** 最后 1 点只由一方使用，余额等于流水净额且非负；重试不重复扣点或冲销。

**实际结果：** 本次撤回先完成，返回成功，原打卡变为 Withdrawn；行动返回余额不足，未留下行动、消费流水或收入分摊。最终余额和净额均为 0。再次撤回返回相同结果，行动重试仍不成功，持久化记录保持一致。测试也接受消费先完成的合法结果，并核对另一方返回 check_in_already_spent。

**判定：通过。**

### TC-02 同一行动并发及顺序重放

**操作步骤：** 两个独立连接同时使用相同 requestId 提交行动，随后再顺序重放同一请求。

**预期结果：** 只保存一个行动、一笔消费和一份收入分摊，重复请求返回同一行动编号。

**实际结果：** 两个并发请求返回同一行动编号，后续重放也返回该编号。余额从 1 变为 0，流水净额为 0，消费和分摊均只增加一次。原打卡保持 Valid。

**判定：通过。**

### TC-03 扣点中途失败与重试

**操作步骤：** 在 DebitRaidAsync 已写消费流水、分摊收入并更新余额之后，在行动存储的同一事务内抛出测试异常。核对回滚结果，再用相同 requestId 重试并重放。

**预期结果：** 失败后余额、流水、打卡、分摊、行动及场次状态全部恢复；重试只扣一次。

**实际结果：** 回滚后的快照与操作前完全相同，余额和净额均为 1，原打卡 Valid，无残留消费、分摊或行动。相同请求重试成功后余额和净额均为 0，保存一笔消费、一份分摊和一个行动。再次重放不产生变化。

**判定：通过。**

## 3. 请求编号与结果对照

消费按 requestId 去重；撤回按原打卡编号定位。下列 UUID 为独立测试记录编号，不含登录凭据。

| 场景 | 行动请求编号 | 结果 |
| --- | --- | --- |
| 最后 1 点竞争 | `51e58383-2a70-4d9d-965c-ecd624735727` | 撤回成功，消费余额不足；最终余额 0 |
| 重复行动 | `adcf5a2b-9027-4ebe-894c-845ece61adc7` | 并发和顺序重放均返回 `77557dd4-2802-4f4c-a9fc-ccb9c8b833d5`；只扣一次 |
| 失败重试 | `20b03921-96a1-4068-9e68-e5765686ce35` | 失败完整回滚；重试后行动 `a89afd60-5ce6-47cc-9eeb-62d7b0110598`，只扣一次 |

| 场景 | 阶段 | 原打卡状态 | 流水净额 | 最终余额 | 行动数 | 收入分摊数 |
| --- | --- | --- | --- | --- | --- | --- |
| last-point-race | before | Valid | 1 | 1 | 0 | 0 |
| last-point-race | after-race | Withdrawn | 0 | 0 | 0 | 0 |
| last-point-race | after-retries | Withdrawn | 0 | 0 | 0 | 0 |
| duplicate-action | before | Valid | 1 | 1 | 0 | 0 |
| duplicate-action | after-concurrent-replay | Valid | 0 | 0 | 1 | 1 |
| duplicate-action | after-replay | Valid | 0 | 0 | 1 | 1 |
| failure-retry | before | Valid | 1 | 1 | 0 | 0 |
| failure-retry | after-rollback | Valid | 1 | 1 | 0 | 0 |
| failure-retry | after-successful-retry | Valid | 0 | 0 | 1 | 1 |
| failure-retry | after-replay | Valid | 0 | 0 | 1 | 1 |

每个快照均断言余额等于流水净额且非负，同时核对消费金额等于收入分摊金额、行动关联的扣点流水有效。完整的打卡编号、流水编号、行动编号及前后快照见 [results.json](results.json)。断言失败时，程序输出最近的请求、账号、打卡及流水记录编号和快照，并以非零状态退出。

## 4. 复跑

在仓库根目录执行，需 Docker Desktop、Python，以及 PostgreSQL 17 和 .NET SDK 10 镜像：

```powershell
python scripts/test-spend-withdrawal.py
```

[运行脚本](../../../scripts/test-spend-withdrawal.py)创建独立临时容器和网络，只运行上述三项专项测试。结果保存到 `artifacts/spend-withdrawal/results.json`，执行日志保存到同目录的 `execution.log`；结束后清理临时数据库和网络。

集成代码见 [SpendWithdrawalRegression.cs](../../../server/HabitRaid.Raids.Tests/SpendWithdrawalRegression.cs)。[本次运行日志](execution.log)记录三项通过结果及请求编号。

## 5. 验收结论

**通过。** 并发结束后余额等于流水净额且非负；同一行动重放、失败重试及撤回重试均未多扣或重复冲销。消费事务中途异常完整回滚，重试可以正常完成。

沿用 SRS 图 7-3 打卡与行动点，无业务规则、生产接口或数据库迁移变更。
