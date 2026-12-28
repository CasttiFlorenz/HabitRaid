# 副本备战 HTTP API

## 部署与兼容性

| 升级时的状态 | 处理方式 |
| --- | --- |
| 新建或编辑备战 | `GET /raid-options` 仅提供 `timed-contribution`。队长提交 `PUT /raid-preparation` 时必须明确指定该目标。提交 `defeat-boss` 返回 `400 invalid_raid_configuration`。 |
| 旧击杀制备战尚未启动 | 就绪查询返回阻塞原因 `raid_template_unavailable`，直接启动返回 `409 raid_requirements_not_met`。队长重新选择限时挑战并保存，由成员重新确认，再用新版本启动。 |
| 旧场次已开战或正在结算 | 保留场次标识与冻结规则，继续战斗、恢复和结算。重试已有场次的请求不能创建第二场。 |
| 历史场次 | 保留战报与原奖励，按原 `runId` 查询，不重新计算。 |

仅在隔离回归环境同时设置 `ASPNETCORE_ENVIRONMENT=Testing` 和 `Testing__AllowLegacyRaidObjective=true` 时，可创建并启动旧目标以复现历史用例。正常部署和新规则验收均不启用此开关。读取旧战报和继续既有场次无需此开关。

升级验收应分别检查新挑战可启动、旧目标不能写入、旧备战不能启动，以及旧场次可继续完成。早期击杀制验收记录和测试夹具只说明旧版行为，不代表部署后可选择该目标。难度与奖励规则见[限时挑战](CHALLENGE_REVIEWS.md)，重登及取消见[副本大厅与战况](RAID_BATTLE.md)。

以下路径相对于 `/api/v1/squads/{squadId}`。所有请求携带
`Authorization: Bearer <access-token>`，写请求携带 `Content-Type: application/json`。
示例中的标识为脱敏值。通过小队成员接口读取当前 `membershipId`。

## 查询选项

Android #194 可直接加载[混合状态联调样例](examples/raid-options-mixed.example.json)。第二项为测试夹具，用来在同一列表验证人数不足时的禁用状态，不写入生产目录。实际领取选项须使用本队请求结果。

`GET /raid-options` 返回当前小队的副本选项。以下两个示例分别对应两个具备资格的成员和只有一名成员的小队。首版每次响应只有一个副本，故通过两次请求展示两种状态。

```json
[
  {
    "templateId": "98da0fa9-22bf-47fe-8b73-735b3165dd31",
    "templateVersion": 1,
    "code": "habits-guardian",
    "name": "Habits守护者",
    "minimumPlayers": 2,
    "minimumLevel": 1,
    "costs": {"attack":1,"defense":1,"support":1,"rescue":1,"unit":"action_points"},
    "selectable": true,
    "disabledReasons": [],
    "objectives": ["timed-contribution"],
    "challenges": [
      {"version":2,"difficulty":"normal","nightDamage":3,"experiencePercent":100,"inspirationPercent":10,"maxStacks":5},
      {"version":2,"difficulty":"hard","nightDamage":8,"experiencePercent":200,"inspirationPercent":10,"maxStacks":5}
    ],
    "duration": {"minimum":1440,"maximum":10080,"step":1440,"unit":"minutes"},
    "difficulties": [
      {"code":"normal","bossVersionId":"88a9cbb7-51ff-4c93-9411-ac3603d92d25","bossMaxHp":16,"bossDefense":1,"hpPerExtraPlayer":8,"victoryExperience":10},
      {"code":"hard","bossVersionId":"88a9cbb7-51ff-4c93-9411-ac3603d92d25","bossMaxHp":24,"bossDefense":2,"hpPerExtraPlayer":12,"victoryExperience":20}
    ]
  }
]
```

只有一名成员的小队请求相同接口时，HTTP 200 响应中的条件字段如下，其他字段同上。

```json
{
  "templateId": "98da0fa9-22bf-47fe-8b73-735b3165dd31",
  "templateVersion": 1,
  "selectable": false,
  "disabledReasons": ["insufficient_players"]
}
```

等级足够的成员人数不足时，`disabledReasons` 可包含
`insufficient_level`。界面用这些代码显示禁用原因，用 `templateId` 和
`templateVersion` 提交选项。按 `challenges[].difficulty` 选择难度，展示对应的 `nightDamage` 与 `experiencePercent`。停用和缺少数值配置的模板不出现在选项列表中。

`difficulties` 中的 `bossMaxHp`、`hpPerExtraPlayer` 和 `victoryExperience` 为旧数据的兼容字段。限时挑战不按首领剩余生命判断胜负，也不使用胜利经验池。以开场时冻结的挑战规则与个人贡献计算奖励。

