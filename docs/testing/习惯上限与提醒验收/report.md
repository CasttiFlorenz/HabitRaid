# 活跃习惯上限与提醒设置后端验收（#118）

范围：完成 [Issue #118](https://github.com/CasttiFlorenz/HabitRaid/issues/118) 的后端部分，基于主线 `ec43a24` 构建当前工作区源码。接口及 Android 对接规则统一见 [API 契约](../../standards/API.md#f03-活跃习惯上限与提醒设置118-后端)，迁移见 [数据库规约](../../standards/DATABASE.md#习惯提醒118)。

## 1. 运行结果

2026-12-14 20:23:12–20:24:43（Asia/Shanghai），随机项目 `habitraid-limit-test-c0133e86`：新增 14 组 PostgreSQL/HTTP 检查全部通过，脚本及资源清理退出码均为 0。

| 场景 | 实测结果 |
| --- | --- |
| 空库及已有习惯升级 | ID、名称和原配置保留；提醒默认关闭、时间 null |
| 摘要及提醒权限 | 无凭据或伪造凭据 401；他人习惯 404；查询参数不能换账号 |
| 20 / 21 个活跃习惯 | 第 20 个成功，第 21 个 409 active_habit_limit_reached；未留下额外方案 |
| 满额下重试 | 原创建请求仍返回原习惯；修改原请求名称为 409 habit_request_conflict；恢复已活跃习惯成功 |
| 归档、恢复及名额释放 | 归档后 20→19；新建或恢复可用该名额；满额恢复拒绝且原状态不变 |
| 并发创建 / 并发恢复 | 最后一个名额分别只成功一次：201/409、200/409，最终均为 20 |
| 创建与恢复混合并发 | 两种先后顺序均只允许第一项成功，最终 20 |
| 双账号隔离 | A 满额时 B 仍能创建，数量分别为 20、1；原列表仍仅 id/name |
| 提醒校验及数据库约束 | enabled 必填；错误类型、缺少启用时间、24:00、7:30、非法分钟、换行和非 ASCII 数字均 400，无部分更新；数据库拒绝非法时间和启用但无时间 |
| 重建 API、退出及重新登录 | 23:59 启用设置可读回；旧会话退出后 401，新会话读回相同设置 |
| 关闭及切换时间 | 00:00、23:59 正常；关闭时可保留或清空时间；方案、打卡、Agent 任务及周进度不变 |
| 归档及恢复提醒 | 归档原子关闭并保留 08:30；归档期间启用 409 habit_inactive；恢复仍关闭 |
| 开启与归档交错 | 两种顺序最终均关闭，归档先发生时后续开启被拒 |
| 删除 | 无历史习惯删除后提醒 404，没有遗留方案 |

并发检查使用独立库触发器和 sequence，确认第一事务持有账号锁且到达写入点后延迟 3 秒，再发起竞争请求。每次由 SQL 实际计数核对摘要，而非仅比较 HTTP 状态。触发器随后删除。

习惯与打卡单元测试通过；原 #115 的 12 组集成检查及其调用的创建、计时、撤回和事务回归通过。数据模型脚本的空库、旧账号库、旧习惯库、遗留日程库升级均通过，旧数据比较排除新增列后不变，并单独验证新默认值。EF 无待迁移变更，故意删除列可检测到漂移。

## 2. 复跑与 CI

标准入口需要 Python 3、Docker Compose 及 .NET 10（单元测试）：

```sh
dotnet run --project server/HabitRaid.Habits.Tests
python scripts/test-habit-limits-reminders.py
```

[集成脚本](../../../scripts/test-habit-limits-reminders.py)默认使用仓库 Dockerfile，自动创建 PostgreSQL 17 数据库、密钥卷和随机回环端口，结束清理容器及卷。只使用合成账号，在测试库直接写验证码，不发送邮件。

本机使用缓存 .NET 10 SDK 容器发布当前源码并构建 `habitraid-limits-verified:local`，实际运行：

```sh
python scripts/test-habit-limits-reminders.py --api-image habitraid-limits-verified:local
python scripts/test-habit-management.py --api-image habitraid-limits-verified:local
```

本地模型回归使用同一镜像、EF 10.0.9 生成的模型及旧版 SQL，执行原数据模型脚本全部断言；CI 使用标准构建和原脚本。[ci.yml](../../../.github/workflows/ci.yml) 新增 `habit-limits-reminders`，上传运行时生成的 `artifacts/habit-limits-reminders/results.json`、数据库核对结果和容器日志。远端结果以本分支最新提交的 Checks 为准。

本轮验证提醒配置及关闭状态的后端持久化；Android 的通知权限、调度、取消和应用重开后的恢复由 Android 部分验收。

## 3. CI 兼容性修复与复测

首次 CI 的 [API integration](https://github.com/CasttiFlorenz/HabitRaid/actions/runs/49287187034/job/151644865999) 在 Agent 测试的 SQLite 建表阶段失败：`SQLite Error 1: near "~": syntax error`。提醒约束使用 PostgreSQL 正则语法，原配置未区分数据库提供程序。现与既有资料约束一致，仅在 PostgreSQL 模型注册该约束；生产约束、迁移及模型快照保持不变。

修复后 API CI 使用的 Habits、CheckIns、Identity、Agent 四套单元测试全部通过，EF 无待迁移变更。2026-12-14 21:21:51–21:23:43（Asia/Shanghai），项目 `habitraid-limit-test-6b33a7b7` 重跑本项 14 组集成检查全部通过，数据库约束校验仍有效，资源清理退出码 0。
