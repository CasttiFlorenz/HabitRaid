# HTTP API 契约

## 路由与数据

业务 API 使用 `/api/v1`。资源路径用小写英文复数，多词路径段用短横线。GET 读取，POST 创建资源或发起操作，PATCH 局部修改，DELETE 删除。登录返回的 `accessToken` 按不透明凭据处理，受保护请求使用 `Authorization: Bearer <token>`。

JSON 字段用 camelCase。标识符用 UUID 字符串，时间点用带 Z 的 UTC ISO 8601 字符串。明确字段是否必填、是否允许 null。请求和响应用独立 DTO，只暴露该用例所需的字段。后端从认证上下文读取本人账号，在数据库查询中限制归属。密码哈希和令牌不得出现在业务响应、日志或测试截图中；登录成功响应只向调用方交付所需凭据。

## F01 邮箱验证码注册（#31）

| 操作 | 请求体 | 成功响应 | 失败响应 |
| --- | --- | --- | --- |
| `POST /api/v1/auth/registration-codes` | `{"email":"reader@example.com"}` | `204`，无正文。前端开始 60 秒重发倒计时。 | 邮箱无效为 `400 invalid_email`；发码过于频繁为 `429`；发信服务不可用为 `503`。 |
| `POST /api/v1/auth/register` | `{"email":"reader@example.com","password":"DemoPass123","code":"042731"}`（示例数据） | `201`，含账号 UUID 字符串 `id` 和规范化的 `email`。注册后调用登录接口获取令牌。 | 输入不合规为 `400 invalid_registration`，验证码无效为 `400 invalid_registration_code`，邮箱已注册为 `409`。 |

`code` 使用六位数字字符串，保留前导零。验证码有效期 10 分钟，重新发码成功后使用最新一封。新账号密码为 8–128 个字符，至少包含一个字母和一个数字。带业务错误码的响应使用 `errorCode` 和 `message`，重复邮箱响应只有 `message`；`429` 和 `503` 可以没有正文。

## F02 登录与本人身份（#35）

| 操作 | 请求 | 成功响应 | 失败响应 |
| --- | --- | --- | --- |
| `POST /api/v1/auth/login` | `{"email":"reader@example.com","password":"DemoPass123"}` | `200`，返回 `tokenType`、`accessToken`、以秒为单位的 `expiresIn` 和 `refreshToken`。访问受保护接口时使用 `accessToken`。 | 凭据错误为 `401`；达到请求速率限制为 `429`。 |
| `GET /api/v1/auth/me` | `Authorization: Bearer <accessToken>`，无请求体 | `200`，返回账号编号和邮箱，例如 `{"id":"a8f2a567-acab-45ca-b886-eac4de999101","email":"reader@example.com"}`。 | 缺少凭据、令牌无效或过期、会话已结束均为 `401`。 |

登录成功后，服务端创建一条 `LoginSessions` 记录，再签发关联到该会话的令牌。本人资料和习惯接口都校验令牌与活跃会话。升级前签发的令牌需要重新登录获取。客户端收到 `401` 时清除本地凭据并回到登录流程。

## F03 创建与读取本人习惯（#42、#43、#59）

这些接口需要 `Authorization: Bearer <accessToken>`。后端从令牌确定账号归属。

| 请求 | 成功响应 |
| --- | --- |
| `POST /api/v1/habits` | `201`，`Location` 指向习惯详情。响应包含习惯资料、日程和首版打卡方案。三份记录在同一事务内写入。 |
| `GET /api/v1/habits/{habitId}` | `200`，返回本人习惯详情，字段同创建响应。 |
| `GET /api/v1/habits` | `200`，沿用 `[{"id":"a8f2a567-acab-45ca-b886-eac4de999101","name":"跑步"}]` 列表结构，按创建时间和 ID 排序。无记录返回 `[]`。 |

### 创建请求

下面的配置表示每周一、三、五跑步 30 分钟，在上海时区的晚上 8 点提醒。

```json
{
  "name": "跑步",
  "requestId": "df7c51ab-67e7-4ce6-8db9-669e1340c111",
  "goal": "提高耐力",
  "visibility": "Private",
  "schedule": {
    "type": "Weekly",
    "weekdays": [1, 3, 5],
    "timeZone": "Asia/Shanghai",
    "reminderTime": "20:00:00"
  },
  "checkInPlan": {
    "method": "Timed",
    "targetDurationSeconds": 1800
  }
}
```

- `name` 去除首尾空白后须为 2–30 个 Unicode 字符。可选的 `goal` 去除首尾空白，空白目标按未填处理。可见性取 `Private`、`Summary`、`Detailed`，省略时用 `Private`。
- `requestId` 为非空 UUID。同账号同 UUID、同一规范化配置重试时返回同一创建结果。用该 UUID 提交另一份合法配置会返回 `409`。
- `schedule` 和 `checkInPlan` 都是必填对象。调用方需要明确提交它们。手动确认也要提交 `{"method":"ManualConfirmation"}`。

| `schedule.type` | 必填字段 | 含义 |
| --- | --- | --- |
| `Weekly` | `weekdays`、`timeZone` | 一周内的有效日期，从周一 `1` 到周日 `7`，至少一天且不能重复。 |
| `Cycle` | `startDate`、`cycleLengthDays`、`cycleDays`、`timeZone` | 起始日期使用 `YYYY-MM-DD`，周期长度为正整数。周期内第 1 天是 `startDate`，各有效天编号须落在周期内且不能重复。 |

