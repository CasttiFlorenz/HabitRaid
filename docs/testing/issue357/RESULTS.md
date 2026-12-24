# #357 本地实测记录

- 日期：2026-12-24；独立三账号、PostgreSQL 17 与 .NET 10 API 容器。
- Docker Engine 29.4.1、Compose v5.1.3、Python 3.12.7。
- API 镜像：`habitraid-review357:f6cb594`；源码版本见下表。
- 命令：`python scripts/test-review-concurrency.py --api-image habitraid-review357:f6cb594`。
- 最终运行：2026-12-24T06:51:01.741252+00:00 至 2026-12-24T06:52:07.963199+00:00。
- 连续两轮均为 18 组通过；下表取最终版脚本的一轮结果。
- 最终运行留存 31 个 API/SQL 检查点、34 条写请求结果，临时容器和卷清理退出码为 0。
- HTTP/数据库测试已本地实跑，远程 GitHub Actions 尚未运行。

## 实测增量表

Status: passed; API source: `f6cb594e91d165849abd2cd0c52fd4c94b2250d9`.

Columns: weekly progress / account balance / ledger entries / valid check-ins.

| Case | Before | After | Expected delta | Actual delta | Result |
| --- | --- | --- | --- | --- | --- |
| submission-does-not-credit | [0, 0, 0, 0] | [0, 0, 0, 0] | [0, 0, 0, 0] | [0, 0, 0, 0] | passed |
| first-reject-keeps-pending | [0, 0, 0, 0] | [0, 0, 0, 0] | [0, 0, 0, 0] | [0, 0, 0, 0] | passed |
| all-reject-no-progress-balance-ledger | [0, 0, 0, 0] | [0, 0, 0, 0] | [0, 0, 0, 0] | [0, 0, 0, 0] | passed |
| reject-before-approve-no-credit | [0, 0, 0, 0] | [0, 0, 0, 0] | [0, 0, 0, 0] | [0, 0, 0, 0] | passed |
| reject-then-approve | [0, 0, 0, 0] | [1, 1, 1, 1] | [1, 1, 1, 1] | [1, 1, 1, 1] | passed |
| concurrent-approvals-single-checkin-credit | [0, 1, 1, 0] | [1, 2, 2, 1] | [1, 1, 1, 1] | [1, 1, 1, 1] | passed |
| terminal-and-conflicting-vote-replay | [1, 2, 2, 1] | [1, 2, 2, 1] | [0, 0, 0, 0] | [0, 0, 0, 0] | passed |
| same-day-pending-no-credit | [1, 2, 2, 1] | [1, 2, 2, 1] | [0, 0, 0, 0] | [0, 0, 0, 0] | passed |
| same-day-second-progress-without-credit | [1, 2, 2, 1] | [2, 2, 2, 2] | [1, 0, 0, 1] | [1, 0, 0, 1] | passed |
| lost-submission-receipt-reuses-row | [0, 2, 2, 0] | [0, 2, 2, 0] | [0, 0, 0, 0] | [0, 0, 0, 0] | passed |
| lost-approval-receipt-single-posting | [0, 2, 2, 0] | [1, 3, 3, 1] | [1, 1, 1, 1] | [1, 1, 1, 1] | passed |
| ledger-failure-full-rollback | [0, 3, 3, 0] | [0, 3, 3, 0] | [0, 0, 0, 0] | [0, 0, 0, 0] | passed |
| ledger-failure-retry-single-posting | [0, 3, 3, 0] | [1, 4, 4, 1] | [1, 1, 1, 1] | [1, 1, 1, 1] | passed |
| count-partial-and-replay-no-credit | [0, 4, 4, 0] | [0, 4, 4, 0] | [0, 0, 0, 0] | [0, 0, 0, 0] | passed |
| legacy-count-completion | [0, 4, 4, 0] | [1, 5, 5, 1] | [1, 1, 1, 1] | [1, 1, 1, 1] | passed |
| timer-start-and-premature-submit-no-credit | [0, 5, 5, 0] | [0, 5, 5, 0] | [0, 0, 0, 0] | [0, 0, 0, 0] | passed |
| legacy-timer-completion | [0, 5, 5, 0] | [1, 6, 6, 1] | [1, 1, 1, 1] | [1, 1, 1, 1] | passed |
| legacy-timer-replay | [1, 6, 6, 1] | [1, 6, 6, 1] | [0, 0, 0, 0] | [0, 0, 0, 0] | passed |

完整脱敏快照、写请求追踪及故障日志保存在本地 `artifacts/review-concurrency/`；CI 运行时上传同名产物。
各表项均比较预期与实测增量，流水条数及余额同时与 SQL 和公开查询接口对照。审核人 B/C 全程零余额、零流水。
回执丢失通过关闭未读正文的 HTTP 连接复现；不包含设备网络录像。跨周隐私与跨功能端到端验收不属于本次结果。
