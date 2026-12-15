# #127 小队后端整体验收

候选 SHA：`83cbabca5d285505186a88156c8d0d8c3d06af40`；生产源码基线 `269ffa3`。本次只提交验收脚本、CI 接入、开发日志和本报告。

实测：2026-12-15 09:07–09:08（北京时间），PostgreSQL 17、.NET 10、真实 HTTP，多账号隔离测试库。API 由当前候选源码通过 `deploy/Dockerfile` 构建。

镜像：`habitraid-squad-127:local`，ID：`sha256:ad78d2fb1a6a498027838a11aeb22d58cc9e08d74c3fd1b0b6250d67c85dfe0d`。

## 测试账号

| 角色 | 隔离测试邮箱 | 账号 ID |
| --- | --- | --- |
| 队长 | invite-28979e8c37d74d349dc9b88265f52997@example.test | `e29dd5cc-fe84-4352-9fcc-292b36c979c8` |
| 成员甲 | invite-619e0eedbcdf4846a22917655e80e6b7@example.test | `1a5daa67-e771-4111-86bd-06fccb8ad7ae` |
| 成员乙 | invite-d0b92ca831cc46708cec1d342f713edb@example.test | `c65a5aea-23c4-4415-aeda-a8de9467ebab` |
| 非成员 | invite-ce10adcb71624b9cbcfb27526e66a1eb@example.test | `eac1bf12-0cb8-4643-b340-54eae5b2efa2` |

仅使用脚本生成的测试账号，未发送邮件；容器与数据卷已删除，不提供密码、登录令牌或可用邀请码。邀请码在原始证据中用 SHA-256 与长度关联创建、预览和加入请求。

## 结果与前后对照

两轮执行均为 12/12 组通过，第二轮使用上述候选 SHA；清理退出码为 0。

| 场景 | 前后证据及 HTTP 结果 |
| --- | --- |
| `complete-configuration-roster-invitation-and-private-visibility` | API 建队、邀请码预览、加入；队长/成员各自列表与详情的全部字段严格相等，人数 2，角色 Leader/Member；成员私密投影只含 membershipId/role/nickname/avatar/isMe；非成员详情及名单 404。 |
| `settings-readback-public-summary-and-management-permissions` | 队长编辑后版本 1→2，双方重新读取新配置；成员编辑 403，非成员编辑 404；公开摘要不授予成员列表或管理权限。 |
| `disband-history-and-invitation-invalidation` | Active→Disbanded，保留两名原成员历史，从活跃列表移除；非成员 404，原邀请码 410。 |
| `valid-join-and-concurrent-idempotency` | 并发同一请求返回 200/201，均指向同一 membershipId；1→2 名成员。不同请求重复加入 409，成员数不增加。 |
| `expired-revoked-and-conflicting-requests` | 过期返回 410/invitation_expired；撤销返回 410/invitation_revoked；测试队伍成员均保持只有队长，跨邀请码复用请求 ID 返回 409。 |
| `last-seat-race` | 容量 2、初始人数 1；两账号并发返回 409/squad_full 与 201；最终人数 2。 |
| `failed-join-rolls-back-and-can-retry` | 向入队回执写入注入数据库异常：500，失败瞬间三张小队表前后完全相等；解除故障后同一请求重试 201，新增一名成员。 |
| `membership-management-permissions` | 未认证 401、非成员 404、普通成员管理 403；队长非法退出/自移除/自转让 409；所有拒绝请求前后成员行完全相等。 |
| `leave-remove-rejoin-and-access-revocation` | 退出记录 Left，移除记录 Removed；退出/移除后私密队伍和名单读取 404；重新加入产生新 membershipId，旧关系操作 404。 |
| `failed-transfer-rolls-back` | 晋升目标写入注入异常：500；失败瞬间三张小队表完全相等，原队长仍在。 |
| `concurrent-transfer-keeps-one-leader-and-updates-permissions` | 同一队长向两名成员同时转让，返回 403/204；最终仅一名 Leader，原队长读邀请码 403，新队长可读取。 |
| `transfer-racing-leave-keeps-one-leader` | 转让与目标退出竞争：404/204；退出生效、转让失败，保留唯一队长。 |

