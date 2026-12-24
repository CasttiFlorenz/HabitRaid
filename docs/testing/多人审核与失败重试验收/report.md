# HabitRaid 多人审核与失败重试验收记录

关联任务：[#357：复现多人并发审核与失败重试](https://github.com/CasttiFlorenz/HabitRaid/issues/357)。

## 1. 测试目的与环境

验证多人审核、同日多笔和回执丢失重试时，周进度、有效打卡、余额与流水一致；同时回归普通计时计数。

| 项目 | 信息 |
| --- | --- |
| 测试人员 | 于恩熙（GitHub：StellarX12） |
| 执行时间 | 2026-12-24 14:51:01–14:52:07（Asia/Shanghai） |
| 源码基线 | `f6cb594e91d165849abd2cd0c52fd4c94b2250d9` |
| API 镜像 | `habitraid-review357:f6cb594` |
| 环境 | Windows、Python 3.12.7、Docker Engine 29.4.1、Compose v5.1.3、.NET 10 API、PostgreSQL 17 |
| 隔离项目 | `habitraid-review357-1eb7500a6e` |
| 实测结果 | 18 组检查，31 个 API/SQL 检查点，34 条写请求结果 |
| 资源清理退出码 | 0 |

## 2. 测试准备

A、B、C 均为一次性 `example.test` 账号，通过注册、邀请码加入同队；A 提交，B、C 审核。互审周目标为 10 次。不同场景按需建立新习惯，行动点全部由真实通过或达标产生，不直接修改余额。

复用 `test-challenge-reviews.py` 的图片上传，`test-squad-invitations.py` 的注册、入队与认证请求，`test-data-model.py` 的隔离数据库和动态端口，以及 `test-raid-preparation.py` 的并发屏障。

故障触发器仅作用于本次测试库。普通计时沿用 `test-checkins.py` 的测试行时间夹具，不修改主机或共享服务时间。

## 3. 测试过程与实际结果

### TC-01 提交与全部拒绝

**操作步骤：** A 提交给 B、C；B 先拒绝，C 再拒绝，最后重放 B 的决定。

**预期结果：** 待审和全拒均不增加进度、余额及流水；一人拒绝时另一人仍能决定，全拒后结果不可改写。

**实际结果：** 提交返回 Pending、奖励 0；B 拒绝后仍为 Pending，C 拒绝后为 Rejected。周进度、A 余额、流水条数和有效打卡数全程为 0。重放 B 的决定后，结果仍为 Rejected，完整快照不变。

**判定：通过。**

### TC-02 先拒绝后通过

**操作步骤：** A 重新提交；B 拒绝后，由 C 通过。

**预期结果：** B 拒绝不产生收入；C 首次通过新增 1 次周进度、1 条有效打卡和 1 点收入。

**实际结果：** B 拒绝后四项指标不变；C 通过后，周进度为 1/10，A 余额由 0 增至 1，新增一条有效打卡和一条 1 点 Credit 流水。

**判定：通过。**

### TC-03 双人同时通过与终态重放

**操作步骤：** 为新习惯提交证据，B、C 经 Barrier 同时通过；随后重放两个决定并提交相反决定。

**预期结果：** 并发响应的奖励分别为 0、1，仅新增一条有效打卡和流水；后续请求不改变审核票或入账记录。

**实际结果：** 两个响应均为 Approved，奖励分别为 0 和 1。该习惯周进度由 0 增至 1，A 余额 1→2，总流水 1→2，该习惯有效打卡仅新增 1 条。后续重放和相反决定均保持审核票、打卡、余额及流水的完整快照不变。

**判定：通过。**

### TC-04 同一习惯同日第二笔通过

**操作步骤：** 同一天为 TC-03 的习惯再提交一笔证据，由 B 通过。

**预期结果：** 待审不发点；通过后周次数从 1 增至 2，余额和流水不增加。

**实际结果：** 第二笔待审不改变四项指标；通过后周进度由 1/10 增至 2/10，有效打卡数由 1 增至 2。A 余额保持 2，总流水保持 2 条，实际奖励为 0。

**判定：通过。**

### TC-05 提交及审核回执丢失后重放

**操作步骤：** 提交和审核分别在收到成功 HTTP 响应头后关闭连接，不读取正文；核对服务端已提交后使用相同请求重试。

**预期结果：** 提交重试复用原记录；审核重试不再次计进度或发点。此场景模拟回执丢失，不代替设备断网实测。

**实际结果：** 未读取提交正文即断开连接后，服务端已有一条 Pending 记录；同一 requestId 重试返回原记录，完整快照不变。审核正文未读取时，服务端已新增一条有效打卡和一笔收入；原决定重试奖励为 0，再重试提交可读回 Approved。该习惯周进度为 1/10，A 余额 2→3、总流水 2→3，重放后均不再变化。

**判定：通过。**

### TC-06 写流水失败的完整回滚与重试

**操作步骤：** 在测试库安装仅针对 A 的流水写入故障触发器，审批返回 500；核对序列探针和前后快照，移除触发器后重试并重放。

**预期结果：** 探针确认已到达流水写入；审核票、提交状态、打卡、余额和流水完整回滚，重试仅入账一次。

**实际结果：** 注入失败时返回 HTTP 500，序列探针确认执行到流水插入。回滚后提交仍待审，审核票、打卡、余额和流水与请求前快照完全一致；A 余额仍为 3，总流水仍为 3 条。移除触发器后原决定重试成功，周进度为 1/10，A 余额 3→4、总流水 3→4，仅新增一条有效打卡。再次重放奖励为 0，完整快照不变。

**判定：通过。**

### TC-07 普通计数回归

**操作步骤：** 创建目标为 2 次的普通计数习惯；分别提交两次增量，重放未达标和完成请求，再发起同日新请求。

**预期结果：** 第一次仅保存进度，第二次达标才产生打卡和收入；原请求重放无副作用，同日新请求被拒绝。

**实际结果：** 第一次增量返回 InProgress、奖励 0，重放返回相同回执，不产生有效打卡。第二次达到 2 次目标，周达标天数为 1、奖励 1，A 余额 4→5、总流水 4→5，仅新增一条 Count 打卡。完成请求重放返回原回执；同日新请求返回 409，数据不变。

**判定：通过。**

### TC-08 普通计时回归

**操作步骤：** 创建 60 秒计时习惯；启动并重放，提前提交，再调整测试行的累计时间后提交完成并重放。

**预期结果：** 提前提交返回 422 且不发点；完成后计时器为 Completed，只生成一次打卡和收入，重放不重复入账。

**实际结果：** 启动请求重放复用原计时器，提前提交返回 422，不产生收入。测试行累计达到 60 秒后，提交返回 Timer 打卡、奖励 1，计时器为 Completed；周达标天数为 1，A 余额 5→6、总流水 5→6。完成请求重放返回相同回执，完整快照不变。

**判定：通过。**

## 4. 提交、进度与流水对照

| 阶段 | 周进度 | A 余额 | 流水条数 | 有效打卡数 |
| --- | --- | --- | --- | --- |
| all-reject-before-submit | 0 | 0 | 0 | 0 |
| all-reject-pending | 0 | 0 | 0 | 0 |
| all-reject-one-vote | 0 | 0 | 0 | 0 |
| all-reject-after | 0 | 0 | 0 | 0 |
| all-reject-replay | 0 | 0 | 0 | 0 |
| reject-approve-before | 0 | 0 | 0 | 0 |
| reject-approve-middle | 0 | 0 | 0 | 0 |
| reject-approve-after | 1 | 1 | 1 | 1 |
| concurrent-before | 0 | 1 | 1 | 0 |
| concurrent-after | 1 | 2 | 2 | 1 |
| concurrent-terminal-replay | 1 | 2 | 2 | 1 |
| same-day-second-before-submit | 1 | 2 | 2 | 1 |
| same-day-second-pending | 1 | 2 | 2 | 1 |
| same-day-second-after | 2 | 2 | 2 | 2 |
| lost-submission-before | 0 | 2 | 2 | 0 |
| lost-submission-committed | 0 | 2 | 2 | 0 |
| lost-submission-replayed | 0 | 2 | 2 | 0 |
| lost-approval-committed | 1 | 3 | 3 | 1 |
| lost-approval-replayed | 1 | 3 | 3 | 1 |
| ledger-fault-before | 0 | 3 | 3 | 0 |
| ledger-fault-rollback | 0 | 3 | 3 | 0 |
| ledger-fault-retried | 1 | 4 | 4 | 1 |
| ledger-fault-retry-replay | 1 | 4 | 4 | 1 |
| count-before | 0 | 4 | 4 | 0 |
| count-partial | 0 | 4 | 4 | 0 |
| count-completed | 1 | 5 | 5 | 1 |
| count-completion-replay | 1 | 5 | 5 | 1 |
| timer-before | 0 | 5 | 5 | 0 |
| timer-running | 0 | 5 | 5 | 0 |
| timer-completed | 1 | 6 | 6 | 1 |
| timer-completion-replay | 1 | 6 | 6 | 1 |

每个检查点均核对：公开余额及流水与 SQL 一致，余额等于流水净额；审核人 B/C 的余额和流水始终为零；每条有效打卡逐笔对应其应得收入。互审次数另与 Approved 提交逐笔比对，普通计时计数按达标日期去重。

原始请求、HTTP 状态、回执和数据库数据见 [results.json](results.json)。沿用 #221 的 `state-deltas-v1`：保留 initialState、逐阶段 transitions 和 finalState，按记录编号索引，变化中的 `$remove` 表示移除。可从初始状态及变化记录逐步还原全部检查点；cases 列出检查名，comparisons 保留预期与实测增量。

## 5. 复跑与验收结论

在仓库根目录执行：

```powershell
python scripts/test-review-concurrency.py
```

如复用当前源码构建的本地镜像：

```powershell
docker build -f deploy/Dockerfile -t habitraid-review357:local .
python scripts/test-review-concurrency.py --api-image habitraid-review357:local
```

[专项脚本](../../../scripts/test-review-concurrency.py)默认创建独立 Compose 项目，完成后清理容器和卷。运行结果为 `artifacts/review-concurrency/results.json` 和脱敏容器日志；失败时另保留构建诊断。CI 的 `review-concurrency` 任务执行同一入口，始终上传 `review-concurrency-357` 产物。

**验收结论：通过。**

设计依据为 [CHANGELOG F13](../../../CHANGELOG.md#f13-图文打卡与队友审核)、[互审接口契约](../../standards/CHALLENGE_REVIEWS.md)及打卡方式与证据用例图 SRS6-4。无生产规则、接口或迁移变更。回执丢失通过关闭未读正文的连接复现；设备网络录像、跨周隐私和跨功能端到端验收不计入本报告。
