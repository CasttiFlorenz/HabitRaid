# 副本大厅与战况（#193、#207）

以下路径相对 `/api/v1/squads/{squadId}`，需要 `Authorization: Bearer <access-token>`。写入用 JSON。示例标识、昵称均为替换值。

新开场仅允许 `timed-contribution`。攻击累计贡献，首领生命不作为终局条件。含首领扣血、击杀和胜利经验池的示例仅用于旧场次回归。规则与升级步骤见[部署与兼容性](RAID_PREPARATION.md#部署与兼容性)。

## 从大厅恢复

首页和副本页读取全部本人活跃小队，按小队请求 `GET /raid-lobby`，每队一张卡片。同一账号可加入多个小队，各队独立备战和开场；同队未完成战斗或结算时不能另开一场。HTTP 200 示例为现任队长持有已满足条件的配置。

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
| none | 暂无场次或限时挑战已结算，队长可新建，已结算场次可在历史记录查询 |
| preparing | 队长和配置范围内的成员可见配置标识与版本。根据 canConfigure、canChoose、canStart、canCancel 展示修改、确认、启动、取消。通过 [readiness](RAID_PREPARATION.md) 查看阻塞原因 |
| active | 参战成员用 runId 恢复战斗 |
| settling | 等待结算，失败待重试仍属于此阶段，不能另开或取消 |
| completed | 旧击杀制场次的兼容状态，参战成员可回看最终战况，队长可新建限时挑战 |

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
  "objective":"timed-contribution","durationMinutes":1440,"difficulty":"normal"
}
```

成功返回新配置，版本从 1 开始，readyCount 为 0。小队行锁串行化创建、取消和启动，数据库唯一索引限制每队只有一份开放配置。两个并发新建请求中一个成功，另一个返回 409 `raid_preparation_stale`，应重新获取大厅。所有成员重新确认后再启动。

## 读取战况（F09-07）

- `GET /raid-runs/current` 按大厅阶段找回本人的场次，包括最近已完成场次。无场次或正在准备新场时返回 404。
- `GET /raid-runs/{runId}` 按开场锁定的参战账号授权，校验所属小队。即使已新开一场，仍可用旧编号查询最终战况。完整奖励报告归 #237。
- 时间使用 ISO 8601 带时区的绝对时间。北京时间 00:00 发生夜袭，午夜与截止重合时优先截止。仅战斗进行中且下一次北京午夜严格早于 `endsAt` 时返回 `nextMidnight`，否则 `nextMidnight` 与 `myRisk` 为空。倒地者无个人伤害试算。`myRisk.baseDamage` 是固定夜袭伤害，`expectedDamage` 是本人护盾抵扣后的预计伤害，最低为 0。
- version 是同一 runId 内从 0 开始的战况版本，低版本响应应丢弃，切换场次后重新建立基准。同版本下余额、风险和结算阶段仍可能更新，按最新请求刷新。它与备战配置版本独立。
- actions 是按生命、可用目标、截止时间与本人行动点判断的操作资格。members[].canRescue 表示目标尚有被救机会，发起者还需满足 actions.rescue 且不能自救。普通攻击、防御、支援和救援共用行动入口，提交时仍需复核资格。
- recentEvents 最多 10 条，按时间倒序。行动只返回成员标识、效果量和版本，夜袭提供业务日期、发生时间、战况版本及队员生命变化。myBalance 始终是调用者当前余额。风险仅含本人汇总。防御读取本北京时间自然日内 `defense` 行动对本人的 effectAmount，历史空目标按施放者处理，新请求必须明确指定目标，跨日失效。

### 技能预览和护盾

旧击杀制场次和限时挑战共用当日鼓舞。不同习惯首次达标各增加一层，默认每层攻击伤害提升 10%，最多五层，北京时间午夜重置。旧击杀制场次通过 `effects.inspirationStacks` 与 `effects.bonusPercent` 展示本人增益。漏打不再增加夜袭伤害，旧字段 `missedHabits` 保留为 0。既有战报不回算。

战况 `effects` 含 attack、defense、support、rescue，依次是预计攻击伤害、本次护盾增量、最大治疗量和救援恢复量。仅旧击杀制场次按首领剩余生命限制攻击伤害。未找到对应规则时返回 null。治疗与救援以目标生命上限为限，是否允许执行以 actions 和目标状态为准。`shieldCap` 为单晚伤害上限，用于展示护盾的有效抵消量。实际护盾可以超过该值。使用 serverTime 对齐倒计时，endsAt 表示场次截止，nextMidnight 表示下一次北京午夜，场次结束后为空。

限时挑战的 `challenge` 数据见[挑战战况示例](CHALLENGE_REVIEWS.md)。以下两份战况样例对应升级前已启动的击杀制场次。

### HTTP 200 战斗中

```json
{
  "runId":"40000000-0000-4000-8000-000000000001","version":1,"phase":"active",
  "endsAt":"2026-12-19T08:00:00Z","endReason":null,
  "boss":{"name":"Habits守护者","currentHp":13,"maxHp":16,"defense":1},
  "members":[
    {"membershipId":"20000000-0000-4000-8000-000000000001","displayName":"甲","isMe":true,"currentHp":16,"maxHp":16,"down":false,"canRescue":false,"shield":0,"contribution":0},
    {"membershipId":"20000000-0000-4000-8000-000000000002","displayName":"乙","isMe":false,"currentHp":16,"maxHp":16,"down":false,"canRescue":false,"shield":0,"contribution":3}
  ],
  "teamContribution":3,"myBalance":0,
  "costs":{"attack":1,"defense":1,"support":1,"rescue":1,"unit":"action_points"},
  "actions":{"attack":false,"defense":false,"support":false,"rescue":false},
  "nextMidnight":"2026-12-18T16:00:00Z","myRisk":{"missedHabits":0,"baseDamage":3,"shield":0,"expectedDamage":3},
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


## 提交普通攻击（#208）

从最近一次战况读取 runId 和 version。用户点击一次生成一个新的 UUID，禁用重复点击。客户端只提交下列三项，登录身份决定攻击者。服务端锁定场次后，从冻结角色和规则读取攻击、防御和费用。

```http
POST /api/v1/squads/{squadId}/raid-runs/40000000-0000-4000-8000-000000000001/actions
Authorization: Bearer <access-token>
Content-Type: application/json

{"requestId":"50000000-0000-4000-8000-000000000001","kind":"attack","expectedVersion":0}
```

### 首次成功和同请求重放

以下为旧击杀制脱敏示例。余额刚好 1 点，攻击 6、首领防御 1、首领剩余生命 16。两次并发提交和重启后原样重发均返回 HTTP 200，响应体相同。

```json
{
  "actionId":"60000000-0000-4000-8000-000000000001",
  "runId":"40000000-0000-4000-8000-000000000001",
  "requestId":"50000000-0000-4000-8000-000000000001",
  "kind":"attack",
  "charged":1,
  "balance":0,
  "damage":5,
  "bossHp":11,
  "contribution":5,
  "version":1
}
```

- charged 和 balance 是原行动实扣和扣后余额。重发不会再次扣点。即便期间又打卡赚了 1 点，原回执仍为 0。客户端按 actionId 去重，重连后重新读取战况和本人余额。
- 实际伤害为 `min(首领剩余生命, max(1, 角色攻击 - 首领防御))`，只按实际伤害增加贡献。contribution 为本人本场累计贡献。普通攻击不会触发夜袭。致命一击将场次标记为结束，原子保存待结算的胜利快照，奖励由后续结算流程发放。
- 超时、断网或 5xx 时，使用原 requestId、kind 和 expectedVersion 重试。同一场、同一账号和同一请求号只生效一次。原成功请求在场次结束后仍可重放。

### 错误与处理

余额不足示例为 HTTP 409 `{"errorCode":"insufficient_action_points"}`。

| HTTP | errorCode | 处理 |
| --- | --- | --- |
| 400 | invalid_raid_action | 检查非空 UUID、attack 与非负整数版本。额外传入伤害、费用或账号会在 JSON 绑定阶段返回 400，可能没有响应体 |
| 401 | 无 | 恢复登录 |
| 404 | raid_run_not_found | 非参战者、场次不存在或小队不匹配，返回大厅 |
| 409 | insufficient_action_points | 刷新本人余额 |
| 409 | raid_character_down | 角色倒地，禁用攻击 |
| 409 | raid_not_started / raid_ended | 以服务端时间为准，重新读战况。到达截止时刻即拒绝新行动 |
| 409 | raid_version_stale | 刷新战况，请用户重新决定是否行动 |
| 409 | raid_request_conflict | 请求号已被其他参数使用，或旧记录缺少原回执。刷新战况，勿自动换号扣点 |

### 自动验收

- `dotnet run --project server/HabitRaid.Raids.Tests -- --unit` 验证参数、最低伤害、剩余生命上限。见 RaidOpeningRulesTests.cs。
- `dotnet run --no-build --project server/HabitRaid.Raids.Tests -- <独立 PostgreSQL 17 测试端口>` 覆盖空库、旧库升级、截止边界、并发消费和旧版冲销兼容性。RaidIncomeAllocationTests.cs 按旧结构写入，验证旧流水未被填入虚构余额。
- `python scripts/test-raid-preparation.py` 本次使用本地构建的 API 镜像，19 组通过。exercise_attack 以真实打卡收入发起攻击。用临时 CHECK 约束在扣点后拒绝行动写入，HTTP 500 后场次、余额、流水和分摊均保持原值。解除约束后并发重发得到 1 条行动、1 条支出、1 条分摊和 0 次夜袭。将首领剩余生命设为 2 后，第二击实际伤害 2，累计贡献 7，仅生成 1 份胜利结算。

## 防御和支援（#209、#210）

沿用 `POST /api/v1/squads/{squadId}/raid-runs/{runId}/actions` 及攻击的认证、版本和重试约定。targetMembershipId 来自本场战况 members。请求缺少目标或附带费用、效果量等额外字段返回 400。两种行动都不改变首领生命，不触发反击。返回的 damage 为 0，recentEvents[].amount 为本次增加的盾量或实际治疗量。

### 防御

甲选择存活的乙（也可选自己），甲的冻结防御为 4，余额 1。请求示例与 HTTP 200 回执如下。

```json
{"requestId":"50000000-0000-4000-8000-000000000002","expectedVersion":0,"kind":"defense","targetMembershipId":"20000000-0000-4000-8000-000000000002"}
```

```json
{
  "actionId":"60000000-0000-4000-8000-000000000002","runId":"40000000-0000-4000-8000-000000000001",
  "requestId":"50000000-0000-4000-8000-000000000002","kind":"defense",
  "targetMembershipId":"20000000-0000-4000-8000-000000000002","shield":4,
  "charged":1,"balance":0,"damage":0,"bossHp":16,"contribution":0,"version":1
}
```

客户端按 actionId 去重，shield 是本次新增量。重新读取 members[].shield 可见当前总量。仅乙本人可见 myRisk。以下以普通难度当晚基础伤害 3、未发生其他行动为例。

| 时刻 | 乙的盾 | 乙的预计伤害 | 甲累计贡献 |
| --- | ---: | ---: | ---: |
| 防御前 | 0 | 3 | 0 |
| 防御后 | 4 | 0 | 0 |
| 午夜结算后 | 0 | 按新一天重算 | 3 |

按 D08，护盾只覆盖下一次北京时间午夜。用当日行动版本顺序分配实际减免，多次防御可叠加，未使用的部分失效。没有实际抵消伤害时，防御贡献为零。截止时刻早于或等于下次午夜时，仍可花费行动点防御，战况照常累加并显示护盾。未发生夜袭时不结算防御贡献。余额不足、本人倒地或场次结束时禁用。#211 在场次锁内按业务日读取 RaidShields.ForDay 并调用 RaidNightStore.StageAsync 保存每人的 Mitigated 和防御贡献，同一笔事务保存生命及版本。无人操作时的定时调度由 #236 接入。

### 支援

甲重新赚取 1 点，乙受伤后为 14/16。普通治疗上限按场次冻结的模板与规则版本读取，首版为 5。仅允许治疗同场存活且受伤的其他队员。

```json
{"requestId":"50000000-0000-4000-8000-000000000003","expectedVersion":1,"kind":"support","targetMembershipId":"20000000-0000-4000-8000-000000000002"}
```

```json
{
  "actionId":"60000000-0000-4000-8000-000000000003","runId":"40000000-0000-4000-8000-000000000001",
  "requestId":"50000000-0000-4000-8000-000000000003","kind":"support",
  "targetMembershipId":"20000000-0000-4000-8000-000000000002","healed":2,
  "charged":1,"balance":0,"damage":0,"bossHp":16,"contribution":2,"version":2
}
```

甲生命保持 16/16，余额 1 → 0，贡献 0 → 2。乙生命 14 → 16，贡献和余额不变。原样重放仍返回相同回执，不能重复加血。跨场目标示例如下。

```json
{"requestId":"50000000-0000-4000-8000-000000000004","expectedVersion":2,"kind":"support","targetMembershipId":"90000000-0000-4000-8000-000000000009"}
```

HTTP 409 `{"errorCode":"raid_target_invalid"}`，不扣点。支援自己同样拒绝。目标倒地返回 raid_target_down，满血返回 raid_target_full。同一请求号改换目标返回 raid_request_conflict。普通支援不能救起倒地成员。

### 验收记录

- `python scripts/test-raid-preparation.py` 在独立 Compose 项目运行。本次复用本地构建镜像，22 组通过。exercise_team_actions 覆盖并发防御、本人和队友目标、跨场、倒地、满血、拒绝改目标、支援写入失败回滚及截止与午夜重合。伤势与截止边界由测试数据库设置。
- `dotnet run --project server/HabitRaid.Raids.Tests -- --unit` 在 RaidOpeningRulesTests.cs 验证治疗上限、目标参数、多人按顺序分摊和零减免。
- `dotnet run --no-build --project server/HabitRaid.Raids.Tests -- <独立 PostgreSQL 17 端口>` 空库及旧库回归通过。RaidNightTests.cs 用 6 点盾、实际抵挡 4 点验证只记 4 点贡献，下一业务日读取不到旧盾。

## 午夜结算与补算（#211）

每个任务创建独立 DI 作用域，使用服务器时间。下例处理截至北京时间 12 月 14 日的业务日，最后一个可能的夜袭发生于 12 月 15 日 00:00。返回本次新增战报数，重复执行返回 0。

```csharp
await using var scope = services.CreateAsyncScope();
var nights = scope.ServiceProvider.GetRequiredService<RaidNightService>();
var applied = await nights.ResolveThroughAsync(runId, new DateOnly(2026, 12, 14), ct);
```

- 服务从开场日按时间补齐已到期、严格早于截止时刻的午夜。先完成周日，再按周一的新目标重新计算。开场日按开场时刻、后续日按当日零点冻结目标，历史数据中截止后发生的冲销不改变上一日结果。
- 按场次难度计算固定伤害，普通 3、困难 8，应用当夜护盾。倒地者保持 0 生命。每名参战者均记录当晚结果，每晚只推进一个版本。全员倒地时按实际午夜写入 Wipe 待结算快照并停止补算。
- 玩家行动和定时任务竞争相同场次锁。首次跨日请求先提交到期夜袭，旧版本新行动返回 409 raid_version_stale，团灭后返回 raid_ended。已成功的原请求可重放。刷新战况后再决定下一步，夜袭不扣行动点。无人在线时的调度入口由 #236 负责。
- GET 战况的 recentEvents 通过已提交的夜袭记录发布。以下是脱敏节选，at 是北京时间午夜对应的 UTC 时刻，businessDate 是刚结束的北京日期。旧记录的 version 可空。队伍只能看到生命变化，无法从战报读取队友习惯或漏打清单。实时推送为 #213。

```json
{
  "kind": "night", "version": 2, "businessDate": "2026-12-13", "at": "2026-12-13T16:00:00Z",
  "team": [
    {"membershipId":"20000000-0000-4000-8000-000000000001","hpBefore":16,"hpAfter":10},
    {"membershipId":"20000000-0000-4000-8000-000000000002","hpBefore":16,"hpAfter":6},
    {"membershipId":"20000000-0000-4000-8000-000000000003","hpBefore":16,"hpAfter":6}
  ]
}
```

### 复测记录

1. `dotnet run --project server/HabitRaid.Raids.Tests -- --unit` 验证北京时间边界、截止优先、零漏打和封顶后护盾。
2. `dotnet run --no-build --project server/HabitRaid.Raids.Tests -- <独立 PostgreSQL 17 端口>`。RaidRiskTests.cs 使用周日三人场次，先施放 4 点护盾。用临时约束拒绝第二晚写入，首晚战报、生命、贡献及待结算记录全部回滚。解除约束后两个连接分别新增 2 和 0 份战报，版本 2、3。第二晚团灭，后续两晚未扣血，行动点流水数不变。
3. `python scripts/test-raid-preparation.py` 临时 Compose 项目 23 组通过。本次用本地构建镜像，模拟跨日后行动被拒，战报与战况版本同为 4，旧规则下零漏打成员生命不变，余额保持 1。

## 救援倒地队友（#212）

支援菜单内提供“治疗”和“救援”两个选择。存活受伤队友使用 support，倒地队友使用 rescue。展示成员时，rescuesRemaining 表示该成员本场剩余被救次数，canRescue 表示目标是否符合被救条件。发起者还需检查 actions.rescue 和该目标的 rescueBlockedReason，后者为空时可以选择。救援不要求被救者在线。

### 提交与重试

```http
POST /api/v1/squads/{squadId}/raid-runs/{runId}/actions
Authorization: Bearer <access-token>
Content-Type: application/json

{"requestId":"50000000-0000-4000-8000-000000000005","kind":"rescue","expectedVersion":1,"targetMembershipId":"20000000-0000-4000-8000-000000000003"}
```

HTTP 200 三人普通场次回执示例。actorMembershipId 为施救者，targetMembershipId 为被救者。charged 和 balance 来自施救者，healed 为实际恢复生命，contribution 为施救者本场累计贡献。

```json
{
  "actionId":"60000000-0000-4000-8000-000000000005",
  "runId":"40000000-0000-4000-8000-000000000001",
  "requestId":"50000000-0000-4000-8000-000000000005",
  "kind":"rescue","charged":1,"balance":0,"damage":0,"bossHp":24,
  "contribution":4,"version":2,
  "actorMembershipId":"20000000-0000-4000-8000-000000000001",
  "targetMembershipId":"20000000-0000-4000-8000-000000000003",
  "healed":4
}
```

首版救援消耗 1 点，恢复 4 点生命，受生命上限限制。贡献按实际恢复量累加。被救者立即恢复行动资格，行动仍消耗本人的点数。重试保留原始请求号、目标与版本，重复成功回执只展示一次。两人同时救援时，先提交者成功，另一人收到 409 `{"errorCode":"raid_version_stale"}`，刷新战况后再选择。

| HTTP | errorCode | 前端提示 |
| --- | --- | --- |
| 400 | invalid_raid_action | 需要明确的目标成员标识 |
| 404 | raid_run_not_found | 不是本场参战者或场次不存在 |
| 409 | raid_target_invalid | 不能自救或选择场外成员 |
| 409 | raid_target_alive | 目标仍存活，受伤时可使用治疗 |
| 409 | raid_rescue_exhausted | 该角色本场被救次数已用完 |
| 409 | raid_character_down | 倒地者不能发起行动 |
| 409 | insufficient_action_points | 本人行动点不足 |
| 409 | raid_ended | 团灭、胜利或到期后无法救援 |

### 复测

- `dotnet run --project server/HabitRaid.Raids.Tests -- --unit` 在 RaidOpeningRulesTests.cs 验证目标参数、恢复上限和再次倒地时的次数限制。使用同项目 `--no-build -- <临时 PostgreSQL 17 端口>` 回归角色约束、夜袭、团灭与升级。
- `python scripts/test-raid-preparation.py` 中 exercise_rescue 使用三个独立登录身份和真实打卡收入。临时库设置低生命值，由固定夜袭伤害触发倒地。临时 CHECK 约束模拟救援写入失败。并发救援后用被救账号立即攻击，再模拟二次倒地和终局，检查拒绝请求不扣点。

## 战况订阅（#213）

原生客户端在协商和传输请求上都带 Authorization Bearer 访问令牌。连接路径为站点根目录下的 /hubs/raid。下列为 test-raid-preparation.py 的 Long Polling 握手及调用节选，省略帧末尾的 0x1e、连接凭据和异常前缀。

~~~text
POST /hubs/raid/negotiate?negotiateVersion=1 → 200
GET /hubs/raid?id=<connectionToken> → 200
→ {"protocol":"json","version":1}
← {}
→ {"type":1,"invocationId":"1","target":"Subscribe","arguments":["00000000-0000-0000-0000-000000000001"]}
← {"type":3,"invocationId":"1"}
← {"type":1,"target":"RaidChanged","arguments":[{"runId":"00000000-0000-0000-0000-000000000001","version":1}]}
~~~

- 未认证或已注销的连接不能协商（401）。已连接但会话失效时订阅报 session_inactive。未参战的同队成员与未知场次均返回 type 3 的 error，含 raid_run_not_found。仅冻结名单内的账号可订阅。退出调用 Unsubscribe(runId)，断开清理该连接的所有订阅。
- 重连后重新鉴权、订阅并 GET raid-runs/{runId}。同场版本高于本地时重查，用新的 version、recentEvents 中整轮 team 和 nextMidnight 一起刷新。忽略旧响应。提交失败无事件，一次事务补多轮只发送最终版本。推送为单 API 实例内的尽力通知，无离线队列，投递失败不影响结果。断网恢复、回前台或提交结果未知都应主动重查。

## 结束顺序（#228，D06）

以服务端持有场次行锁后读取的一次 UTC 时间为准。事务开始、客户端时间和网络返回时间均不参与判断。先按顺序补完严格早于截止的北京时间午夜。启动时和随后约每 5 秒扫描已到期的 Active 场次，失败下轮重试。

| 顺序 | 结果 | 扣点 |
| --- | --- | --- |
| 截止前受理末击并提交，即使提交时已到期 | Victory | 只扣一次 |
| 取锁时恰好截止或更晚，或定时任务先结束 | Timeout，结束时间记截止时刻 | 不扣 |
| 同时竞争 | 后拿锁者读取已结束状态，只保留首个成功事务的快照 | 仅成功行动扣点 |
| 较早的午夜已团灭 | Wipe，记该午夜，后续截止不覆盖 | 夜袭不扣点 |

同一事务冻结首领生命、名单、每人最终生命与贡献，进入 settling。新行动含救援均返回 409 raid_ended，已成功的原请求仍可重放。奖励入账另由结算处理。

夜袭调度已接入。详见[结算报告、通知和离线恢复](RAID_SETTLEMENT_API.md)。