### 完整队伍字段实测

队长与成员均严格核对以下字段；myRole 与 permissions 按各自身份变化，其余字段一致。

```json
{
  "id": "333def10-4ac8-42fd-bb54-8d69af748443",
  "name": "Acceptance readers",
  "description": "Evening club",
  "visibility": "private",
  "memberLimit": 5,
  "memberCount": 2,
  "status": "Active",
  "version": 1,
  "myRole": "Leader",
  "permissions": {
    "canViewMembers": true,
    "canEdit": true,
    "canDisband": true
  }
}
```

### 并发请求数据对照

| 场景 | 请求返回 | 关联队伍/成员关系 |
| --- | --- | --- |
| valid-join-and-concurrent-idempotency | `[[200, {"squadId": "44248932-0944-4d66-8497-1085080e87f1", "membershipId": "7f7f51c2-8543-4b04-aaf5-3a7deb8cd005"}], [201, {"squadId": "44248932-0944-4d66-8497-1085080e87f1", "membershipId": "7f7f51c2-8543-4b04-aaf5-3a7deb8cd005"}]]` | 队伍 `44248932-0944-4d66-8497-1085080e87f1`，成员 `7f7f51c2-8543-4b04-aaf5-3a7deb8cd005` |
| last-seat-race | `[[409, {"errorCode": "squad_full"}], [201, {"squadId": "ef18a445-799b-41fb-a2db-e3138950f61d", "membershipId": "ac3cde4e-292a-4344-9a92-f7ea693619a1"}]]` | 队伍 `ef18a445-799b-41fb-a2db-e3138950f61d`，成员 `ac3cde4e-292a-4344-9a92-f7ea693619a1` |
| concurrent-transfer-keeps-one-leader-and-updates-permissions | `[403, 204]` | `66def1cb-e2e8-4f87-8a28-7afeced6d453`: Member→Leader；`cd0f288d-6770-489a-9ddf-281a3f4001d6`: Leader→Member |
| transfer-racing-leave-keeps-one-leader | `[404, 204]` | `17f96757-9683-44da-8139-1a03bdafa23f`: Member→Member（已退出） |

### 邀请码前后数据

| 邀请记录 ID | 签发时到期时间（UTC） | 验收时到期时间 / 撤销时间（UTC） | 加入结果 |
| --- | --- | --- | --- |
| `1039e263-a2a5-4583-9ce6-bdc20898a34b` | 2026-12-16T01:08:10.220069Z | 2026-12-16T01:08:10.220069+00:00 / 2026-12-15T01:08:10.257193+00:00 | 410 / invitation_revoked |
| `92049c7a-f7be-4eda-b856-d5c101466a0e` | 2026-12-16T01:08:09.79268Z | 2026-12-14T01:08:10.146149+00:00 / 2026-12-15T01:08:10.220069+00:00 | 410 / invitation_expired |

## 复跑与 CI

测试文件：`scripts/test-squad-acceptance.py`。复用 `test-squad-memberships.py` 和 `test-squad-invitations.py` 的场景与隔离数据库工具。

```powershell
python scripts/test-squad-acceptance.py
```

默认从当前源码构建 API 并运行，结束后自动删除本次容器和卷。本地已构建候选镜像时可运行：

```powershell
python scripts/test-squad-acceptance.py --api-image habitraid-squad-127:local
```

完整原始数据输出至 `artifacts/squad-acceptance/results.json`：候选 SHA、测试文件哈希、镜像 ID、测试账号、每组 HTTP 调用、邀请码指纹、数据库前后快照、并发返回、故障瞬间回滚快照和清理结果。CI 的 `Squad backend acceptance (127)` 运行同一脚本，上传 `squad-acceptance-127` artifact。

## 失败、复测与回归

未发现需要修改业务代码的缺陷。500 均为测试主动注入：入队回执写入失败时事务无残留，解除故障后同一请求重试成功；转让晋升失败后原队长不变，随后双重转让及转让/退出竞争继续通过。首轮通过后补充故障瞬间数据库快照，最终 12 组完整复跑通过。

设计差异：无。范围依据 SRS §5.6、Design §3.4；本项仅验收后端 API，不包含 Android 双端任务。
