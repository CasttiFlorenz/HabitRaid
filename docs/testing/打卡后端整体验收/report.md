# HabitRaid 打卡后端整体验收记录

关联：[Issue #124](https://github.com/CasttiFlorenz/HabitRaid/issues/124)，POC-07；前置 #101、#102、#103、#104、#123 已在候选主线中。

## 1. 候选与实测结论

候选 API SHA：`77eef6c86e78099807dbb65083c15bc0f62ba5d6`，与 #121 共用同一次构建、两账号和隔离数据库。测试脚本 SHA-256、随机 Compose 项目和 UTC 时间见 [results.json](results.json)。

2026-12-14 16:27:39–16:28:53（Asia/Shanghai），本机手动启动验收，#124 的 12 组整体验收全部通过；连同 #121 共 17 组，退出码 0，资源清理退出码 0。CheckIns 单元测试（次数、日历、计时、周统计、跨周和跨年）通过。测试未修改 API、模型或迁移。手机界面不在本次后端实测范围。

样本、前后统计、故障注入和复测详见 [POC-07.md](POC-07.md)；完整 API/SQL 证据见 [database-comparison.json](database-comparison.json)。

## 2. 数据与时间安排

A 为从最初账号表升级的虚构旧账号，B 为本轮通过注册 API 创建、补齐资料的新账号，来源见 [#121 记录](../本人资料与会话验收/report.md)。两账号各有独立的访问凭据，读写均使用实际 HTTP API。

- A 次数方案：目标 10 pages、每周 3 天，提交 12 pages。
- B 计时方案：目标 60 秒、每周 2 天，先验证未达标不能写入，再将该测试计时器的服务端时间戳调整为已运行 61 秒左右，通过正式提交 API 记录成功。
- 旧版本：A 的次数打卡成功后，通过保存方案 API 将该习惯改为计时、每周 4 天；历史详情仍对应原版本 2、次数目标 10、每周 3 天。
- 历史周：另一个 A 习惯先通过正式 API 保存目标 1 天并完成一次打卡；只在隔离库把该真实记录及其 Credit 流水时间调整为上一周一，把习惯/方案生效时间提前。没有克隆额外记录或入账。当前周再保存目标 4 天，验证旧周 1/1、本周 0/4。

测试沿用现有 UTC 日期、周一开周规则。B 资料时区为 Asia/Shanghai，但打卡周期契约仍为 UTC。历史时间及计时器时间调整属于测试夹具，不宣称等待一整周或真实计时 60 秒。

## 3. 字段核验与通过项

对每条记录读取详情，并遍历历史和流水的全部分页（页大小 2，含空页），与同账号 SQL 结果按提交时间及 UUID 倒序逐字段比较。

| 对象 | 独立核验内容 |
| --- | --- |
| 打卡与历史详情 | ID、习惯 ID、方案版本、UTC 日期/提交时间、状态、方法、实际值、目标值、单位、计时器 ID、完成比例、周快照、发点、提交时余额、规则版本、可见性 |
| 旧方案 | 方案 ID、习惯 ID、版本、方法、周目标、次数/时长目标、单位、生效时间 |
| 周进度 | 周一起点、右开周末、UTC 时区、适用方案版本与目标、有效不同日期数、达标与今日状态 |
| 流水 | ID、打卡 ID、方向、数额、规则版本、原因、入账时间；每记录恰有一笔 Credit，撤回记录恰有一笔 Debit |
| 当前余额 | API 等于余额表，且等于该账号全部 Credit 减 Debit |
| 分页 | 完整字段、排序、items、page、pageSize、totalCount、hasMore，无漏项及重复 |

| 场景 | 实测结果 |
| --- | --- |
| 两账号、次数与计时周目标 | 配置成功，初始进度和余额均为 0 |
| 无凭据/伪造凭据/他人习惯 | 401 / 404，未写数据 |
| 次数 9/10、未满 60 秒计时 | 422，打卡、流水、余额、计时器均无意外变化 |
| 次数串行提交、原请求重试、同日新请求、原请求改数值 | 201 / 200 / 409 / 409；一条有效记录和一笔 Credit |
| 计时相同请求并发提交 | 201 / 200，同一响应；计时器完成，一条有效记录和一笔 Credit |
| 次数两个不同请求并发提交 | 201 / 409 `daily_check_in_exists`；最多一条有效记录和一笔 Credit |
| 方案从次数改为计时 | 旧详情完全保持；新鲜请求提交旧版本为 409 `plan_version_conflict`；本周读回新目标 4 |
| 上周/本周及旧目标 | 上周旧方案 1/1 达标，本周新方案 0/4，互不混入 |
| 次数/计时 Credit 写入失败 | 500；打卡、流水、余额、计时器前后相同；去故障后用同一请求 ID 重试为 201 |
| 撤回 Debit 写入失败 | 500；状态、余额和流水全部回滚，周进度仍为 1 |
| 并发和串行重复撤回 | 均 200，只新增一笔 Debit；当前余额 4→3，原习惯进度 1→0 |
| 撤回后历史与原提交重放 | 历史为 Withdrawn、旧方案不变；原提交重放仍返回最初提交快照，不重复发点 |
| 双账号最终核对和只读检查 | 各账号只读本人；外部传入 accountId 无法换身份；读前后所有财务行不变 |

原提交中的 `week` 和 `actionPointBalance` 是提交时快照。撤回后实时统计使用 `weekly-progress` 和 `action-points/balance`，历史快照保持原值是预期行为。详情状态更新为 Withdrawn，原 Credit 保留，通过 Debit 冲销。

## 4. 首次异常与故障复测

前两轮在 #121 的刷新重试断言处停止，尚未进入 #124；原因与修正见 [#121 首次异常记录](../本人资料与会话验收/report.md#5-首次异常与复测)。修正后，首次进入 #124 的完整一轮 12 组全部通过，没有发现需要修改后端的产品异常。

本轮故意注入三次 PostgreSQL 流水插入异常：次数 Credit、计时 Credit、撤回 Debit，均观测到 500。每次比较完整 `DailyCheckIns / ActionPointLedgerEntries / ActionPointAccounts / CheckInTimers` 前后数据，确认无部分写入。移除触发器后，两个提交用原 requestId 成功，撤回重试成功；逐项样本与最终统计见 POC-07。

## 5. 复跑命令与 CI

入口：[test-backend-acceptance.py](../../../scripts/test-backend-acceptance.py)，复用已有 PostgreSQL 测试基础设施和 #103 的字段映射断言：

```sh
python scripts/test-backend-acceptance.py
```

脚本按当前源码构建 API，在随机独立 Compose 项目和 PostgreSQL 17 数据卷运行，随机绑定回环端口。无真实邮件、业务账号或生产数据。结束时输出 `artifacts/backend-acceptance/` 的结果、分 Issue 证据及容器日志，然后清理容器和卷。

本机用 .NET 10 SDK 容器发布本候选 API，再以发布输出构建本地镜像，实测命令为：

```sh
python scripts/test-backend-acceptance.py --api-image habitraid-acceptance-verified:local
dotnet run --project server/HabitRaid.CheckIns.Tests -p:NuGetAudit=false
```

第二条在 .NET 10 SDK 容器中执行。`--api-image` 仅提供候选构建产物，不跳过数据库、迁移或测试步骤；CI 使用不带参数的标准构建。生产 Dockerfile 及依赖版本未改。

[ci.yml](../../../.github/workflows/ci.yml) 新增 `backend-acceptance`，无论成功失败均上传 `backend-acceptance-results`。远端 CI 待推送触发，当前结论是本地实测通过。已有 CheckIns 单元测试继续由 API CI 任务执行。
