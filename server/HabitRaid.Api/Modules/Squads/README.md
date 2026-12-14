# Squads

## 小队接口

所有路由位于 `/api/v1/squads`，要求有效 Bearer 会话。身份由会话决定。以下是 #108、#109、#110 和 #119 提供的接口。邀请签发与预览由 #111 提供；确认入队、转让和退出由 #112、#113 接入。

| 方法和相对路径 | 响应或操作 |
| --- | --- |
| GET 根路径 | 本人的活跃小队，按创建时间倒序、ID 升序。没有小队时 items 为空。 |
| POST 根路径 | 原子创建小队和首位队长，返回 `201`、详情和 `Location`。 |
| GET `/{id}` | 当前配置、状态、配置版本、成员数、本人角色与权限。 |
| GET `/{id}/members` | 队长在前，其余按入队时间、成员关系 ID 升序。每项仅含 membershipId、role、nickname、avatar、isMe。 |
| PUT `/{id}` | 队长提交下例中的 name、description、visibility、memberLimit，另将读到的 version 作为 expectedVersion。成功后返回新版详情。 |
| POST `/{id}/disband` | 客户端二次确认后提交 `{"confirmed":true,"expectedVersion":2}`，成功返回状态为 Disbanded 的只读详情。 |

两个列表支持 `?page=1&pageSize=20`，页从 1 开始，最多 1000000 页，每页 1–50 条。响应为 `{ "items": [], "page": 1, "pageSize": 20, "hasMore": false }`。小队列表项和详情共用以下结构。

创建请求包含 `name`、`description`、`visibility`、`memberLimit` 和非空 UUID `requestId`。名称首尾去空白后为 2–30 个字符，描述最多 300 个字符，可提交空字符串。可见性为 `public` 或 `private`，人数上限为 2–50。非法输入返回 `400 invalid_squad_creation`。同一账号用原请求 ID 和相同规范化输入重试，返回原始创建结果，即使小队此后已编辑或解散。用同一 ID 提交不同输入返回 `409 squad_request_conflict`。最新状态通过 GET 详情获取。

```json
{
  "id": "94fc09b8-afe7-4b06-848f-df9cec539b22",
  "name": "晚间阅读",
  "description": "每天读十页",
  "visibility": "private",
  "memberLimit": 5,
  "memberCount": 2,
  "status": "Active",
  "version": 1,
  "myRole": "Leader",
  "permissions": {"canViewMembers": true, "canEdit": true, "canDisband": true}
}
```

**待评审的原型边界**　SRS FR-SQD-01 要求配置名称、描述、可见性和容量，未给数值。暂按去两端空白后名称 2–30 个 Unicode 码点、描述必传且允许空串、最长 300 个码点、可见性 public 或 private、人数上限 2–50（含队长）。配置版本从 1 开始。编辑和解散在队伍行锁内重验角色和版本，成功递增。加入和退出改变成员数，缩容时以锁内实数为准。

| 访问者 | 可见内容 |
| --- | --- |
| 活跃成员 | 完整配置和成员公开字段。Member 无编辑或解散权。成员关系 ID 可供成员管理使用。 |
| 非成员 | public 仅返回配置和人数，myRole 为空且权限全为 false。private 和任何成员名单返回 404。 |
| 解散时仍在队的成员 | 原 ID 可读最后配置和当时的成员数、角色及本人标记。昵称和头像为空，不能读取解散后的个人信息。解散前已退出或被移除者无权访问。 |

资料接口中的邮箱、时区、物品清单、凭据、邀请码及摘要均不出现在小队响应中。无有效凭据为 401。无读权限或不存在为 404 squad_not_found。普通成员修改为 403 leader_required。非法分页、配置及未确认解散分别为 400 invalid_page、invalid_squad_settings、confirmation_required。版本冲突为 409 squad_version_conflict，缩容低于实际人数为 409 below_member_count。发生冲突须重读详情。

## 数据和并发交接

1. 建队在一个事务中插入 Squads 和首条 Leader 成员关系。每次入队生成独立的 SquadMemberships.Id，退出记录结束时间和原因 Left 或 Removed，再入队另建一行。每名账号在队内只有一条活跃关系。转让先将原队长降为 Member 再提升新队长，在同一事务内提交。
2. 邀请的持久化入口为 SquadInvitations，使用唯一 CodeHash、ExpiresAtUtc 和可空 RevokedAtUtc；#111 的签发元数据见下方契约链接。#112 先锁队伍，再检查状态、有效期、撤销时间、重复关系和容量。所有写入统一先用 `SELECT ... FROM "Squads" ... FOR UPDATE`，再操作邀请或成员，按默认 READ COMMITTED 隔离级别提交。
3. 解散在同一事务内撤销全部未撤销邀请、结束所有活跃关系并设 EndReason 为 Disbanded，队伍改为 Disbanded。唯一索引防止重复活跃成员和多队长。延迟约束在提交时拒绝无队长、超容量、已解散仍有活跃成员或未撤销邀请的状态。
4. #117 永久注销账号时，结束其活跃关系并清空历史账号外键。队长注销的原型规则待评审，按加入时间再按关系 ID 确定最早的留队成员接任，无人留队则解散。整个过程与账号删除一起回滚或提交。普通主动退出和转让由 #113 处理。

在一次性 Compose API 环境运行 `python scripts/test-squads.py`，沿用 CI 的 COMPOSE_PROJECT_NAME 和 RESEND_API_KEY。四个账号均经注册登录获得身份。建队、加人、退出和邀请数据用 SQL 构造，查询、修改和解散走真实 HTTP。并发测试让插入事务持锁，再通过 API 缩容或解散。账号永久注销与失败回滚用 `python scripts/test-account-recovery.py` 独立复测。

## 入队与成员管理（#112、#113）

接口、错误与刷新顺序见 [API 契约](../../../../docs/standards/API.md#f07-确认入队和成员管理112113)。队长只能转让给本队在任普通成员。转让不结束双方成员关系；主动退出和移除保留原关系及结束原因。成员重新入队时获得新关系 ID。

在仓库根目录运行 `python scripts/test-squad-memberships.py`，使用隔离 PostgreSQL 和真实 HTTP 验证入队与角色变更。与 #111 的预览测试分别运行，预览成功不能代替提交时的校验。

## 邀请签发、管理与预览（#111）

路由、字段、状态及 #112 确认加入时的锁内重验要求统一见 [API 契约](../../../../docs/standards/API.md#f07-小队邀请码111)；迁移和密钥配置见 [数据库规约](../../../../docs/standards/DATABASE.md#邀请签发与密钥111)，复跑命令与结果见 [验收报告](../../../../docs/testing/小队邀请验收/report.md)。
