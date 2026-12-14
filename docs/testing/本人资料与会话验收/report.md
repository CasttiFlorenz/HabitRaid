# HabitRaid 本人资料与会话验收记录

关联：[Issue #121](https://github.com/CasttiFlorenz/HabitRaid/issues/121)。

## 1. 候选版本与结论

候选 API SHA：`77eef6c86e78099807dbb65083c15bc0f62ba5d6`，与 #124 使用同一次构建和同一轮测试。本次仅添加验收脚本、CI 和文档，API、数据库模型及生产依赖未修改。

2026-12-14 16:27:39–16:28:53（Asia/Shanghai）在本机手动启动自动化验收：#121 的 5 组、#124 的 12 组检查全部通过；脚本和测试资源清理退出码均为 0。账号注册/会话单元测试也通过。运行摘要见 [results.json](results.json)，脱敏响应和 SQL 比对见 [database-comparison.json](database-comparison.json)。这是后端 HTTP/PostgreSQL 实测记录，未进行手机界面点测。

## 2. 账号与数据来源

- A：在最初只有 `Id / Email / PasswordHash` 的账号表中插入虚构账号，记录原迁移 `20261130000100_CreateAccounts`，然后让候选 API 启动并执行全部后续迁移。保留原 UUID、邮箱和可登录密码；没有资料、进度、物品记录。
- B：升级后通过正式注册、登录和 `PUT /auth/me` 创建资料齐全的新测试账号。昵称为随机 `NewRiver…`、头像 `avatar_river`、时区 `Asia/Shanghai`。隔离数据库为其写入等级 7、经验 310、潮汐与新叶头像框、第一次打卡与七日坚持勋章，装备潮汐头像框。物品授予尚无本次适用 API，使用显式 SQL 夹具。

两账号只使用虚构邮箱与测试密码，验证码直接写入测试库，不调用邮件服务。报告将邮箱统一替换为 `<redacted>@example.test`，不保存访问令牌、刷新令牌或密码哈希。原始安全样本中的随机账号 UUID 可用于关联各项证据。

## 3. 字段映射、空值与兼容

每次读取均与当前账号的数据库记录和固定展示目录逐字段、逐集合比较，响应字段集合也必须完全一致。

| 响应字段 | 数据来源 / 转换 | A 实测 | B 实测 |
| --- | --- | --- | --- |
| `id`、`email` | `Accounts.Id / Email`，保留原有字段 | 原 UUID / 邮箱保持不变 | 与注册响应一致 |
| `nickname` | `Accounts.Nickname` | `null` | `NewRiver…` |
| `avatar` | `Accounts.Avatar` | `null` | `avatar_river` |
| `timeZone` | `Accounts.TimeZone` | 迁移缺省 `UTC` | `Asia/Shanghai` |
| `level` | `UserProgresses.Level`；无行时为 1 | 1，无进度行 | 7 |
| `avatarFrame` | `EquippedFrameId` 映射 `id/name/resource`；未装备为基础框 | `default / 基础头像框 / frame_default` | `tide / 潮汐 / frame_tide` |
| `medals` | 本人 `UserItems` 的勋章，按物品 ID 排序 | 空数组 `[]` | `first`、`streak`，含名称与资源键 |

未装备的新叶头像框不会混入勋章或替代已装备框。经验只用于夹具，不属于本人资料响应。注册响应仍恰好为 `id/email`。旧账号没有资料行时正常返回完整缺省字段，不返回缺失属性。

## 4. 场景与实际结果

| 场景 | 实测结果 |
| --- | --- |
| 旧库升级后登录并读取 A | 200；原身份、空值及默认装饰全部匹配 |
| 注册、完善资料并读取 B | 201 / 204 / 200；字段与物品归属匹配 |
| 两账号交叉传入 `?id=<另一账号>` | 各自仍只返回本人资料 |
| 无令牌、伪造令牌 | 401，受保护接口无正文 |
| 非法昵称、头像、时区 | 400，分别为 `invalid_nickname`、`invalid_avatar`、`invalid_time_zone`；无部分更新 |
| A、B 分别刷新会话 | 200；轮换刷新令牌，固定会话截止时间不变，资料身份不变 |
| 相同旧刷新令牌与相同请求 ID 重试 | 200；取回相同替换刷新令牌；重新签发的访问令牌仍能读取本人资料 |
| 旧刷新令牌改用其他请求 ID | 401 `invalid_refresh_token` |
| A、B 分别退出 | 204；立即无活跃会话；原登录、首次刷新、刷新重试取得的访问令牌全部 401 |
| 退出后使用原或新刷新令牌，包括原请求 ID 重放 | 401 `invalid_refresh_token`，无法从重试缓存恢复会话 |
| A 退出时读取 B；各账号重新登录 | B 不受影响；重新登录后 200，资料保持一致 |

## 5. 首次异常与复测

首次运行项目 `habitraid-acceptance-068332c9` 在 16:25:27–16:25:39 通过前 4 组后，因测试要求刷新重试返回完全相同的 JSON 而失败。第二轮缩小了断言范围，但仍错误要求访问令牌相同。两轮摘要见 [initial-runs.json](initial-runs.json)，测试资源均已清理。

核对 `IdentityEndpoints.IssueTokens` 后确认：每次成功刷新都重新签发访问令牌；幂等保证的是替换刷新令牌和会话归属，访问截止时间按本次签发时间计算。修正测试为检查刷新令牌、令牌类型及会话截止时间稳定，验证新访问凭据的本人身份，并在退出后逐一验证失效。最终项目 `habitraid-acceptance-9a7a93cb` 全部通过。此次异常属于验收断言问题，未修改后端行为。

## 6. 复跑与 CI

测试入口：[test-backend-acceptance.py](../../../scripts/test-backend-acceptance.py)。需要 Python 3、Docker 和 Compose：

```sh
python scripts/test-backend-acceptance.py
```

脚本默认按 `deploy/Dockerfile` 构建当前候选 API，使用随机项目、PostgreSQL 17 独立数据卷和随机回环端口，结束执行 `down -v --remove-orphans`。生成 `artifacts/backend-acceptance/results.json`、两份 `issue-*-evidence.json` 和 `compose.log`。每轮结果记录候选 SHA 与验收脚本 SHA-256。

本机主机只有 .NET 9，实际用缓存的 .NET 10 SDK 容器发布候选源码，以发布输出构建本地镜像后执行：

```sh
python scripts/test-backend-acceptance.py --api-image habitraid-acceptance-verified:local
```

镜像参数仅替换构建方式，数据库、迁移、HTTP 和 SQL 检查仍完整执行。账号单元测试执行 `dotnet run --project server/HabitRaid.Identity.Tests -p:NuGetAudit=false`（在 .NET 10 SDK 容器内）。本地构建临时文件位于忽略的 `artifacts/`。

[ci.yml](../../../.github/workflows/ci.yml) 新增 `backend-acceptance`，执行标准命令并始终上传 `backend-acceptance-results` artifact。远端 CI 尚待推送触发，本记录只报告已完成的本地结果。无需预置真实账号或服务凭据。
