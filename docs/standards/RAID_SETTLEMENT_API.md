# 结算报告、通知与后台恢复（#235、#236、#237）

所有 HTTP 请求使用 Authorization: Bearer <access-token>。下文以 /api/v1/raid-runs 为前缀。示例 ID 使用替换值。报告独立于当前小队，按开战冻结名单判断资格。

## 两种场次的奖励口径

[限时挑战](CHALLENGE_REVIEWS.md)在到期或全员倒下时按个人贡献乘经验倍率发放，普通 100%，困难 200%。仅到期且本人贡献大于零时才有物品奖励资格。仅[升级前已启动的旧场次](RAID_PREPARATION.md#部署与兼容性)继续使用击杀制。下文涉及击杀、首领剩余生命或胜利经验池的示例用于旧场次回归，历史结果不重算。

## F10-11 如何接收

1. 登录、重连、回前台时 GET /notifications，返回本人所有未确认入口的数组，空时为 []。已按战况协议在 /hubs/raid 调用 Subscribe(runId) 的连接还会收到 RaidReportReady，单个参数与数组元素相同。
2. 按当前账号和 notificationId 在本地唯一存储，重复收到更新同一条。写入成功后 POST /notifications/{notificationId}/ack，无请求体，首次及重放均为 204。失败可重试。未知或他人的 ID 返回 404。确认作用于本账号所有设备，报告仍可重查。
3. 点击入口后 GET /{runId}/report。结算时即使没有推送也能查询。推送可能丢失或重复，不能把收到事件本身当作提示已读。多实例时连接只在本机注册，跨实例使用收件箱恢复。

~~~json
{"notificationId":"00000000-0000-0000-0000-000000000001","runId":"00000000-0000-0000-0000-000000000002","target":"raid-report"}
~~~

## F10-10 报告

GET /api/v1/raid-runs/00000000-0000-0000-0000-000000000002/report

未登录 401。未参战或未知场次统一 404 {"errorCode":"raid_run_not_found"}。未结束 409 {"errorCode":"raid_not_ended"}，返回战况。以上情况停止轮询。成功响应 200，不缓存。仅按登录身份读取个人字段，传 accountId 不能代查。

全队参战者共享 runId、phase、reason、endedAtUtc、finalBossHp、teamContribution。仅本人可见 myContribution、myFinalHp 和 reward。旧数据缺失生命或升级快照时对应字段可为空。下列均为响应节选。

处理中（包括自动重试中）每 5 秒重查，离开页面停止。此时不展示奖励。

~~~json
{"phase":"settling","reason":"Victory","finalBossHp":0,"teamContribution":13,"myContribution":1,"myFinalHp":0,"reward":null}
~~~

completed 后停止刷新。胜利时倒地者仍按贡献获奖。经验及等级取本场入账时的值。

~~~json
{"phase":"completed","reason":"Victory","endedAtUtc":"2026-12-19T05:00:00Z","finalBossHp":0,"teamContribution":13,"myContribution":1,"myFinalHp":0,"reward":{"experience":{"amount":10,"experienceBefore":0,"experienceAfter":10,"levelBefore":1,"levelAfter":2},"items":[{"id":"leaf","category":"avatarFrame","name":"新叶","resource":"frame_leaf"}],"noRewardReason":null}}
~~~

无奖励时没有入账快照，不能将空等级解释为 0 级。

~~~json
{"phase":"completed","reason":"Wipe","finalBossHp":6,"myFinalHp":0,"myContribution":3,"reward":{"experience":{"amount":0,"levelBefore":null,"levelAfter":null},"items":[],"noRewardReason":"raid_wipe"}}
~~~

~~~json
{"phase":"completed","reason":"Timeout","finalBossHp":5,"myFinalHp":8,"myContribution":2,"reward":{"experience":{"amount":0},"items":[],"noRewardReason":"raid_timeout"}}
~~~

胜利零贡献为 no_contribution。历史已完成记录缺少发放凭据时为 no_recorded_grant。

## D07 无人在线与恢复

服务启动立即扫描，此后按 Raids__ScanSeconds（默认 5）轮询。Raids__NotificationRetrySeconds（默认 30）配置未确认重试，均为 1 至 86400 的整数秒，配置在 API 进程环境。停机期间不执行，重启后按北京时间补齐截止前的午夜，截止与午夜重合优先截止。

- 进度任务使用场次行锁和夜袭日期去重。结算扫描对未完成记录使用 FOR UPDATE SKIP LOCKED，奖励、通知和完成标记同事务提交。每场独立作用域，异常按场次 ID 与异常类型定位，下一轮继续。
- 通知按到期顺序每批最多 100 条。以尝试次数条件更新取得本次投递权，先写重试时间再发送，崩溃后到期重试。无在线订阅也计一次尝试。确认前保持 Retry，确认后 Delivered，首轮扫描前拉取并确认记一次。迟到的任务不能重新打开已确认通知。投递不调用结算。
- 从仓库根目录运行 python scripts/test-raid-preparation.py。exercise_team_actions 先等待自动夜袭，停止隔离 API，设置一秒后到期，等待 1.2 秒重建 API，只查 PostgreSQL 直到 Timeout、Completed 和两条投递记录出现。exercise_attack 注入通知写入失败、恢复、离线重启和重复确认，检查同一入口从 Retry 1 到 Delivered 2，经验只入账一次。
