# Android 读取接口联调契约（#129）

个人模型设置、周报与图文方案另见[现行 API](API.md#个人模型配置)，副本难度和审核权限见[挑战与图文互审](CHALLENGE_REVIEWS.md)。

本表对应 #129 的五类页面，路由前缀为 `/api/v1`。请求均带 `Authorization: Bearer <accessToken>`；GET 无请求体，邀请码预览按下表使用 POST。账号由会话确定，不传 accountId。无效、过期或已退出会话统一返回 401，Android 按既有续期/重新登录流程处理。

## 个人资料与注销

| 复用路由 | 请求 | 200 返回字段 | 读取错误 |
| --- | --- | --- | --- |
| `GET /auth/me`（#120） | 无 | `id,email,nickname,avatar,timeZone,level,avatarFrame{id,name,resource},medals[]`；装饰项含 id/name/resource | 401 |
| `GET /auth/account-deletion`（#117） | 无 | `status,deadlineUtc,canCancel`；status 为 none/pending/cancelled/due，未申请时截止时间为 null | 401 |

头像框从 `GET /auth/me/items` 的 avatarFrame 类别中选择。使用 `PUT /auth/me/avatar-frame` 提交 frameId 字符串，卸下传 null。收到 204 后重读物品、资料与成员。资料保存成功后重新 GET `/auth/me`，注销申请/取消后重新 GET `/auth/account-deletion`。等级与装饰按服务端返回展示。完整字段约束见 [API 契约](API.md#本人资料与装饰939495120)。

## 习惯列表、详情、计划与推荐

| 复用路由 | 请求 | 200 返回字段 | 读取错误 |
| --- | --- | --- | --- |
| `GET /habits`（#115） | 无 | `[{id,name}]`，本人活跃习惯；空列表 `[]` | 401 |
| `GET /habits/archived`（#115） | 无 | `[{id,name}]`，本人归档习惯；空列表 `[]` | 401 |
| `GET /habits/{habitId}`（#115） | UUID 路径 | `id,name,status,currentPlan{id,version}`；无生效方案时 currentPlan 为 null | 404 habit_not_found |
| `GET /habits/summary`（#118） | 无 | `activeCount,activeLimit` | 401 |
| `GET /habits/{habitId}/reminder`（#118） | UUID 路径 | `enabled,time`；time 为 HH:mm 或 null | 404 habit_not_found |
| `GET /habits/{habitId}/check-in-plan`（#101） | UUID 路径，可选 `atUtc`；Android 读当前版本不传 | `id,habitId,version,method,weeklyTargetDays,targetCount,targetDurationSeconds,unit,effectiveAtUtc` | 404 plan_not_found；无效参数 400 |
| `GET /habits/{habitId}/agent-drafts/pending`（#105） | UUID 路径 | `id,habitId,version,status,habitVersion,ruleVersion,recommendation,createdAtUtc` | 无可处理草稿、不存在或他人习惯：404，无响应体 |
| `GET /agent-drafts/{draftId}`（#105） | UUID 路径 | 同上，可读取草稿当前状态 | 不存在或他人草稿：404，无响应体 |

详情、方案和提醒的不存在与他人访问结果一致。习惯列表沿用数组协议和最多 20 个活跃习惯的上限，不新增分页协议。归档项打开时重新按 ID 读详情，不能依赖列表缺省状态。提醒保存后读回，方案保存后重新读当前版本与引用；不把创建或保存响应当作重开页面的数据源。

打开活跃习惯时读取当前计划、周进度与待确认草稿。pending 读取的 404 映射为空草稿；其他错误进入读取失败提示。返回草稿状态沿用 `PendingConfirmation/Confirmed/Rejected/Expired/Superseded`；pending 路由只选当前账号仍可处理的草稿。recommendation 含 `method,weeklyTargetDays,targetCount,targetDurationSeconds,unit,completionCriteria,evidenceRequirements,reminderRecommendation,riskNotice,rationale`。正式计划的 method 使用 `count/timed`，未配置的初始计划沿用既有返回值。具体规则见 [Habits 与 Agent 契约](API.md)。

## 今日打卡、计时、历史与行动点

| 复用路由 | 请求 | 200 返回字段 | 读取错误 |
| --- | --- | --- | --- |
| `GET /habits/{habitId}/weekly-progress`（#123） | UUID 路径；可选 `date=YYYY-MM-DD`，Android 默认本周 | `habitId,start,endExclusive,timeZone,planVersion,targetDays,achievedDays,targetMet,today,todayAchieved` | 404 habit_not_found；400 future_week_not_supported；日期绑定错误 400 |
| `GET /habits/{habitId}/check-in-timers`（#103） | UUID 路径 | `id,habitId,planVersion,status,stateVersion,startedAtUtc,runningSinceUtc,elapsedSeconds,expiresAtUtc` | 无可用会话、不存在或他人会话：404 timer_not_found |
| `GET /check-ins/today` | 无 | `[{habitId,planVersion,checkInDate,actualValue,targetValue,completed}]`，计时值为秒 | 401 |
| `GET /raid-runs/records` | page、pageSize | 本人行动与参战结算混合分页 | 400 invalid_pagination |
| `GET /check-ins`（#103） | `page=1&pageSize=20`，可选 habitId；Android 按当前习惯过滤 | `{items:[{checkIn,plan,habitName}],page,pageSize,totalCount,hasMore}` | 400 invalid_pagination；他人/不存在习惯 404 habit_not_found |
| `GET /check-ins/{checkInId}`（#103） | UUID 路径 | `{checkIn,plan,habitName}`，结构与列表每项一致 | 404 check_in_not_found |
| `GET /action-points/balance`（#103） | 无 | `{balance}`；无入账为 0 | 401 |
| `GET /action-points/ledger`（#103） | `page=1&pageSize=20` | `{items,page,pageSize,totalCount,hasMore}` | 400 invalid_pagination |

`start` 包含、`endExclusive` 不包含，周一开周，均按北京时间。`todayAchieved` 来自服务器，所有账号与每日提醒均按 UTC+08:00，设备时区不改变日界。资料字段 `timeZone` 固定为 `Asia/Shanghai`。时间戳以 UTC 传输，到展示层再换算，已确定的业务日期不二次换算。计时状态与累计秒数从服务端恢复，不能从页面打开时间重新计时。

历史 `checkIn` 含 `id,habitId,planVersion,checkInDate,submittedAtUtc,status,method,actualValue,targetValue,unit,timerId,completionRatio,week,pointsAwarded,actionPointBalance,ruleVersion`。week 为 `start,endExclusive,targetDays,achievedDays,targetMet`。历史 `plan` 含计划的 id、habitId、version、method、周目标、计数/时长目标、unit 和 effectiveAtUtc；它是记录采用的版本，不能换成当前计划。历史 method 沿用 `Count/Timer`。记录内余额为提交时快照，当前余额单独读取。

流水项含 `id,checkInId,direction,amount,ruleVersion,reason,postedAtUtc`，direction 为 Credit/Debit，amount 为正数。副本支出的 checkInId 为 null，附带 raidRunId、raidActionId；Android 保留这些可空关联字段。

历史和流水页码从 1 开始，pageSize 为 1–100。空页及超出末页均返回空 items、真实 totalCount 和 hasMore=false。历史按 submittedAtUtc DESC、id DESC；流水按 postedAtUtc DESC、id DESC。加载下一页时追加；刷新或重新打开时从第一页重载。完整错误结构及示例见 [历史与行动点契约](API.md#f06-打卡历史与行动点查询103)。

## 小队、成员与邀请码

| 复用路由 | 请求 | 200 返回字段 | 读取错误 |
| --- | --- | --- | --- |
| `GET /squads`（#110、#119） | `page=1&pageSize=20` | `{items,page,pageSize,hasMore}`，item 同详情 | 400 invalid_page |
| `GET /squads/{squadId}`（#110、#119） | UUID 路径 | `id,name,description,memberLimit,memberCount,status,version,myRole,permissions{canViewMembers,canEdit,canDisband}` | 404 squad_not_found |
| `GET /squads/{squadId}/members`（#110、#119） | UUID 路径，`page=1&pageSize=20` | `{items,page,pageSize,hasMore}`；每项仅 membershipId、role、nickname、avatar、avatarFrame、isMe、reviewerRef（仅供当前访问者跨队去重） | 400 invalid_page；404 squad_not_found |
| `GET /squads/{squadId}/invitations/current`（#111） | 队长会话，UUID 路径 | `id,squadId,code,createdAtUtc,expiresAtUtc,revokedAtUtc,status` | 403 leader_required；404 squad_not_found/invitation_not_found；409 invitation_code_unavailable |
| `POST /squad-invitations/preview`（#111） | 持码人会话，`{"code":"<邀请码>"}` | `invitationId,squadId,name,description,memberLimit,memberCount,expiresAtUtc` | 404 invitation_not_found；410 invitation_expired/invitation_revoked/invitation_unavailable；409 already_squad_member/squad_full |

小队和成员分页 page 为 1–1000000、pageSize 为 1–50；空列表/超出末页返回 items=[]、hasMore=false。小队列表按创建时间倒序、ID 升序，成员队长在前，其余按入队时间和成员关系 ID 升序。当前邀请码状态使用小写 active/expired/revoked/unavailable；code 可为 null。预览成功不代表入队成功，也不授予小队的详情或名单访问权。

活跃小队非成员读取详情或名单统一返回 404。解散名单中的昵称、头像和头像框为空。页面按钮依据服务端权限，不根据本地推测角色放行。保存设置后重新 GET 详情、成员及当前邀请。完整权限矩阵见 [Squads 契约](../../server/HabitRaid.Api/Modules/Squads/README.md)，邀请规则见 [API 契约](API.md#f07-小队邀请码111)。

## Android 对接与验收入口

`ServerRepository` 统一读取、解析和保留上述页面所需字段；`HomeViewModel` 打开页面时重新请求。历史页同时读取余额与流水，并分别管理历史与流水分页。草稿和流水不复用上一个账号的页面状态。

实测环境、命令及逐项结果见 [#129 验收记录](../testing/Android读取接口联调验收/report.md)。