两类日程都使用 IANA 时区名和可选的本地 `reminderTime`（`HH:mm:ss`）。只提交所选频率类型适用的字段。日期列表在保存前按升序排列。

| `checkInPlan.method` | 对应配置 |
| --- | --- |
| `ManualConfirmation` | 提交方式即可。 |
| `Timed` | `targetDurationSeconds` 为正整数。 |
| `Count` | `targetCount` 为正整数，`targetUnit` 去除首尾空白后为 1–40 个字符，例如「页」。 |
| `Evidence` | `evidenceType` 为 `Image` 或 `Text`，`evidenceMaxBytes` 为大于零的整数。 |

方案必须有且只有该方式要求的非空设置。日程激活、提醒投递和实际打卡走后续用例。

### 响应和兼容性

详情包含 `id`、`name`、`goal`、`visibility`、`status`、`createdAtUtc`、`schedule` 和 `checkInPlan`。日程含规范化输入、`version` 与 `effectiveFromUtc`，首版方案含规范化输入、`id` 与 `version`。此次创建写入两个第 1 版。示例响应如下。

```json
{
  "id": "a8f2a567-acab-45ca-b886-eac4de999101",
  "name": "跑步",
  "goal": "提高耐力",
  "visibility": "Private",
  "status": "Active",
  "createdAtUtc": "2026-12-10T10:00:00Z",
  "schedule": {
    "version": 1,
    "type": "Weekly",
    "weekdays": [1, 3, 5],
    "startDate": null,
    "cycleLengthDays": null,
    "cycleDays": null,
    "timeZone": "Asia/Shanghai",
    "reminderTime": "20:00:00",
    "effectiveFromUtc": "2026-12-10T10:00:00Z"
  },
  "checkInPlan": {
    "id": "d491b0b5-fb58-4a6f-a962-6f9d964fd101",
    "version": 1,
    "method": "Timed",
    "targetDurationSeconds": 1800,
    "targetCount": null,
    "targetUnit": null,
    "evidenceType": null,
    "evidenceMaxBytes": null
  }
}
```

旧习惯保留已有名称、账号归属及方案，详情中的 `schedule` 为空，`visibility` 为 `Private`。Android 创建接口接线（#45）使用新的请求体，列表接线（#46）继续使用原有响应。

| 失败场景 | 状态及响应 |
| --- | --- |
| 名称或请求编号无效 | `400 invalid_habit_name` 或 `400 invalid_request_id` |
| 目标或可见性无效 | `400 invalid_habit_settings` |
| 日程或打卡方案不合规 | `400 invalid_habit_schedule` 或 `400 invalid_check_in_plan` |
| JSON、日期或 UUID 无法解析 | `400`，先按状态码处理 |
| 缺少有效凭据 | `401` |
| 习惯不存在或属于其他账号 | `404` |
| 同一请求编号提交不同配置 | `409 habit_request_conflict` |
| 保存失败 | `5xx`，整个创建事务回滚。重试复用同一请求编号。 |

业务错误返回 `errorCode` 和 `message`。示例为 `{"errorCode":"invalid_check_in_plan","message":"Provide a check-in method and its required settings."}`。

## F04 退出当前登录身份（#48）

`POST /api/v1/auth/logout`。发送当前令牌的 `Authorization: Bearer <accessToken>`，请求体为空。服务端记录该会话的结束时间，同账号的其他会话仍可使用。

| 响应 | 含义与客户端动作 |
| --- | --- |
| `204`，无正文 | 当前会话已结束。清除本地凭据和账号页面状态，返回登录页。 |
| `401`，无正文 | 缺少有效令牌，或会话已失效。已结束的令牌重试退出也会得到这个响应。清除本地凭据，返回登录页。 |
| `5xx` 或无 HTTP 响应 | 客户端无法确认服务端是否已结束会话。网络恢复后可用原凭据重试。收到 `204` 或 `401` 后完成本地退出处理。 |

验证顺序为登录（`200`）→ 退出（`204`）→ 用原令牌请求 `GET /api/v1/auth/me`（`401`）→ 再登录并用新令牌请求本人资料（`200`）。原令牌访问习惯列表或创建接口也会收到 `401`。新会话仍能看到该账号原有习惯。

## 失败与兼容性

| 状态 | 适用情况 | 调用方动作 |
| --- | --- | --- |
| 400 | 空名称、缺少必填字段、格式错误 | 保留输入，提示修改 |
| 401 | 缺少有效凭据或登录失败 | 登录时提示重试；受保护页面回到登录流程 |
| 403 / 404 | 已认证但无操作权限 / 资源不存在或按归属不可见 | 显示相应提示；本人私有资源按归属查询，未找到统一返回 404 |
| 409 | 唯一约束、幂等内容或版本冲突 | 根据错误类型提示修改或刷新 |
| 429 / 5xx | 请求受限 / 服务异常 | 显示可重试状态，写入重试复用 requestId |

新增业务错误使用稳定的 errorCode 和可读 message，例如 `{"errorCode":"invalid_habit_name","message":"请输入习惯名称"}`。版本冲突在允许读取该资源时附 currentVersion。现有认证接口部分错误仅有 message，401 可能无正文；客户端先处理状态码。已发布字段改名、改变类型或将可选字段改为必填时，提供兼容期或新增版本。接口 PR 附一份成功、一份失败的脱敏请求响应，标清已验证的状态码。