非成员用自己的有效令牌请求 `GET /api/v1/squads/10000000-0000-4000-8000-000000000001/raid-options`
会收到 HTTP 404 和 `{"errorCode":"squad_not_found"}`。无有效会话返回 HTTP 401。

## 保存并读取

队长首次 `PUT /raid-preparation` 的请求体如下。

```json
{
  "preparationId": null,
  "expectedVersion": null,
  "templateId": "98da0fa9-22bf-47fe-8b73-735b3165dd31",
  "templateVersion": 1,
  "participantMembershipIds": [
    "20000000-0000-4000-8000-000000000001",
    "20000000-0000-4000-8000-000000000002"
  ],
  "objective": "timed-contribution",
  "durationMinutes": 1440,
  "difficulty": "normal"
}
```

HTTP 200 响应如下。队员可用 `GET /raid-preparation` 读取相同结构。

```json
{
  "preparationId": "30000000-0000-4000-8000-000000000001",
  "version": 1,
  "templateId": "98da0fa9-22bf-47fe-8b73-735b3165dd31",
  "templateVersion": 1,
  "objective": "timed-contribution",
  "durationMinutes": 1440,
  "difficulty": "normal",
  "challenge": {"version":2,"difficulty":"normal","nightDamage":3,"experiencePercent":100,"inspirationPercent":10,"maxStacks":5},
  "readyCount": 0,
  "members": [
    {"membershipId":"20000000-0000-4000-8000-000000000001","participating":null},
    {"membershipId":"20000000-0000-4000-8000-000000000002","participating":null}
  ]
}
```

编辑时仍发送完整请求体。例如用上一响应的 `preparationId`、`expectedVersion:1`
及 `difficulty:"hard"` 替换首次请求中的三个值。HTTP 200 返回 `version:2`、
`difficulty:"hard"`、`readyCount:0`，成员均回到 `participating:null`。
即使两人都确认了版本 1，随后 GET 仍返回这个版本 2 的结果。重复提交以版本 1 为前提
的编辑会得到 HTTP 409 `{"errorCode":"raid_preparation_stale"}`，GET 返回原先保存的版本 2。
需要刷新后重新决定是否编辑，后续场次的版本号即使相同也必须匹配备战标识。

| HTTP | 错误码 | 情况 |
| --- | --- | --- |
| 400 | `invalid_raid_configuration` | 目标、时长或难度不在选项范围内，或者模板标识/版本无效 |
| 400 | `invalid_participant_scope` | 参战范围缺失，含重复标识、已离队成员或其他小队成员 |
| 403 | `leader_required` | 普通成员尝试写入配置 |
| 404 | `raid_preparation_not_found` | 本队没有当前备战，适用于 GET |
| 409 | `raid_template_unavailable` | 模板已停用、未发布对应版本或选项已更新 |
| 409 | `raid_requirements_not_met` | 所选成员数量不足，或所选成员的等级不足 |

## 选择是否参战

本人使用 `PUT /raid-preparation/participation` 提交选择。

```json
{"preparationId":"30000000-0000-4000-8000-000000000001","version":1,"participating":true}
```

HTTP 200 返回本人在该版本的最终选择及当前确认人数。

```json
{"preparationId":"30000000-0000-4000-8000-000000000001","version":1,"membershipId":"20000000-0000-4000-8000-000000000002","participating":true,"readyCount":1}
```

| 操作 | 返回 |
| --- | --- |
| 再提交上述请求 | HTTP 200，仍为 `participating:true` 和 `readyCount:1` |
| 同一版本改为 `participating:false` | HTTP 200，`participating:false` 和 `readyCount:0` |
| 队长改至版本 2 后再提交版本 1 | HTTP 409 `{"errorCode":"raid_reconfirmation_required"}` |
| 读回并核对版本 2，明确再次提交 `participating:true` | HTTP 200，`version:2` 和 `readyCount:1` |
| 附带 `accountId` 或 `membershipId` 试图代为提交 | HTTP 400，JSON 请求绑定失败 |
| 未列入本版参战范围，或离队重入后提交 | HTTP 403 `{"errorCode":"raid_participant_required"}` |

对于 `raid_reconfirmation_required`，界面应读回当前配置并让成员重新表态。对于
`raid_preparation_stale`，界面应刷新配置编辑页。配置视图中的 `participating:null`
表示未表态，`false` 表示主动取消，只有当前版本仍在队的 `true` 计入准备人数。
停用模板后的确认返回 `raid_template_unavailable`，成员仍可取消已有选择。

## 查询开战条件（#191）

