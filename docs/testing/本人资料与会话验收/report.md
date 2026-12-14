# 本人资料与会话验收（#121）

关联：[Issue #121](https://github.com/CasttiFlorenz/HabitRaid/issues/121)。与 [#124](../打卡后端整体验收/report.md) 共用候选构建、两账号和一次隔离 PostgreSQL 17 运行。

## 1. 运行摘要

| 项目 | 实测记录 |
| --- | --- |
| 候选 API SHA | `77eef6c86e78099807dbb65083c15bc0f62ba5d6` |
| 验收脚本 SHA-256 | `398ed961e2f2f273fac8bbb93bc9c2a1ab8c3c43e7dbe98942030b6245364feb` |
| 本地时间（Asia/Shanghai） | 2026-12-14 16:27:39–16:28:53 |
| Compose 项目 | `habitraid-acceptance-9a7a93cb` |
| 集成结果 | #121：5 组通过；#124：12 组通过 |
| 单元结果 | Identity、CheckIns 通过 |
| 脚本 / 清理退出码 | 0 / 0 |

脱敏响应及逐字段 SQL 对比保存在 [database-comparison.json](database-comparison.json)。本记录为后端 HTTP/PostgreSQL 实测，手机界面未点测。

## 2. 账号与字段映射

A 在原始仅有 `Id / Email / PasswordHash` 的账号表中创建，迁移历史为 `20261130000100_CreateAccounts`；候选 API 启动后执行后续迁移，保留原身份和可登录密码。B 在升级后通过正式注册、登录及 `PUT /auth/me` 完善资料。两账号均为虚构数据，验证码直接写入测试库；邮箱已脱敏，凭据与密码哈希不进入证据文件。

B 的进度及物品通过隔离库 SQL 授予：等级 7、经验 310，持有潮汐及新叶头像框、第一次打卡及七日坚持勋章，装备潮汐框。

| 响应字段 | 来源与规则 | A 实测 | B 实测 |
| --- | --- | --- | --- |
| `id / email` | `Accounts.Id / Email`，保留兼容字段 | 原身份不变 | 与注册响应一致 |
| `nickname` | `Accounts.Nickname` | `null` | 随机 `NewRiver…` |
| `avatar` | `Accounts.Avatar` | `null` | `avatar_river` |
| `timeZone` | `Accounts.TimeZone` | 默认 `UTC` | `Asia/Shanghai` |
| `level` | `UserProgresses.Level`，无行时为 1 | 1，无进度行 | 7 |
| `avatarFrame` | 装备 ID 映射 `id/name/resource` | `default / 基础头像框 / frame_default` | `tide / 潮汐 / frame_tide` |
| `medals` | 本人物品中的勋章，按 ID 排序 | `[]` | `first`、`streak`，名称与资源键一致 |

每次读取检查完整字段集合；未装备头像框不混入勋章，经验不属于响应。注册响应仍恰好为 `id/email`。

## 3. 场景与结果

| 场景 | 实测结果 |
| --- | --- |
| 旧库升级、注册及完善资料 | A 登录读取 200，默认字段匹配；B 注册 201、更新 204、读取 200 |
| 传入另一账号 `?id=…` | 两账号仍只读本人 |
| 无凭据或伪造凭据 | 401，受保护接口无正文 |
| 非法昵称、头像、时区 | 400：`invalid_nickname / invalid_avatar / invalid_time_zone`；资料无部分更新 |
| 两账号分别刷新及相同请求重试 | 200；替换刷新令牌、会话截止时间稳定，重新签发的访问令牌读取本人 |
| 旧刷新令牌换请求 ID | 401 `invalid_refresh_token` |
| 两账号分别退出 | 204；活跃会话归零，登录、刷新及重试产生的访问凭据全部 401 |
| 退出后刷新，包括原请求 ID 重放 | 原、新刷新令牌均 401 `invalid_refresh_token` |
| A 退出时读取 B；各账号重新登录 | B 不受影响；重新登录 200，资料不变 |

## 4. 首次异常与复测

| 轮次 / Compose 项目 | 本地时间 | 结果 |
| --- | --- | --- |
| 首轮 `habitraid-acceptance-068332c9` | 16:25:27–16:25:39 | 前 4 组通过；误要求刷新重试的整个 JSON 相同，断言失败 |
| 第二轮 `habitraid-acceptance-bbbdeb1f` | 16:26:50–16:27:02 | 前 4 组通过；仍误要求访问令牌相同，断言失败 |
| 最终 `habitraid-acceptance-9a7a93cb` | 16:27:39–16:28:53 | 修正后全部通过 |

前两轮错误均为 `Same refresh retry changed credentials`，清理退出码均为 0，尚未进入 #124。核对 `IdentityEndpoints.IssueTokens` 后，将断言改为检查刷新令牌、令牌类型与会话截止时间稳定，并验证每枚访问凭据的身份及退出失效。访问令牌每次重新签发属于现有契约，无后端行为变更。

## 5. 复跑与 CI

入口：[test-backend-acceptance.py](../../../scripts/test-backend-acceptance.py)。需要 Python 3、Docker 和 Compose，标准命令同时执行两项验收：

```sh
python scripts/test-backend-acceptance.py
```

脚本按 `deploy/Dockerfile` 构建候选 API，自行创建随机 Compose 项目、独立数据库卷和随机回环端口，结束执行 `down -v --remove-orphans`。输出位于忽略的 `artifacts/backend-acceptance/`：运行摘要 `results.json`、两份 `issue-*-evidence.json` 及 `compose.log`，无需手工创建测试库。

本机以缓存 .NET 10 SDK 容器发布候选源码并构建临时镜像，实际执行：

```sh
python scripts/test-backend-acceptance.py --api-image habitraid-acceptance-verified:local
```

镜像参数只替换 API 构建方式。Identity 和 CheckIns 单元测试分别在同一 SDK 容器中执行 `dotnet run --project server/HabitRaid.Identity.Tests -p:NuGetAudit=false` 与 `dotnet run --project server/HabitRaid.CheckIns.Tests -p:NuGetAudit=false`。

[CI 配置](../../../.github/workflows/ci.yml) 的 `backend-acceptance` 使用标准命令，始终上传 `backend-acceptance-results` artifact。原提交 `fece596` 的 [CI 运行](https://github.com/CasttiFlorenz/HabitRaid/actions/runs/49247974983) 全部通过；本次文档合并后以新提交的 Checks 为准。
