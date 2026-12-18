# 副本大厅与战况（#193、#207）

以下路径相对 `/api/v1/squads/{squadId}`，需要 `Authorization: Bearer <access-token>`。写入用 JSON。示例标识、昵称均为替换值。

## 从大厅恢复

登录或切换小队后请求 `GET /raid-lobby`。HTTP 200 示例为现任队长持有已满足条件的配置。

```json
{
  "phase":"preparing",
  "preparationId":"10000000-0000-4000-8000-000000000001",
  "version":2,
  "runId":null,
  "canCreate":false,
  "canConfigure":true,
  "canChoose":true,
  "canStart":true,
  "canCancel":true
}
```

| phase | 入口与权限 |
| --- | --- |
| none | 暂无场次，队长可新建 |
| preparing | 队长和配置范围内的成员可见配置标识与版本。根据 canConfigure、canChoose、canStart、canCancel 展示修改、确认、启动、取消。通过 [readiness](RAID_PREPARATION.md) 查看阻塞原因 |
| active | 参战成员用 runId 恢复战斗 |
| settling | 等待结算，失败待重试仍属于此阶段，不能另开或取消 |
| completed | 参战成员可回看最终战况，队长可新建下一场 |

小队内未参战者看到阶段，拿不到场次标识。只有 `canCreate=true` 时展示新建。准备期间成员离队即失去原确认，重新加入需按新成员身份重新配置、确认。

### 取消与下一场

```http
POST /raid-preparation/cancel
Content-Type: application/json

{"preparationId":"10000000-0000-4000-8000-000000000001","version":2}

HTTP/1.1 200 OK
Content-Type: application/json

{"preparationId":"10000000-0000-4000-8000-000000000001","version":2}
```

取消只关闭未启动配置。刷新大厅，可能回到上一场已完成状态。取消后再用原配置启动返回 HTTP 409 `{"errorCode":"raid_preparation_stale"}`。已经开战或结算中取消返回 HTTP 409 `{"errorCode":"raid_roster_locked"}`。另有 400 `invalid_raid_cancel`、403 `leader_required`、404 `squad_not_found`。

结算完成或取消后复用 [PUT /raid-preparation](RAID_PREPARATION.md)，省略旧配置标识和版本，成员标识使用当前小队成员列表。

```json
{
  "templateId":"30000000-0000-4000-8000-000000000001",
  "templateVersion":1,
  "participantMembershipIds":["20000000-0000-4000-8000-000000000001","20000000-0000-4000-8000-000000000002"],
  "objective":"defeat-boss","durationMinutes":1440,"difficulty":"normal"
}
```

成功返回新配置，版本从 1 开始，readyCount 为 0。小队行锁串行化创建、取消和启动，数据库唯一索引限制每队只有一份开放配置。两个并发新建请求中一个成功，另一个返回 409 `raid_preparation_stale`，应重新获取大厅。所有成员重新确认后再启动。

## 读取战况（F09-07）

- `GET /raid-runs/current` 按大厅阶段找回本人的场次，包括最近已完成场次。无场次或正在准备新场时返回 404。
- `GET /raid-runs/{runId}` 按开场锁定的参战账号授权，校验所属小队。即使已新开一场，仍可用旧编号查询最终战况。完整奖励报告归 #237。
- 时间使用 ISO 8601 带时区的绝对时间。北京时间 00:00 发生夜袭，午夜与截止重合时优先截止。未到下一次夜袭即截止时 nextMidnight 和 myRisk 为 null。倒地者无个人伤害试算。
- version 是同一 runId 内从 0 开始的战况版本，低版本响应应丢弃，切换场次后重新建立基准。同版本下余额、风险和结算阶段仍可能更新，按最新请求刷新。它与备战配置版本独立。
- actions 是按生命、可用目标、截止时间与本人行动点判断的操作资格。members[].canRescue 表示目标尚有被救机会，发起者还需满足 actions.rescue 且不能自救。行动写入由 #208 至 #212 接入，提交时仍需复核资格。
- recentEvents 最多 10 条，按时间倒序。行动只返回成员标识、效果量和版本，夜袭仅提供时间。myBalance 始终是调用者当前余额。风险仅含本人汇总。防御读取本北京时间自然日内 `defense` 行动对本人的 effectAmount，缺省目标为施放者，跨日失效。

### HTTP 200 战斗中

```json
{
  "runId":"40000000-0000-4000-8000-000000000001","version":1,"phase":"active",
  "endsAt":"2026-12-19T08:00:00Z","endReason":null,
  "boss":{"name":"Habits守护者","currentHp":13,"maxHp":16,"defense":1},
  "members":[
    {"membershipId":"20000000-0000-4000-8000-000000000001","displayName":"甲","isMe":true,"currentHp":16,"maxHp":16,"down":false,"canRescue":false,"contribution":0},
    {"membershipId":"20000000-0000-4000-8000-000000000002","displayName":"乙","isMe":false,"currentHp":16,"maxHp":16,"down":false,"canRescue":false,"contribution":3}
  ],
  "teamContribution":3,"myBalance":0,
  "costs":{"attack":1,"defense":1,"support":1,"rescue":1,"unit":"action_points"},
  "actions":{"attack":false,"defense":false,"support":false,"rescue":false},
  "nextMidnight":"2026-12-18T16:00:00Z","myRisk":{"missedHabits":0,"baseDamage":0,"shield":0,"expectedDamage":0},
  "recentEvents":[
    {"kind":"attack","at":"2026-12-18T08:05:00Z","version":1,"actorMembershipId":"20000000-0000-4000-8000-000000000002","targetMembershipId":null,"amount":3},
    {"kind":"started","at":"2026-12-18T08:00:00Z","version":0,"actorMembershipId":null,"targetMembershipId":null,"amount":null}
  ]
}
```

### HTTP 200 已结束（节选）

```json
{
  "runId":"40000000-0000-4000-8000-000000000001","phase":"completed","version":5,
  "endReason":"Victory","boss":{"name":"Habits守护者","currentHp":0,"maxHp":16,"defense":1},
  "actions":{"attack":false,"defense":false,"support":false,"rescue":false},
  "nextMidnight":null,"myRisk":null
}
```

未登录返回 401。无权访问、场次不存在或与小队不匹配统一返回 HTTP 404 `{"errorCode":"raid_run_not_found"}`。

## 复测与验收

1. `dotnet run --project server/HabitRaid.Raids.Tests -- --unit` 验证队长权限、费用、支援、救援和禁用条件。见 RaidPreparationRulesTests.cs。
2. `dotnet run --no-build --project server/HabitRaid.Raids.Tests -- <独立 PostgreSQL 17 测试端口>` 验证真实战损、夜袭风险、结算与解锁，覆盖空库及旧库升级。见 RaidOpeningTests.cs。
3. `python scripts/test-raid-preparation.py` 使用独立 Compose 项目，可传 `--api-image` 复用构建镜像。本次 15 组通过。用测试库注入行动和结算状态，重启 API 后甲乙都读到版本 1、首领生命 13、团队贡献 3，各自余额为 0 和 1。校验响应没有账号、请求、流水标识或习惯列表。未参战队员两种查询均为 404。并发新建一成功一冲突，新场标识不同，旧场读回结果保持一致。