```http
GET /api/v1/squads/10000000-0000-4000-8000-000000000001/raid-preparation/readiness
Authorization: Bearer <access-token>
```

无需请求体。身份取自会话，查询不扣点、不冻结责任清单。以下三个 HTTP 200 示例均以队长身份查看双人普通难度，标识已脱敏。字段缺失或 null 均表示当前没有对应信息。

- `canStart` 仅在本人是现任队长且无阻塞时为真。普通成员也能读到队伍的阻塞原因。正式启动必须重新核验，不能沿用之前的预览授权。
- `canConfigure` 表示队长可编辑。`canChoose` 表示本人可以修改参战选择。模板失效时已确认者仍可取消。
- `pending_confirmation` 表示仍有在册人选未表态，按 members 中的 null 提示。明确拒绝者不计入人数。`insufficient_players` 表示确认人数不足。退出即移除，重新加入需要重新选入并确认。
- `insufficient_level` 提示确认者等级未达到门槛，`raid_template_unavailable` 提示队长重新选版本。`already_started` 提示改走战况入口，只有仍持原成员身份的参战者获得 runId。
- `canAfford` 只比较本人的余额和各项费用。为 false 时提示先打卡获得行动点，不阻止开战，不返回任何人的余额。队长与已确认者可见就绪时的角色属性。未参战的队长没有 myRisk，队友不会看到其他人的漏打明细。
- `nextMidnight` 为下一次北京时间午夜对应的绝对时间。午夜达到或超过截止时，nextMidnight 和 myRisk 均为空。备战护盾为 0，`nightDamage` 取难度对应的固定伤害，普通 3 点、困难 8 点。打卡只增加鼓舞，`missedHabits` 固定为 0。

### 缺一人确认

```json
{
  "preparation": {
    "preparationId": "30000000-0000-4000-8000-000000000001",
    "version": 1,
    "templateId": "98da0fa9-22bf-47fe-8b73-735b3165dd31",
    "templateVersion": 1,
    "objective": "timed-contribution",
    "durationMinutes": 1440,
    "difficulty": "normal",
    "challenge": {"version":2,"difficulty":"normal","nightDamage":3,"experiencePercent":100,"inspirationPercent":10,"maxStacks":5},
    "readyCount": 1,
    "members": [
      {
        "membershipId": "20000000-0000-4000-8000-000000000001",
        "participating": null
      },
      {
        "membershipId": "20000000-0000-4000-8000-000000000002",
        "participating": true
      }
    ]
  },
  "canStart": false,
  "blockers": [
    "pending_confirmation",
    "insufficient_players"
  ],
  "canConfigure": true,
  "canChoose": true,
  "runId": null,
  "preview": null,
  "canAfford": {
    "attack": true,
    "defense": true,
    "support": true,
    "rescue": true
  }
}
```

### 全员确认且队长可启动

```json
{
  "preparation": {
    "preparationId": "30000000-0000-4000-8000-000000000001",
    "version": 1,
    "templateId": "98da0fa9-22bf-47fe-8b73-735b3165dd31",
    "templateVersion": 1,
    "objective": "timed-contribution",
    "durationMinutes": 1440,
    "difficulty": "normal",
    "challenge": {"version":2,"difficulty":"normal","nightDamage":3,"experiencePercent":100,"inspirationPercent":10,"maxStacks":5},
    "readyCount": 2,
    "members": [
      {
        "membershipId": "20000000-0000-4000-8000-000000000001",
        "participating": true
      },
      {
        "membershipId": "20000000-0000-4000-8000-000000000002",
        "participating": true
      }
    ]
  },
  "canStart": true,
  "blockers": [],
  "canConfigure": true,
  "canChoose": true,
  "runId": null,
  "preview": {
    "bossMaxHp": 16,
    "bossDefense": 1,
    "characters": [
      {
        "membershipId": "20000000-0000-4000-8000-000000000001",
        "level": 1,
        "maxHp": 16,
        "attack": 6,
        "defense": 4
      },
      {
        "membershipId": "20000000-0000-4000-8000-000000000002",
        "level": 1,
        "maxHp": 16,
        "attack": 6,
        "defense": 4
      }
    ],
    "nextMidnight": "2026-12-18T16:00:00+00:00",
    "myRisk": {
      "missedHabits": 0,
      "nightDamage": 3,
      "shield": 0
    }
  },
  "canAfford": {
    "attack": true,
    "defense": true,
    "support": true,
    "rescue": true
  }
}
```

### 已开战，队长可进入

