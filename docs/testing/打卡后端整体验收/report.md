# 打卡后端整体验收与 POC-07（#124）

关联：[Issue #124](https://github.com/CasttiFlorenz/HabitRaid/issues/124)。候选 API SHA：`77eef6c86e78099807dbb65083c15bc0f62ba5d6`；运行时间、项目、脚本摘要、构建及复跑方式统一见 [#121 运行记录](../本人资料与会话验收/report.md)。本项 12 组集成检查和 CheckIns 单元测试通过，脚本及资源清理退出码均为 0。

## 1. 样本与时间安排

A 为旧账号表升级后的测试账号，B 为本轮正式注册并完善资料的新账号。当前打卡、保存方案和撤回均通过真实 HTTP API 执行，完整响应与 SQL 行见 [database-comparison.json](database-comparison.json)。

| 样本 | A 次数打卡 | B 计时打卡 |
| --- | --- | --- |
| 记录 ID | `5d89c9fe-3914-41f4-85d2-f8b2784db2f1` | `eaec8b33-84a9-449a-a049-4658537f8e74` |
| 方法 / 方案版本 | Count / 2 | Timer / 2 |
| 实际值 / 目标 | 12 / 10 pages | 61 / 60 秒 |
| 完成比例 | 1.2 | 1.0166666666666666 |
| 周目标 / 达标天数 | 3 / 1 | 2 / 1 |
| 日期 / 状态 | 2026-12-14 / Valid | 2026-12-14 / Valid |
| 发点 / 提交时余额 / 规则版本 | 1 / 1 / 1 | 1 / 1 / 1 |
| 首次提交时间（UTC） | 08:28:02.860561 | 08:28:05.900005 |

计时先验证未达标返回 422，再在隔离库将该计时器的服务端时间戳调整为已运行约 61 秒。历史周样本先经正式 API 提交，随后只将该真实记录、其 Credit 流水及习惯/方案生效时间移至上周；不克隆记录或入账。当前周另存新目标，比较两个周期。

打卡沿用 UTC 日期、周一开周规则，B 的资料时区不改变周期。上述时间调整为测试夹具。

## 2. 字段核验与场景结果

| 对象 | 与同账号 SQL 核对的内容 |
| --- | --- |
| 打卡及旧方案 | 全部响应字段：身份、版本、日期与时间、状态、方法、实际/目标值、单位、计时器、比例、周快照、发点、提交时余额、规则版本、可见性，以及旧方案完整配置和生效时间 |
| 周进度 | 周边界、UTC 时区、适用方案版本、目标、有效不同日期数、达标及今日状态 |
| 历史及流水分页 | 页大小 2，遍历全部页及空页；按时间和 UUID 倒序核对内容、页码、总数及 hasMore |
| 流水与余额 | 每条记录恰有一笔 Credit；仅撤回记录有一笔等额、同规则版本 Debit；当前余额等于表内值及 Credit 减 Debit 总额 |

| 场景 | 实测结果 |
| --- | --- |
| 两账号、两类方案配置 | 周目标读回正确，初始进度及余额为 0 |
| 无凭据、伪造凭据、他人习惯 | 401 / 404，数据不变 |
| 次数 9/10、计时未满目标 | 422，无打卡、流水、余额或计时器部分写入 |
| 次数串行提交、原请求重放、同日新请求、原请求改数值 | 201 / 200 / 409 / 409，仅一条有效记录及一笔 Credit |
| 计时相同请求并发 | 201 / 200，同一结果，计时器 Completed，仅记账一次 |
| 次数不同请求并发 | 201 / 409 `daily_check_in_exists`，仅记账一次 |
| 次数方案改为计时，每周目标改为 4 | 旧版本 2 详情不变；新请求用旧版本为 409 `plan_version_conflict`；本周按新版本 3 统计 |
| 历史周目标 1、当前周目标 4 | 上周 1/1 达标，本周 0/4，各用对应方案 |
| 次数和计时 Credit 故障 | 500，完整回滚；移除故障后原 requestId 重试 201 |
| 撤回 Debit 故障 | 500，完整回滚，周进度仍为 1 |
| 并发及串行重复撤回 | 均 200，仅一笔 Debit；余额 4→3，该习惯周进度 1→0 |
| 撤回后的历史与原提交重放 | 详情为 Withdrawn，旧方案保留；原提交重放保持最初快照，不重复发点 |
| 最终隔离与只读核验 | 他人详情、习惯筛选、周进度为 404；传入 accountId 不换身份；读取前后财务行不变 |

提交响应的 `week` 和 `actionPointBalance` 是历史快照；实时进度与余额分别读取 `weekly-progress` 和 `action-points/balance`。

## 3. POC-07 前后统计

按账号汇总所有测试习惯，包含旧方案、历史周和故障重试样本；有效记录不包括 Withdrawn。

| 检查点 | 账号 | 总记录 | 有效记录 | Credit 笔数 | Debit 笔数 | 余额 |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| 初始 | A | 0 | 0 | 0 | 0 | 0 |
| 初始 | B | 0 | 0 | 0 | 0 | 0 |
| 次数串行重试后 | A | 1 | 1 | 1 | 0 | 1 |
| 计时并发重放后 | B | 1 | 1 | 1 | 0 | 1 |
| 次数不同请求并发后 | A | 2 | 2 | 2 | 0 | 2 |
| 次数故障恢复后，含历史样本 | A | 4 | 4 | 4 | 0 | 4 |
| 计时故障恢复后 | B | 2 | 2 | 2 | 0 | 2 |
| 撤回前 | A | 4 | 4 | 4 | 0 | 4 |
| 重复撤回后 | A | 4 | 3 | 4 | 1 | 3 |

三个并发场景均记录 `gateReached=true`：次数与计时在 `DailyCheckIns` 插入时、撤回在 Debit 插入时，通过 sequence 标记第一事务到达临界区并 `pg_sleep(3)`，确认其持锁后启动第二请求。

撤回原次数记录后，详情保留方案 2、10 pages、每周 3 天；当前方案为版本 3、计时、每周 4 天，实时查询为 0/4、todayAchieved=false。A 最终余额 3，B 为 2，均与各自流水总额匹配。

## 4. 故障注入、首次异常与复测

复跑 `python scripts/test-backend-acceptance.py` 即执行全部故障注入。脚本 `fail_ledger` 在指定测试账号的流水插入前抛出 PostgreSQL 异常，核心 SQL 为：

```sql
CREATE FUNCTION acceptance_fail() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW."AccountId" = '<account-id>'::uuid AND NEW."Direction" = 'Credit' THEN
    RAISE EXCEPTION 'Intentional acceptance ledger failure';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER acceptance_fail BEFORE INSERT ON "ActionPointLedgerEntries"
FOR EACH ROW EXECUTE FUNCTION acceptance_fail();
```

实际账号和对象名由脚本生成，撤回条件改为 `Debit`。每次 500 后，完整比较该账号的 `DailyCheckIns / ActionPointLedgerEntries / ActionPointAccounts / CheckInTimers`，确认前后相等；在 `finally` 删除触发器和函数，再重试原请求。

| 故障 | 数据库与查询观测 | 去故障后的复测 |
| --- | --- | --- |
| 次数 Credit | 无新增记录、流水或余额，周进度 0 | 原 requestId 返回 201，一条打卡及一笔 Credit |
| 计时 Credit | 同上，计时器状态、版本和时间戳不变 | 原 requestId 返回 201，计时器 Completed |
| 撤回 Debit | 原记录仍 Valid，无 Debit，余额不变，周进度 1 | 两次并发及一次串行均 200，仅扣减一次 |

原始快照在 `database-comparison.json` 的 `count-credit-rollback / timer-credit-rollback / withdrawal-debit-rollback`；恢复结果在对应 `*-retest / *-recovery`。

前两轮停在 #121 的刷新断言，尚未进入本项，原因及修正见 [首次异常记录](../本人资料与会话验收/report.md#4-首次异常与复测)。修正后的首轮完整 POC-07 全部通过；三次注入的 500 均为预期失败，恢复重试成功，未发现需修改后端的产品缺陷。

## 5. CI 结果

原提交 `fece596` 的 [CI](https://github.com/CasttiFlorenz/HabitRaid/actions/runs/49247974983) 全部通过。后续运行从 `backend-acceptance` 的 `backend-acceptance-results` artifact 核对候选 SHA、结果 JSON、分 Issue 证据及容器日志。
