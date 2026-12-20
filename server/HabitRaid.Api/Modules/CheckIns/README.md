# CheckIns

## 历史记录

不再提供撤回打卡的 HTTP 路由。保留旧版历史记录及已产生的冲销流水，周进度只统计有效记录。

## 副本结算打卡锁定（#233）

结算编排（#234）在同一个数据库事务中领取 #228 已冻结的场次，调用 `CheckInService.LockForSettlementAsync(runId, settledAt, ct)`。服务根据副本支出的收入分摊记录找出实际用过的打卡，按 ID 顺序锁定这些行，刷新并核实 Valid 状态，再给首次锁定的记录写入 UTC 时间。返回本次新增标记数量。已有结算时间保持原值，事务回滚自动撤销此次标记。

调用方必须持有结算事务，在同一事务内完成其余发奖及阶段更新。调用示例及双连接验收见[奖励计算与打卡结算锁定验收](../../../../docs/testing/奖励计算与打卡结算锁定验收/report.md)。

## 每日打卡、周进度和行动点

新客户端每次传 `increment: true` 和 `count: 1`，首次 201，重放 200。在本人和习惯锁内按请求编号保存快照，未满目标时仅写入 CountIncrements，返回 InProgress 和零收入。达标才写入 DailyCheckIns 和 Credit 流水，并关闭本轮累计。累计按北京时间日期和方案版本隔离。读取 `GET /api/v1/check-ins/today` 可批量获得活跃习惯的当日计数或计时进度。详情与历史返回提交时的 habitName，旧记录使用习惯名称回退。

### 兼容整次提交和计时

接口使用 `/api/v1/habits/{habitId}` 前缀，需要本人会话。先通过正式打卡方案接口保存计数或计时任务，再用生效的 `version` 提交。

| 方法与路径 | 请求 | 成功响应 |
| --- | --- | --- |
| `POST /check-ins` | `requestId`、`planVersion`，计数时只需传 `count`，计时时只传 `timerId` | 首次记为 `201`，重放为 `200`，两者都返回原提交结果 |
| `POST /check-in-timers` | `requestId`、`planVersion` | `201` 开始计时，同一请求返回已有会话 |
| `GET /check-in-timers` | 无 | `200` 查询生效方案的未完成计时会话 |
| `PATCH /check-in-timers/{timerId}` | `action` 为 `pause` 或 `resume`，并传当前 `stateVersion` | `200` 返回新状态及递增后的版本 |

计数按单次提交的整数数量判断，范围为 1–100,000。省略 `unit` 或传 null 时按对应方案记录原单位，重试以已存打卡记录为准。旧客户端显式提供的单位去除首尾空白后须与原值区分大小写匹配。返回的 `completionRatio` 等于实际值除以目标值，例如 12 相对于 10 为 1.2。计数不足，或计时的有效秒数不足，返回 `422 check_in_target_not_met`，带回 `actualValue`、`targetValue` 和 `completionRatio`。此时没有打卡记录或行动点变更，计时会话可继续。

服务端计算时间，暂停区间不累计。一个习惯至多有一个可用计时会话，方案换版后可为新版本重新开始。当前规则在 25 小时后关闭会话，累计运行时间最多为 24 小时，留出提交全天目标的窗口。跨午夜的会话按提交时的北京日期计入。计时完成以提交打卡为准，和有效记录、入账一起提交。

每日最多记一次有效达标。按北京时间（UTC+08:00）统计，每周一零点开始新的一周。提交结果包括 `checkInDate`、`submittedAtUtc`、`planVersion`、`method`、`actualValue`、`targetValue`、`completionRatio`、`week { start, endExclusive, targetDays, achievedDays, targetMet }`、`pointsAwarded`、`actionPointBalance`、`ruleVersion`。暂行计分规则版本 1 为有效计数或计时各奖励 1 点。成功请求重放保留原周进度和余额快照，避免重新入账。

访问其他账号的习惯或计时会话返回 `404`。同日已达标、新旧方案版本冲突、计时状态版本过旧、或同一请求编号的输入不同均返回 `409`。合法计时转换与新方案修改共用习惯行锁。账号注销清理、数据库余额增加和打卡入账使用事务保护。

仓库根目录运行 `dotnet run --project server/HabitRaid.CheckIns.Tests` 验证周边界、计数和计时状态。使用隔离 Compose 测试凭据启动 API 与 PostgreSQL 后，运行 `python scripts/test-checkins.py` 验证并发提交、归属、重复请求和发点失败回滚。

## 每周达标进度（#123）

`GET /api/v1/habits/{habitId}/weekly-progress?date=YYYY-MM-DD` 返回本周或历史周的起止、目标天数、达标天数、是否达到目标、当前北京日期和今日达标状态。只统计本人当前有效记录的不同日期。当前周用查询时生效方案，历史周用结束前最后方案，当前目标改动不覆盖历史周目标。未配置目标返回 null，新周重新计算。

详细规则见[API 契约](../../../../docs/standards/API.md#f06-每周达标进度123)。执行 `dotnet run --project server/HabitRaid.CheckIns.Tests` 和 `python scripts/test-weekly-progress.py`，后者自动创建和清理 PostgreSQL 测试库并运行现有提交与计时回归。可用 `--api-image <本地编译镜像>` 跳过构建，CI 默认从仓库代码构建。

## 本人打卡详情、历史和行动点查询（#103）

新增 `GET /api/v1/check-ins/{id}`、`GET /api/v1/check-ins`、`GET /api/v1/action-points/balance` 和 `GET /api/v1/action-points/ledger`。详情与历史返回 `{ checkIn, plan }`，方案按记录版本关联；当前余额独立读取，历史保留提交时快照。分页查询用可重复读事务保证单次总数与列表一致，按时间和 UUID 倒序；权限在 SQL 账号过滤中落实。

详细字段、分页与错误约定见[API 契约](../../../../docs/standards/API.md#f06-打卡历史与行动点查询103)。从根目录运行 `python scripts/test-checkin-queries.py`，自动建立并清理隔离 PostgreSQL 与 API，检查真实响应与数据库字段一致性，报告保存在 `artifacts/checkin-queries/`。