```json
{
  "preparation": {
    "preparationId": "30000000-0000-4000-8000-000000000001",
    "version": 1,
    "templateId": "98da0fa9-22bf-47fe-8b73-735b3165dd31",
    "templateVersion": 1,
    "objective": "timed-contribution",
    "durationMinutes": 1440,
    "difficulty": "normal",
    "challenge": {"version":2,"difficulty":"normal","nightDamage":3,"experiencePercent":100,"inspirationPercent":10,"maxStacks":5},
    "readyCount": 2,
    "members": [
      {
        "membershipId": "20000000-0000-4000-8000-000000000001",
        "participating": true
      },
      {
        "membershipId": "20000000-0000-4000-8000-000000000002",
        "participating": true
      }
    ]
  },
  "canStart": false,
  "blockers": [
    "already_started"
  ],
  "canConfigure": false,
  "canChoose": false,
  "runId": "40000000-0000-4000-8000-000000000001",
  "preview": null,
  "canAfford": {
    "attack": true,
    "defense": true,
    "support": true,
    "rescue": true
  }
}
```

### 异常响应

未登录或令牌失效返回 HTTP 401。非当前小队成员和不存在的小队统一返回 HTTP 404 `{"errorCode":"squad_not_found"}`。无进行中场次也无备战配置时返回 HTTP 404 `{"errorCode":"raid_preparation_not_found"}`。

见[夜袭风险与测试记录](../testing/raid-risk/README.md)。

## 队长启动副本

用当前队长的身份提交最新备战标识和版本。客户端不提交战斗属性或名单。网络超时可原样重试，服务端返回首次开场时的数值。进入战斗时用 `runId` 定位场次，不能用这份回执覆盖实时血量。

### 历史 HTTP 验收记录（#192）

以下为早期隔离环境双人普通难度测试，标识已替换。涉及首领血量的回执仅用于旧版回归。第一次预览允许开战，随后一名成员退队，剩余人数不足。数据库中的场次数仍为 0。

```http
POST /api/v1/squads/{squadId}/raid-preparation/start
Authorization: Bearer <leader>
Content-Type: application/json

{"preparationId":"10000000-0000-4000-8000-000000000001","version":1}

HTTP/1.1 409 Conflict
Content-Type: application/json

{"errorCode":"raid_requirements_not_met"}
```

重新入队后保存第 2 版，双方重新确认并转让队长。原队长收到 403，现任队长在预览后通过打卡赚取 1 点，再并发提交两次并重发一次。三次均返回下列结果，数据库只有一场，余额仍为 1。

```http
POST /api/v1/squads/{squadId}/raid-preparation/start
Authorization: Bearer <new-leader>
Content-Type: application/json

{"preparationId":"10000000-0000-4000-8000-000000000001","version":2}

HTTP/1.1 200 OK
Content-Type: application/json

{
  "runId":"40000000-0000-4000-8000-000000000001",
  "preparationId":"10000000-0000-4000-8000-000000000001",
  "version":2,
  "bossHp":16,
  "bossMaxHp":16,
  "participants":[
    {"membershipId":"20000000-0000-4000-8000-000000000001","contribution":0,"maxHp":16,"currentHp":16},
    {"membershipId":"20000000-0000-4000-8000-000000000002","contribution":0,"maxHp":16,"currentHp":16}
  ]
}
```

两名参战者分别调用 `GET /raid-preparation/readiness`，均收到 HTTP 200，关键字段为 `{"runId":"40000000-0000-4000-8000-000000000001","canStart":false}`。转回队长后重发仍返回原回执。

| HTTP | errorCode | 客户端处理 |
| --- | --- | --- |
| 400 | invalid_raid_start | 检查非空 GUID 和正整数版本 |
| 401 | 无 | 恢复登录 |
| 403 | leader_required | 刷新队长身份 |
| 404 | squad_not_found | 刷新小队列表 |
| 409 | raid_preparation_stale | 重新加载当前配置和版本 |
| 409 | raid_requirements_not_met | 重新检查备战目标、待确认成员、人数、等级和模板可用性 |
| 409 | raid_roster_locked | 战斗或结算未完成，禁止新建备战、解散、移除参战者或参战者退队。允许转让队长 |

### 历史复测记录

- `python scripts/test-raid-preparation.py` 在 Docker Compose 临时项目运行。也可通过 `--api-image` 指定本地构建的镜像。本次 12 组通过。
- `dotnet run --project server/HabitRaid.Raids.Tests -- --unit` 验证启动参数和备战规则。
- 对独立 PostgreSQL 17 测试实例运行 `dotnet run --project server/HabitRaid.Raids.Tests -- <端口>`。空库与旧库升级回归通过。见 `RaidOpeningTests.cs` 的角色插入故障注入、完整回滚、战损后重放和结算完成解锁。
