# 本人等级进度与打卡撤回验收（#162、#173）

本地基线 `146c96e`，.NET 10，WSL 上的一次性 PostgreSQL 16.16。通过真实 API 登录并执行请求，数据库事务测试分别运行于空库和旧库升级后的库。测试数据均为合成账号。

## #162 本人等级进度

```http
GET /api/v1/auth/me
Authorization: Bearer <已脱敏>
```

| 场景 | HTTP | 等级、经验和进度 |
| --- | --- | --- |
| 默认规则下的新账号 | 200 | 1 级，累计 0，本级 0 / 10，距升级 10。默认头像框、空勋章列表。 |
| 验收规则下累计 140 | 200 | 2 级，本级 40 / 150，距升级 110。 |
| 增加 110 后重查 | 200 | 3 级，累计 250，本级 0，满级。门槛差和剩余经验均为 `null`。 |
| 已获 2 级的旧账号在规则调整后以 80 经验查询 | 200 | 保留 2 级，本级 0 / 150，距 3 级还差 170。 |
| 换另一账号并附上原账号 ID | 200 | 只返回已登录账号本人的资料和进度。 |
| 缺少或使用无效凭据 | 401 | 响应体为空。 |

HTTP 测试通过隔离数据库布置经验档位。独立的 PostgreSQL 事务测试用 `ExperienceService.PostAsync` 实际入账 140 和 110，再通过 `ProfileService.ReadAsync` 读回。另验证资料更新请求附带 `level` 或 `experience` 时成长字段保持原值，旧账号的 7 级、头像框及勋章仍可读取。[完整响应示例](../../standards/API.md#本人等级与升级进度162)。

## #173 打卡撤回

```http
POST /api/v1/check-ins/85960aea-2540-4280-9424-c22e0b615f2f/withdraw
Authorization: Bearer <已脱敏>
```

| 情况 | 结果 | 数据库观察 |
| --- | --- | --- |
| 未消费且余额充足，重复撤回 | `200 Withdrawn`，`pointsReversed: 1` | 仅一笔冲销。原打卡标为撤回，余额只减一次。 |
| 已消费但未结算 | `409 check_in_already_spent` | 全额和部分消费均拒绝，打卡、原收入与余额保持原值。 |
| 已结算 | `409 check_in_already_settled` | 即使同一数据库上下文缓存了结算前的打卡，仍按数据库最新状态拒绝。结算标记、有效打卡、流水和余额保持原值。 |
| 未消费但余额不足 | `409 insufficient_action_point_balance` | 余额不足的隔离测试夹具保持原值，未写入冲销。 |
| 撤回与副本扣点争用最后一点 | 仅一方入账 | 扣点先完成时保留有效打卡及一条原收入分摊，撤回返回 `check_in_already_spent`。撤回先完成时副本扣点报告余额不足。最终余额为 0。 |

示例中，已结算的 `409` 响应为 `{"errorCode":"check_in_already_settled","actualValue":null,"targetValue":null,"completionRatio":null}`。消费后拒绝整笔冲销，因为原收入已支撑副本行动。结算标记、原收入及余额都在写入前核对。通过数据库故障注入后，打卡状态、余额与流水一起回滚，解除故障后可再次撤回。

## 复跑

在仓库根目录构建并运行规则和 PostgreSQL 测试。数据库实例应专用于测试，账号 `postgres`、密码 `disposable`，需要建库权限。将 `55172` 换成测试实例的端口。

```powershell
dotnet build server/HabitRaid.Raids.Tests
dotnet run --project server/HabitRaid.Raids.Tests --no-build -- --unit
dotnet run --project server/HabitRaid.Raids.Tests --no-build -- 55172
dotnet ef migrations has-pending-model-changes --project server/HabitRaid.Api --no-build
```

HTTP 验收入口为 `python scripts/test-profile.py` 和 `python scripts/test-backend-acceptance.py`，环境设置见 CI。本次使用 WSL 隔离实例，复用两个脚本的验收函数，以 `psql` 执行测试夹具和数据库对账。18 组后端回归及本人资料专项均通过。构建零警告、零错误，EF 快照一致。
