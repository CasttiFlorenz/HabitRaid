# HTTP API 契约

## 路由与数据

Android 五类页面复用的读取路由、字段、错误及重开读回顺序见 [#129 读取接口联调契约](ANDROID_READ_CONTRACTS.md)。

小队副本选项、备战保存与读回、本人参战确认和取消见 [F08 备战接口](RAID_PREPARATION.md)。选人使用成员关系编号。更新时同时核对备战编号和版本。

小队列表、详情、成员、修改、解散及权限矩阵见 [Squads 接口](../../server/HabitRaid.Api/Modules/Squads/README.md)。小队资料与本人资料使用独立返回模型。

业务 API 使用 `/api/v1`。资源路径用小写英文复数，多词路径段用短横线。GET 读取，POST 创建资源或发起操作，PATCH 局部修改，DELETE 删除。登录返回的 `accessToken` 按不透明凭据处理，受保护请求使用 `Authorization: Bearer <token>`。

JSON 字段用 camelCase。标识符用 UUID 字符串，时间点用带 Z 的 UTC ISO 8601 字符串。明确字段是否必填、是否允许 null。请求和响应用独立 DTO，只暴露该用例所需的字段。后端从认证上下文读取本人账号，在数据库查询中限制归属。密码哈希和令牌不得出现在业务响应、日志或测试截图中；登录成功响应只向调用方交付所需凭据。

## F01 邮箱验证码注册（#31）

| 操作 | 请求体 | 成功响应 | 失败响应 |
| --- | --- | --- | --- |
| `POST /api/v1/auth/registration-codes` | `{"email":"reader@example.com"}` | `204`，无正文。前端开始 60 秒重发倒计时。 | 邮箱无效为 `400 invalid_email`；发码过于频繁为 `429`；发信服务不可用为 `503`。 |
| `POST /api/v1/auth/register` | `{"email":"reader@example.com","password":"DemoPass123","code":"042731"}`（示例数据） | `201`，含账号 UUID 字符串 `id` 和规范化的 `email`。注册后调用登录接口获取令牌。 | 输入不合规为 `400 invalid_registration`，验证码无效为 `400 invalid_registration_code`，邮箱已注册为 `409`。 |

`code` 使用六位数字字符串，保留前导零。验证码有效期 10 分钟，重新发码成功后使用最新一封。新账号密码为 8–128 个字符，至少包含一个字母和一个数字。带业务错误码的响应使用 `errorCode` 和 `message`，重复邮箱响应只有 `message`；`429` 和 `503` 可以没有正文。

## F02 登录、续期与本人身份（#35、#88）

| 操作 | 请求 | 成功响应 | 失败响应 |
| --- | --- | --- | --- |
| `POST /api/v1/auth/login` | `{"email":"reader@example.com","password":"DemoPass123"}` | `200`，返回下述令牌响应。 | 凭据错误为 `401`；达到请求速率限制为 `429`。 |
| `POST /api/v1/auth/refresh` | `{"refreshToken":"<已脱敏>","requestId":"df7c51ab-67e7-4ce6-8db9-669e1340c111"}`，两个字段均必填。 | `200`，返回新访问令牌及轮换后的刷新令牌。 | 缺少请求编号或使用全零 UUID 为 `400 invalid_request_id`；JSON 或 UUID 格式无效为 `400`；刷新凭据无效、旧凭据重放或会话结束为 `401 invalid_refresh_token`；限流为 `429`。 |
| `GET /api/v1/auth/me` | `Authorization: Bearer <accessToken>`，无请求体 | `200`，返回本人资料和展示物品，保留原有 `id` 与 `email`。 | 缺少凭据、令牌无效或过期、会话已结束均为 `401`。 |

登录和续期响应都包含 `tokenType`（`Bearer`）、`accessToken`、`refreshToken`、`expiresIn`（访问令牌剩余秒数）、`accessExpiresAt` 和 `sessionExpiresAt`（UTC 时间）。访问令牌用于受保护接口，最长有效两小时。设备会话从首次登录起有固定的 30 天截止时间。续期签发新的访问令牌，但其有效期受原会话截止时间限制。

续期接口只需要刷新令牌和请求编号。客户端为每次轮换生成随机 UUID，同一设备的并发调用共用一次刷新。网络超时或响应丢失时，保留原刷新令牌和请求编号并重试。如果轮换已在服务端完成，两分钟内复用原令牌和相同请求编号可取回同一替换令牌，只要替换令牌尚未被再次轮换。使用旧令牌和不同请求编号会收到 `401`。成功后一起替换两枚令牌。遇到网络故障或限流可稍后重试，刷新接口返回 `401` 时清除凭据并重新登录。

本人资料和习惯接口均校验访问令牌与活跃会话。此次升级前已签发的访问令牌沿用原截止时间，旧刷新令牌无法续期，访问令牌到期后需重新登录一次。

### 本人资料与装饰（#93、#94、#95、#120）

`PUT /api/v1/auth/me` 使用当前会话更新本人资料。请求包含 `nickname`、`avatar` 和可选的 `timeZone`。昵称去除首尾空白后须为 2–20 个字符，按不区分大小写的数据库键保持唯一。头像使用 1–64 字符的资源键，以小写字母开头，允许小写字母、数字和下划线。昵称和头像传 `null` 可清空。全体账号固定使用北京时间（UTC+08:00）。兼容旧客户端提交的 `UTC` 和符合格式的 IANA 时区，无论提交或省略，服务端统一按 `Asia/Shanghai` 处理，客户端不提供时区选择。

成功返回 `204`，使用 `GET /api/v1/auth/me` 读回结果。输入校验失败返回 `400`，错误码为 `invalid_nickname`、`invalid_avatar` 或 `invalid_time_zone`（兼容字段格式不正确）。重名返回 `409 nickname_taken`，会话无效返回 `401`。所有字段以同一次数据库更新提交。

`GET /api/v1/auth/me` 从会话确定账号，忽略传入的其他账号标识。无资料的旧账号返回下列缺省值。注册仍只返回 id 与 email。邮箱、时区、等级及个人持有清单仅供本人查看。

```json
{
  "id": "a8f2a567-acab-45ca-b886-eac4de999101",
  "email": "reader@example.test",
  "nickname": null,
  "avatar": null,
  "timeZone": "Asia/Shanghai",
  "level": 1,
  "avatarFrame": {"id": "default", "name": "基础头像框", "resource": "frame_default"},
  "medals": [],
  "experience": 0,
  "experienceInLevel": 0,
  "experienceRequiredForLevelUp": 10,
  "experienceRemainingForLevelUp": 10,
  "isMaxLevel": false
}
```

nickname 和 avatar 可以为空。头像是公开资源键，不接收文件路径。头像框和勋章的 resource 是 Android drawable 名，客户端按白名单解析。未知头像框显示基础框，未知勋章保留文字。medals 按物品 ID 升序返回。小队成员展示仅可使用昵称和头像等公开字段。

| 展示 | id | name | resource |
| --- | --- | --- | --- |
| 头像框 | tide | 潮汐 | frame_tide |
| 头像框 | leaf | 新叶 | frame_leaf |
| 勋章 | first | 第一次打卡 | medal_first |
| 勋章 | streak | 七日坚持 | medal_streak |

在 CI 同款一次性 Compose 环境设置 `RESEND_API_KEY` 和 `COMPOSE_PROJECT_NAME` 后运行 `python scripts/test-profile.py`。脚本为两个新测试账号写入上述数据，分别展示 7 级、潮汐与两枚勋章，以及 3 级、新叶与七日坚持。Android 登录后点击“查看本人资料”展示等级和装饰。资料编辑与发奖流程独立交付。

### 本人等级与升级进度（#162）

客户端用 `experienceInLevel` 和 `experienceRequiredForLevelUp` 绘制进度条。当 `isMaxLevel` 为 `true` 时显示满级。接口返回已入账的等级，并用最新发布的经验规则计算进度。规则调整后，累计经验低于已获等级门槛时，本级进度为 0，剩余经验仍按下一等级门槛减去实际累计经验计算。旧等级超过现行上限时，按现行最高级门槛计算本级经验。用户仅可编辑昵称和头像。

| 字段 | JSON 类型 | 含义与缺省值 |
| --- | --- | --- |
| `level` | 整数 | 当前等级，缺少成长记录时为 1。 |
| `experience` | 64 位整数 | 累计经验点数，缺少成长记录时为 0。 |
| `experienceInLevel` | 64 位整数 | 超过当前等级门槛的经验点数，最低为 0。未满级时最多为本级门槛差。 |
| `experienceRequiredForLevelUp` | 64 位整数或 `null` | 本级到下一级的门槛差，单位为经验点。满级为 `null`。 |
| `experienceRemainingForLevelUp` | 64 位整数或 `null` | 下一等级累计经验门槛与当前累计经验的差值，最低为 0。满级为 `null`。 |
| `isMaxLevel` | 布尔值 | 当前已达到或超过规则的等级上限。 |

请求使用 `GET /api/v1/auth/me`，携带 `Authorization: Bearer <已脱敏>`。缺少或使用无效凭据时返回 `401`，响应体为空。上一节的 `200` 是默认规则下的新账号示例。以下两个 `200` 采用验收规则，2 级和 3 级的累计经验门槛为 100 和 250，3 级封顶。

```json
{
  "id": "a8f2a567-acab-45ca-b886-eac4de999101",
  "email": "reader@example.test",
  "nickname": null,
  "avatar": null,
  "timeZone": "Asia/Shanghai",
  "level": 2,
  "avatarFrame": {"id": "default", "name": "基础头像框", "resource": "frame_default"},
  "medals": [],
  "experience": 140,
  "experienceInLevel": 40,
  "experienceRequiredForLevelUp": 150,
  "experienceRemainingForLevelUp": 110,
  "isMaxLevel": false
}
```

```json
{
  "id": "a8f2a567-acab-45ca-b886-eac4de999101",
  "email": "reader@example.test",
  "nickname": null,
  "avatar": null,
  "timeZone": "Asia/Shanghai",
  "level": 3,
  "avatarFrame": {"id": "default", "name": "基础头像框", "resource": "frame_default"},
  "medals": [],
  "experience": 250,
  "experienceInLevel": 0,
  "experienceRequiredForLevelUp": null,
  "experienceRemainingForLevelUp": null,
  "isMaxLevel": true
}
```

每个 API 实例为续期单独提供每分钟 60 次请求额度。发验证码、注册和登录继续共用原有的每分钟 60 次额度。某组超额时该组返回 `429`，另一组仍可使用自己的额度。

## F03 习惯创建与列表（#42、#43）

两个接口都需要 `Authorization: Bearer <accessToken>`。账号归属从凭据读取。列表按创建时间、ID 升序排列。

| 请求 | 成功响应 |
| --- | --- |
| `POST /api/v1/habits` | `201`，返回下方习惯对象。一次提交同时保存习惯和第 1 版手动确认方案。同账号同一 UUID、同一规范化名称重试仍返回 `201` 和同一个对象。 |
| `GET /api/v1/habits` | `200`，响应体为习惯对象数组，例如 `[{"id":"a8f2a567-acab-45ca-b886-eac4de999101","name":"每天读书"}]`。没有习惯时返回 `[]`。 |

创建请求示例。名称去除首尾空白后须为 2–100 个 Unicode 字符，`requestId` 须为非空 UUID。

```json
{"name":"每天读书","requestId":"df7c51ab-67e7-4ce6-8db9-669e1340c111"}
```

创建响应示例。两字段都是 JSON 字符串，`id` 是习惯 UUID，`name` 是规范化后的名称。

```json
{"id":"a8f2a567-acab-45ca-b886-eac4de999101","name":"每天读书"}
```

| 失败场景 | 状态及响应 |
| --- | --- |
| 名称不合规 | `400`，`{"errorCode":"invalid_habit_name","message":"Habit name must contain 2–100 characters."}` |
| 缺少 requestId 或使用全零 UUID | `400`，`{"errorCode":"invalid_request_id","message":"Provide a non-empty requestId UUID."}` |
| JSON 或 UUID 格式无法解析 | `400`，先按状态码处理 |
| 缺少或持有无效凭据 | `401`，响应体为空 |
| 同一请求编号提交不同名称 | `409`，`{"errorCode":"habit_request_conflict","message":"This requestId was used with a different name."}` |
| 保存或数据库异常 | `5xx`，保留输入，同一次操作复用请求编号重试 |

客户端为一次业务写入生成 requestId，同次写入超时重试复用它，用户发起另一笔写入时生成新值。涉及方案版本的修改另传 expectedVersion。服务端对相同身份、操作、requestId 和内容的重试返回原业务结果；同一标识被用于不同内容时返回 409。

## F06 正式打卡方案（#97）

使用 `Authorization: Bearer <accessToken>` 访问 `/api/v1/habits/{habitId}/check-in-plan`。GET 读取当前生效版本，可用 ISO 8601 时间参数 `atUtc` 查询指定时点有效的版本。只读本人习惯。

PUT 提交新的配置，`requestId` 为非空 UUID，`expectedVersion` 为目前读取的版本，`weeklyTargetDays` 为 1–7。计数方案使用 `method: "count"`，填写 1–100000 的 `targetCount`。新方案固定使用“次”。客户端应省略 `unit`，旧客户端显式传入的合法单位（去除首尾空白后 1–40 字符）统一按“次”处理，包括请求重放。历史版本及其原始请求的重放结果保持不变。计时方案使用 `method: "timed"`，将界面选择的时、分、秒换算为整数秒后填写 `targetDurationSeconds`，范围 60–86400，不能携带非空计数单位。

```json
{"requestId":"df7c51ab-67e7-4ce6-8db9-669e1340c111","expectedVersion":1,"method":"count","weeklyTargetDays":3,"targetCount":10}
```

GET 和 PUT 成功均返回 `200`，包含 `id`、`habitId`、`version`、`method`、`weeklyTargetDays`、`targetCount`、`targetDurationSeconds`、`unit` 和 `effectiveAtUtc`。旧的初始化方案可返回 `ManualConfirmation`，周目标为 `null` 时表示未配置。保存生成新版本并立即生效，原版本保留。

配置无效返回 `400`，未登录返回 `401`，习惯或该时点的方案不可见返回 `404 plan_not_found`。相同请求编号与相同配置重试返回原版本，编号重用且配置不同返回 `409 plan_request_conflict`，版本过期返回 `409 plan_version_conflict`。

## F04 退出当前登录身份（#48）

`POST /api/v1/auth/logout`。发送当前令牌的 `Authorization: Bearer <accessToken>`，请求体为空。成功返回 `204`，当前会话的访问令牌和刷新令牌均失效。同账号的其他会话仍可使用。

| 响应 | 含义与客户端动作 |
| --- | --- |
| `204`，无正文 | 当前会话已结束。清除本地凭据和账号页面状态，返回登录页。 |
| `401`，无正文 | 缺少有效令牌，或会话已失效。已结束的令牌重试退出也会得到这个响应。清除本地凭据，返回登录页。 |
| `5xx` 或无 HTTP 响应 | 客户端无法确认服务端是否已结束会话。网络恢复后可用原凭据重试。收到 `204` 或 `401` 后完成本地退出处理。 |

验证顺序为登录（`200`）→ 退出（`204`）→ 用原令牌请求 `GET /api/v1/auth/me`（`401`）→ 再登录并用新令牌请求本人资料（`200`）。原令牌访问习惯列表或创建接口也会收到 `401`。新会话仍能看到该账号原有习惯。

## 个人模型配置

登录后可对 `/api/v1/agent-settings` 使用 GET、PUT 和 DELETE。成功均返回 200，响应包含 `baseUrl`、`defaultBaseUrl`、`model`、`defaultModel`、`hasPersonalKey` 与 `isDefault`。未配置时返回的默认网关和模型仅供填表，没有共享密钥。响应禁止缓存，密钥不回显。

- PUT 提交 `baseUrl`、`model`、`apiKey`。网关使用公网 HTTPS 基址，不附加 `/chat/completions`、查询参数、片段或凭据。模型名限 1 至 128 个字符，以英文字母或数字开头，其余可含 `._:/-`，不得填入 URL。
- 首次保存必须提供密钥。保留同一网关时可留空沿用已有密钥。更换网关需提供新密钥。缺少密钥分别返回 `400 personal_key_required` 和 `400 new_key_required`，格式错误返回 `400 invalid_agent_settings`。
- DELETE 清除个人设置。未配置时生成习惯建议返回 `400 agent_settings_required`，手动配置及查询历史报告不受影响。

## Agent 草稿生成与确认（#105、#106）

计数建议固定使用“次”。请求可省略 `unit`。旧客户端指定的单位不传给模型，模型返回的计数单位也统一规范为“次”。现存历史记录仍返回原单位。

预览与草稿生成共用动态检索。后端先让配置的模型从目标中提取通用英文主题词，校验后用于 Crossref 公开文献查询。检索请求不附带原始表单、身份或偏好，主题词本身可能反映习惯类别。服务端将匹配资料作为独立上下文交给模型。未获得可用资料时继续生成试行方案。整个流程共享 55 秒预算，最多调用两次模型。

新建习惯尚未保存时使用 `POST /api/v1/agent-drafts/preview`，携带 Bearer、非空 `requestId`、必填 `goal`，以及可选 preferences/preferredMethod/unit。成功为 `200 {recommendation}`，字段与已有草稿建议相同；输入无效 400，无效会话 401，模型失败或输出不合规 503，沿用 errorCode 和手动配置回退。此预览不写入习惯、方案、任务或草稿。Android 将建议回填至可编辑表单，用户保存时才创建习惯并提交最终方案，退出预览不保存。已有习惯的原样草稿可用确认接口。编辑后的方案通过 PUT 提交最终值，使用草稿对应的正式方案版本做乐观锁，保存成功后原待审草稿失效。校验失败不改变正式方案或草稿状态。

本人可向 `POST /api/v1/agent-drafts/{draftId}/confirm` 或同路径的 `reject` 发送 `requestId` 和 `expectedPlanVersion`。确认仅生成一版，拒绝不激活。重试、24 小时有效期和错误码见 [Agent 决策契约](../../server/HabitRaid.Api/Modules/Agent/README.md#草稿时效与权限)。

受保护接口与请求示例见 [Agent 模块说明](../../server/HabitRaid.Api/Modules/Agent/README.md)。`POST /api/v1/habits/{habitId}/agent-drafts` 只接受本人活跃习惯；必须提交非空 `requestId`，可选 `goal`、`preferences`、`preferredMethod`（`count`、`timed` 或 `review`）与 `unit`。成功返回草稿 ID、状态、习惯正式方案版本、规则版本、生成时间，以及方法、每周目标天数、每日次数或时长、单位、完成条件、证据说明、提醒建议、风险和推荐理由。草稿状态为 `PendingConfirmation`，生成接口不激活正式方案。

`GET /api/v1/agent-drafts/{draftId}` 与 `GET /api/v1/habits/{habitId}/agent-drafts/pending` 按本人身份过滤。重复请求编号和相同输入返回原草稿，不同输入返回 409。预览与生成单次模型等待上限均为 55 秒，超时返回 503 和 `model_timeout`。重复提交仍在生成的请求时，任务创建后 70 秒内返回 202 和 `generation_in_progress`，超过 70 秒仍未完成则返回 503 和 `generation_interrupted`。超时、模型不可用和无效输出均带稳定 `errorCode` 和 `fallback: manual_or_template`。没有本人草稿返回 404。客户端保留输入与可编辑的目标字段。

## 账号找回密码与注销（#117）

下列路径均以 `/api/v1/auth` 开头。注销状态的账号从 Bearer 会话取出。

| 方法与路径 | 请求 | 成功返回 | 其他返回 |
| --- | --- | --- | --- |
| `POST /password-reset-requests` | `{email}` | `202`，空响应。存在账号时异步发送密码重置邮件 | `429` 限流 |
| `POST /password-resets` | `{token,newPassword}` | `204`，撤销该账号所有会话 | `400 invalid_password_reset`，用于无效、已使用、过期 token 或不符合注册规则的密码。另有 `429` 限流 |
| `GET /account-deletion` | Bearer | `200`，返回注销状态 | `401` 无效会话 |
| `POST /account-deletion` | Bearer 与 `{password}` | `200`，返回 30 天截止时间。重复申请返回同一截止时间 | `401` 无效会话或密码，`409` 已到期，`429` 限流 |
| `POST /account-deletion/cancel` | Bearer 与 `{password}` | `200`，返回取消后的状态。可重试 | `401` 无效会话或密码，`409` 已到期，`429` 限流 |

重置链接中的 token 有效期为 10 分钟，放在 HTTPS 重置页的 fragment 中（`#token=...`）。客户端只将 token 交给密码重置接口。相同邮箱一分钟内最多创建一个重置链接，以最新签发的链接为准。

注销响应包括 `status`（`none`、`pending`、`cancelled`、`due`）、可空的 UTC 时间 `deadlineUtc` 和布尔值 `canCancel`。到期后的 `409` 返回相同结构。注销完成后原会话和账号均失效。

## F06 次数打卡（#315）

### 逐次累计与今日进度

新客户端每点击一次向 `POST /api/v1/habits/{habitId}/check-ins` 提交 `{ "requestId": "UUID", "planVersion": 2, "count": 1, "increment": true }`，不传单位或计时 ID。首次返回 201，重试需保持原编号和参数，返回 200 与第一次结果。新增点击须换编号，错误复用编号返回 409 `check_in_request_conflict`。增量模式提交其他数量或单位返回 400 `invalid_count_input`。

按习惯、方案版本和北京日期分别累计。未达标时返回 `status=InProgress`、累计 `actualValue`、目标 `targetValue`、`pointsAwarded=0`，响应的 `id` 仅标识进度快照，不进入打卡历史，不可撤回，不计入周达标或结算。达标时返回 `status=Valid`，事务内创建有效打卡和收入。当天继续点击返回 409 `daily_check_in_exists`。

`GET /api/v1/check-ins/today` 需要本人登录，返回 200 数组，元素字段为 `habitId, planVersion, checkInDate, actualValue, targetValue, completed`。只含有正式目标的活跃习惯，计时值为秒。以服务端读取时刻计算未过期计时的已用时长，暂停期间不累加。若当天已达标，优先返回原打卡版本和目标。进度条按实际值除以目标值并限制在 0 到 100%，完成与否看 `completed`。

### 旧版整次提交

`POST /api/v1/habits/{habitId}/check-ins` 只需提交 `requestId`、`planVersion`、`count`。包括旧方案在内，省略 `unit` 或传 null 时均自动采用该版本的单位。重放以原记录为准，不读取新版本单位，也不重复发点。旧客户端显式提交的单位不匹配时首次返回 `400 check_in_unit_mismatch`，相同请求编号重放时返回 `409 check_in_request_conflict`。历史响应继续返回原值供兼容读取，Android 次数界面只显示数量。详见[打卡模块](../../server/HabitRaid.Api/Modules/CheckIns/README.md)。

## F06 每周达标进度（#123）

`GET /api/v1/habits/{habitId}/weekly-progress` 需要有效 Bearer 和活跃会话；默认读取本周。可选 `date=YYYY-MM-DD` 选择该日期所在周，支持历史周。只读取本人习惯，访问他人或不存在的习惯返回 `404 habit_not_found`；未登录或退出后为 `401`。

成功返回 HTTP 200，示例：

```json
{"habitId":"a8f2a567-acab-45ca-b886-eac4de999101","start":"2026-12-07","endExclusive":"2026-12-14","timeZone":"Asia/Shanghai","planVersion":2,"targetDays":3,"achievedDays":2,"targetMet":false,"today":"2026-12-14","todayAchieved":false}
```

- `start` 包含，`endExclusive` 不包含，按北京时间（UTC+08:00）自然日、周一开周。`date` 用于选择周，不是任意时点的历史快照。
- `planVersion` 是该周查询采用的正式方案版本。当前周选择查询时已生效的最新版本；周中修改目标沿用正式方案立即生效规则。历史周选该周结束时刻之前的最后版本，后续周的修改不影响历史周目标。
- `targetDays` 是所选方案的每周目标，1–7。无方案时 `planVersion`、`targetDays` 为 null；初始化方案未配置目标时目标为 null，`targetMet` 为 false。
- `achievedDays` 是本习惯、本人、该周范围内有效（`Valid`）打卡的不同日期数；不统计撤回（`Withdrawn`）或未来日期。同日重复操作不增加天数。沿用现有完整单次提交规则，不在此查询中累加未达标的次数或时长。
- `targetMet` 表示目标已配置且 `achievedDays >= targetDays`。`today` 是服务器按北京时间计算的日期；`todayAchieved` 表示今天在所查询周内且存在有效打卡，历史周始终为 false。
- 当前周之后的周返回 `400 future_week_not_supported`，格式无效的日期返回 `400`。当前周内的将来日期仍选择当前周。历史周从有效记录实时汇总，旧版已撤回的记录不计入进度。

按 D08，打卡与副本共享北京时间日界，账号资料时区不改变日期归属。历史周以北京时间下周一 00:00 为排他截止时刻。查询在同一可重复读事务内取得方案和达标日期，不修改打卡、方案或行动点。

单元测试和隔离 PostgreSQL 的实际结果见[每周达标进度验收](../testing/每周达标进度验收/report.md)。

## F06 打卡历史与行动点查询（#103）

以下 GET 接口均要求有效 Bearer 与活跃设备会话，账号由服务端从凭据取得，不接受账号编号选择其他人的数据。未登录、无效凭据、退出或会话过期均返回 `401`。

| 路径 | 成功响应 |
| --- | --- |
| `/api/v1/check-ins/{checkInId}` | `200 { checkIn, plan, habitName }`。新记录返回提交时习惯名，旧记录回退到最后保存的名称。不存在或属于他人统一返回 `404 check_in_not_found`。 |
| `/api/v1/check-ins?page=1&pageSize=20&habitId=<可选UUID>` | `200 { items, page, pageSize, totalCount, hasMore }`；每项与详情结构相同。指定不存在或他人的习惯返回 `404 habit_not_found`。 |
| `/api/v1/action-points/balance` | `200 { "balance": 5 }`，返回当前余额；尚未入账的账号返回 0。 |
| `/api/v1/action-points/ledger?page=1&pageSize=20` | `200 { items, page, pageSize, totalCount, hasMore }`。每笔含流水 `id`、来源 `sourceId`、`checkInId`、`direction`、`amount`、`ruleVersion`、`reason` 和 `postedAtUtc`。副本支出也包含 `raidRunId` 和 `raidActionId`。 |

`checkIn` 保持打卡提交响应的字段：`id`、`habitId`、`planVersion`、`checkInDate`、`submittedAtUtc`、`status`、`method`、`actualValue`、`targetValue`、`unit`、`timerId`、`completionRatio`、`week`、`pointsAwarded`、`actionPointBalance`、`ruleVersion`。`week` 含 `start`、`endExclusive`、`targetDays`、`achievedDays` 和 `targetMet`；其中周进度和 `actionPointBalance` 是提交时快照。`status` 返回记录当前状态（`Valid` 或 `Withdrawn`），历史列表保留两种状态。

`plan` 根据记录的 `habitId + planVersion` 关联保存时的正式方案，含 `id`、`habitId`、`version`、`method`、`weeklyTargetDays`、`targetCount`、`targetDurationSeconds`、`unit` 和 `effectiveAtUtc`。方法使用数据库记录值 `Count` / `Timer`。计数方案的时长字段为 null，计时方案的次数和单位为 null；`timerId` 在计数记录中为 null。修改方案后旧记录仍展示原目标、单位、周目标及生效时间。时间点为 UTC。计数和计时均按提交完成时的北京时间确定日期。

分页从 1 开始，默认 `page=1`、`pageSize=20`，大小允许 1–100；页码须为正整数且 `(page-1)*pageSize` 不得超过 32 位有符号整数上限。违反范围返回 `400 invalid_pagination`；非整数、无效 UUID 等参数绑定错误为 `400`。空结果和超出末页均返回 `items: []`、真实 `totalCount` 和 `hasMore: false`。

历史按 `submittedAtUtc DESC, id DESC` 排序，流水按 `postedAtUtc DESC, id DESC` 排序。每次分页请求用同一 PostgreSQL 可重复读事务取得总数和列表；不同请求之间新增记录可能使 offset 页偏移，调用方刷新时从第一页重载。响应不暴露账号标识、请求幂等标识或认证凭据。

失败响应示例：`{"errorCode":"check_in_not_found","actualValue":null,"targetValue":null,"completionRatio":null}`（HTTP 404）。查询校验沿用 CheckIns 模块错误结构。

成功响应及数据库逐字段样例见[打卡历史与行动点查询验收](../testing/打卡历史与行动点查询验收/report.md)。

### 本人副本记录

`GET /api/v1/raid-runs/records?page=1&pageSize=20` 合并本人行动和本人参与的副本结算，返回 200 和 `{ items, page, pageSize, totalCount, hasMore }`。沿用上述分页范围及错误码。每项含 `id, raidRunId, squadName, occurredAtUtc, kind, actionKind, pointCost, effectAmount, outcome, phase, contribution`。按时间倒序，同一时间结算优先，再按 ID 倒序。未认证返回 401。

- `kind=action` 使用本人行动 ID，`actionKind` 为 attack、defense、support 或 rescue，`pointCost` 表示消耗，`effectAmount` 表示效果，`contribution` 为本次贡献变化。outcome、phase 为空。
- `kind=settlement` 使用场次 ID 和结束时间，以冻结贡献表限制可见性。outcome、phase 沿用历史报告枚举，contribution 为本人整场总贡献，actionKind 为空，消耗和效果为零。只需结算时继续使用原游标接口。

### 行动点流水来源（#174）

客户端按 `reason` 区分三类流水。`sourceId` 是可追溯的业务记录 UUID，流水自身由 `id` 唯一标识。同一打卡的发点和冲销共用一个来源编号。

| `reason` | `direction` | `sourceId` | 相关字段 |
| --- | --- | --- | --- |
| `CheckInCompleted` | `Credit` | 打卡 UUID | `checkInId` 为该打卡 UUID |
| `CheckInWithdrawn` | `Debit` | 被撤回的打卡 UUID | `checkInId` 为该打卡 UUID |
| `RaidAction` | `Debit` | 副本行动 UUID | `checkInId` 为 JSON `null`，另返回场次 `raidRunId` 和行动 `raidActionId` |

`amount` 为正整数，单位是行动点。对账时收入加、支出减。`postedAtUtc` 是该笔入账的 UTC 时间，`ruleVersion` 为入账规则版本。旧流水从原有来源字段计算 `sourceId`。

`GET /api/v1/action-points/ledger` 带有效的 `Authorization: Bearer <已脱敏>` 时返回 `200 OK`。下例两笔收入各 1 点，一笔用于副本、另一笔被撤回，净额为 0。UUID 为脱敏示例。

```json
{
  "items": [
    {"id":"50000000-0000-4000-8000-000000000004","checkInId":"10000000-0000-4000-8000-000000000002","sourceId":"10000000-0000-4000-8000-000000000002","direction":"Debit","amount":1,"ruleVersion":1,"reason":"CheckInWithdrawn","postedAtUtc":"2026-12-18T11:05:00Z"},
    {"id":"50000000-0000-4000-8000-000000000003","checkInId":null,"sourceId":"20000000-0000-4000-8000-000000000001","raidRunId":"30000000-0000-4000-8000-000000000001","raidActionId":"20000000-0000-4000-8000-000000000001","direction":"Debit","amount":1,"ruleVersion":1,"reason":"RaidAction","postedAtUtc":"2026-12-18T11:00:00Z"},
    {"id":"50000000-0000-4000-8000-000000000002","checkInId":"10000000-0000-4000-8000-000000000002","sourceId":"10000000-0000-4000-8000-000000000002","direction":"Credit","amount":1,"ruleVersion":1,"reason":"CheckInCompleted","postedAtUtc":"2026-12-18T10:15:00Z"},
    {"id":"50000000-0000-4000-8000-000000000001","checkInId":"10000000-0000-4000-8000-000000000001","sourceId":"10000000-0000-4000-8000-000000000001","direction":"Credit","amount":1,"ruleVersion":1,"reason":"CheckInCompleted","postedAtUtc":"2026-12-18T10:00:00Z"}
  ],
  "page": 1,
  "pageSize": 20,
  "totalCount": 4,
  "hasMore": false
}
```

新账号的同一请求返回 `200 OK` 和 `{"items":[],"page":1,"pageSize":20,"totalCount":0,"hasMore":false}`。省略凭据或使用无效凭据时返回 `401 Unauthorized`，响应体为空。

### 历史冲销记录

不再提供撤回打卡的 HTTP 路由。旧版已产生的 Withdrawn 记录及 CheckInWithdrawn 流水按原样保留。删除习惯不撤销打卡或扣回已入账点数。

### 本人已获得的装饰物品（#232）

`GET /api/v1/auth/me/items` 要求有效 Bearer 会话，服务端从会话确定账号。成功返回 `200 { "items": [...] }`，按物品编号稳定排序。未登录、无效凭据或已撤销会话返回 `401`。

| 字段 | 含义 |
| --- | --- |
| `id` | 稳定物品编号 |
| `category` | `avatarFrame`（头像框）或 `medal`（勋章） |
| `name`、`resource` | 显示名称及资源键 |
| `equipped` | 是否为当前佩戴的头像框，勋章为 false |
| `sourceRaidRunIds` | 已登记该物品奖励来源的场次编号数组，旧库存无来源时为空 |

示例中，用户原有潮汐头像框和第一次打卡勋章，本次获得新叶，并在两场胜利中均获得新叶。当前佩戴选择仍是潮汐。

```json
{
  "items": [
    {"id":"first","category":"medal","name":"第一次打卡","resource":"medal_first","equipped":false,"sourceRaidRunIds":[]},
    {"id":"leaf","category":"avatarFrame","name":"新叶","resource":"frame_leaf","equipped":false,"sourceRaidRunIds":["10000000-0000-4000-8000-000000000001","10000000-0000-4000-8000-000000000002"]},
    {"id":"tide","category":"avatarFrame","name":"潮汐","resource":"frame_tide","equipped":true,"sourceRaidRunIds":[]}
  ]
}
```

`PUT /api/v1/auth/me/avatar-frame` 仅操作本人头像框，需有效会话。提交 `{"frameId":"tide"}` 或 `{"frameId":"leaf"}` 佩戴已有物品，提交 `{"frameId":null}` 卸下。成功和原样重试均返回 204，无响应体。缺少字段、非字符串、空串、未知 ID、勋章或基础框 ID 返回 400 `invalid_avatar_frame`，未拥有指定头像框返回 403 `avatar_frame_not_owned`。操作不会改变经验、等级、所有权或物品来源。保存后重新读取本人资料、物品及当前小队成员。

新账号或没有获得过物品的旧账号返回 `{"items":[]}`。免费基础框仍由 `GET /api/v1/auth/me` 返回。该接口仅查询，`GET /api/v1/auth/me` 的头像框字段继续表示正在佩戴的物品。

### 本人参战历史（#238）

`GET /api/v1/raid-runs/history?pageSize=20&cursor=<可选>` 需要有效 Bearer 会话。返回 `{items,nextCursor}`，每条含 `raidRunId`、`squadId`、`squadName`、`endedAtUtc`、`outcome`、`phase`。结果为 Victory、Wipe 或 Timeout，结算阶段为 Pending、Processing、Failed 或 Completed。队伍摘要来自开战快照，权限来自冻结参战名单。退队后可查本人历史，后来加入成员只能查其本人参加的场次。

默认 20 条，页大小允许 1–100，非法参数或游标返回 `400 invalid_pagination`，无有效凭据返回 401。按结束时间、场次编号倒序，后续请求原样传回 nextCursor，末页值为 null。新增较晚场次不影响旧游标继续翻页，首次刷新省略 cursor。

```json
{
  "items": [
    {"raidRunId":"10000000-0000-4000-8000-000000000002","squadId":"20000000-0000-4000-8000-000000000001","squadName":"阅读小队","endedAtUtc":"2026-12-18T08:00:00+00:00","outcome":"Victory","phase":"Completed"},
    {"raidRunId":"10000000-0000-4000-8000-000000000001","squadId":"20000000-0000-4000-8000-000000000001","squadName":"阅读小队","endedAtUtc":"2026-12-17T08:00:00+00:00","outcome":"Timeout","phase":"Completed"}
  ],
  "nextCursor": null
}
```

空列表为 `{"items":[],"nextCursor":null}`。用选中条目的场次编号调用 `GET /api/v1/raid-runs/{runId}/report` 查看本人报告，该接口仍会复核参战资格。历史摘要不包含私人奖励。

## F03 习惯详情、编辑、归档和删除（#115）

以下操作要求有效 Bearer 与活跃会话，归属由服务端读取；他人或不存在的习惯统一为 `404 habit_not_found`，无效/退出凭据为 `401`。所有习惯和打卡记录仅允许本人读取。

| 方法与路径 | 请求 | 成功响应 |
| --- | --- | --- |
| `GET /api/v1/habits` | 无 | 原 id/name 数组，默认仅包含 Active，按创建时间、ID 升序。 |
| `GET /api/v1/habits/archived` | 无 | 同结构数组，仅包含本人的 Archived 习惯，空列表为 `[]`。 |
| `GET /api/v1/habits/{habitId}` | 无 | 200，下方详情对象，归档习惯仍可读取。 |
| `PATCH /api/v1/habits/{habitId}` | 只提交 `{"name":"每日阅读"}` | 200，修改后的详情。 |
| `POST /api/v1/habits/{habitId}/archive` | 无请求体 | 200，Archived 详情；重复调用保持同一状态。 |
| `POST /api/v1/habits/{habitId}/restore` | 无请求体 | 200，Active 详情；重复调用保持同一状态。 |
| `DELETE /api/v1/habits/{habitId}?confirm=true` | 显式确认参数 | 204，无响应体；完成后再查或再删均为 404。 |

详情示例（HTTP 200）：

```json
{"id":"a8f2a567-acab-45ca-b886-eac4de999101","name":"每日阅读","status":"Active","currentPlan":{"id":"a8f2a567-acab-45ca-b886-eac4de999102","version":2}}
```

`currentPlan` 引用读取时最新生效的正式方案，无生效方案为 null；详情内方案引用与习惯由同一可重复读事务查询。`status` 为 Active / Archived。改名沿用创建时规则：去除首尾空白，2–100 个 Unicode 字符，不含 NUL。显式 null 或非字符串均拒绝。

归档后从活跃列表移除，禁止新打卡、新计时和保存正式方案；原有记录、方案版本和行动点保留，历史查询仍可使用。归档同时使未完成计时会话过期，恢复后不继续累计归档期间的时间，可新开计时。既有成功打卡的幂等重放仍读取原结果，不产生新记录。

活跃、归档习惯均可确认删除。没有打卡历史时物理清理配置。有有效或撤回记录时标记为 Deleted，清除提醒、零散计数、未引用计时、Agent 草稿及已结束任务，保留历史名称、打卡、版本、引用计时及流水。删除后不占额度，在管理和归档列表中不可见，不可恢复、修改或再次打卡。删除操作不撤回原打卡，也不改变已经产生的副本结算。生成任务处于 Running 时仍需等待。删除与打卡使用相同锁，打卡先提交时其记录保留，删除先提交时新打卡返回 404。

| 失败情况 | 状态与 errorCode |
| --- | --- |
| PATCH 无有效字段 | 400 invalid_habit_update |
| 名称不合规 | 400 invalid_habit_name |
| 删除缺少 confirm=true | 400 habit_delete_confirmation_required |
| Agent 正在生成 | 409 habit_generation_in_progress |
| 归档后保存正式方案 | 409 habit_inactive |

新打卡与计时的错误继续使用 CheckIns 模块既有错误码。

测试命令、迁移升级和并发前后证据见[习惯管理验收](../testing/习惯管理验收/report.md)。

## F03 活跃习惯上限与提醒设置（#118 后端）

每账号最多 20 个 Active 习惯。创建和从归档恢复在同一账号事务锁内校验，满额返回 `409 active_habit_limit_reached`；归档或删除释放名额。已有创建请求重放、恢复已活跃习惯仍保持原有幂等行为。现有习惯列表数组格式不变。

以下接口均要求有效会话，按本人身份过滤；他人或不存在的习惯返回 `404 habit_not_found`。

| 方法与路径 | 请求 / 成功响应 |
| --- | --- |
| `GET /api/v1/habits/summary` | 200：`{"activeCount":20,"activeLimit":20}` |
| `GET /api/v1/habits/{habitId}/reminder` | 200：`{"enabled":false,"time":null}`，也可读取已归档习惯 |
| `PUT /api/v1/habits/{habitId}/reminder` | 完整替换设置，如 `{"enabled":true,"time":"08:30"}`；200 返回保存后的相同结构 |

`enabled` 必填且为布尔值。`time` 使用北京时间的严格 24 小时 `HH:mm`，不转换为 UTC；启用时必填，关闭时可保留合法时间或传 null 清空。非法设置返回 `400 invalid_habit_reminder`。新旧习惯默认关闭、时间 null。归档在同一事务关闭提醒并保留时间；从归档恢复不自动开启，归档期间尝试开启返回 `409 habit_inactive`。

Android 按读回配置调度本地通知，在关闭、归档或删除成功后取消通知，重新打开应用时重新读取。后端持久化设置，不生成每日任务或改变周达标统计。测试和实测结果见[后端验收记录](../testing/习惯上限与提醒验收/report.md)。

## F07 小队配置与成员

创建、编辑只提交名称、描述和人数上限，另按操作携带 requestId 或 expectedVersion。活跃小队的详情与成员列表只允许当前成员访问。非成员请求统一返回 404，包含以前允许外部查看的小队。邀请预览仍需有效邀请码。解散时仍在队的成员可以查询历史，但昵称、头像和头像框都为 null。活跃成员的 avatarFrame 与本人资料使用相同对象，未佩戴装饰时返回基础框。完整请求及响应见 [Squads 契约](../../server/HabitRaid.Api/Modules/Squads/README.md)。

## F07 小队邀请码（#111）

全部接口需要有效 Bearer 及活跃会话。邀请码属于可分享的凭据，预览使用 POST 请求体，不放在 URL 中。邀请接口成功响应设置 `Cache-Control: no-store`，服务端不记录请求/响应中的邀请码明文。四个操作共用每实例、每账号每分钟 60 次额度，超额返回 429。

| 方法与路径 | 请求 | 成功响应 |
| --- | --- | --- |
| `POST /api/v1/squads/{squadId}/invitations` | `{"requestId":"df7c51ab-67e7-4ce6-8db9-669e1340c111"}` | 队长首次签发 201；同一队伍、同一 UUID 重试 200，返回原邀请及当前状态。 |
| `GET /api/v1/squads/{squadId}/invitations/current` | 无 | 队长读取最近签发的邀请码及状态，200；没有邀请为 404 invitation_not_found。 |
| `POST /api/v1/squads/{squadId}/invitations/{invitationId}/revoke` | 无请求体 | 队长撤销，200；重复撤销返回相同结果，code 始终为 null。 |
| `POST /api/v1/squad-invitations/preview` | `{"code":"<邀请码明文>"}` | 持码用户读取允许的入队预览，200；此操作不加入、不占名额。 |

签发/当前邀请响应：

```json
{"id":"94fc09b8-afe7-4b06-848f-df9cec539b22","squadId":"94fc09b8-afe7-4b06-848f-df9cec539b23","code":"<仅响应给队长，示例已脱敏>","createdAtUtc":"2026-12-14T07:00:00Z","expiresAtUtc":"2026-12-15T07:00:00Z","revokedAtUtc":null,"status":"active"}
```

本轮邀请码采用 `hr_` 加 32 随机字节的 Base64URL 编码，总长 46 字符，区分大小写，可去除复制时的首尾空白；有效期固定 24 小时，服务端 UTC 时间达到 expiresAtUtc 即过期。新请求签发时同事务撤销该小队所有未撤销旧码。不同请求编号生成新码；对旧请求的重试只读原邀请，不能延长有效期或重新激活旧码。

状态为 active、expired、revoked、unavailable。旧版只有摘要的邀请返回 code=null、createdAtUtc=null；未过期且未撤销时 status=unavailable，过期和撤销仍显示相应状态。队长应生成新邀请；重新签发同时撤销旧码。已过期或已撤销邀请可由队长读取状态，不能用于预览。密钥缺失或密文损坏时队长读取为 409 invitation_code_unavailable，仍可通过撤销接口使该邀请失效。

预览响应只包含 invitationId、squadId、name、description、memberLimit、memberCount、expiresAtUtc。有效邀请码作为访问预览的凭据，只允许查看上述字段，不授予成员列表或小队详情读取权。预览不包含成员邮箱、昵称、头像、成员关系、邀请码、摘要或加密副本。

| 失败情况 | 响应 |
| --- | --- |
| 无凭据、凭据无效或退出 | 401 |
| 普通成员签发/读取当前码/撤销 | 403 leader_required |
| 非成员管理、队伍不可见 | 404 squad_not_found |
| 没有该邀请或邀请码伪造/格式不符 | 404 invitation_not_found |
| requestId 全零或缺失 | 400 invalid_request_id；UUID/JSON 格式错误为 400 |
| 邀请过期、撤销或不能使用 | 410 invitation_expired / invitation_revoked / invitation_unavailable |
| 已是队员或队伍满员 | 409 already_squad_member / squad_full |

所有写入先取得账号共享锁，再锁队伍行，与账号清理、解散及成员变动的锁顺序兼容。预览先用摘要定位队伍，拿到队伍锁后重新读取邀请、状态、成员资格和容量；不能用锁前结果直接放行。当前预览结果不保证之后有空位，#112 确认加入仍须在同一队伍锁内重验凭据和人数，并按其幂等约定处理已加入情况。

解散会撤销邀请；队长转让后，管理权限以当前活跃 Leader 角色为准。持久化及部署见[数据库规约](DATABASE.md#邀请签发与密钥111)，实测结果见[小队邀请验收](../testing/小队邀请验收/report.md)。

## F07 确认入队和成员管理（#112、#113）

以下均需 Bearer 身份。预览不占位。用户确认后才发送入队请求，使用原邀请码和客户端生成的非空 UUID。请勿把邀请码放进 URL 或日志。

| POST 路由 | JSON 请求体 | 成功结果 |
| --- | --- | --- |
| `/api/v1/squad-invitations/join` | `{"code":"<邀请码>","requestId":"<UUID>"}` | 首次 201，相同请求重放 200，返回 `{"squadId":"<UUID>","membershipId":"<UUID>"}` |
| `/api/v1/squads/{squadId}/leave` | `{"membershipId":"<本人当前关系 ID>"}` | 204，结束本人关系 |
| `/api/v1/squads/{squadId}/remove` | `{"membershipId":"<目标关系 ID>"}` | 204，仅队长可移除普通成员 |
| `/api/v1/squads/{squadId}/transfer-leadership` | `{"membershipId":"<目标关系 ID>"}` | 204，原队长成为普通成员，目标成为队长 |

从 `GET /api/v1/squads/{squadId}/members` 分页读取 membershipId。本人行带 isMe，不能把账号 ID 当作关系 ID。队长须先转让才能退出；若无其他成员可接任，可按原解散流程二次确认解散。离开后重新入队须以新请求取得新关系，旧关系不能用于操作新成员身份。

入队请求超时后复用原 requestId 与 code。重放只说明原入队操作已成功，不能作为当前权限证明。入队或成员变更后刷新本人小队、详情和成员列表；失去成员权时清空当前小队详情和成员列表。转让后按新角色刷新邀请码管理入口。

| 失败情况 | 响应与恢复 |
| --- | --- |
| 同一账号以相同入队请求编号提交另一邀请码 | 409 squad_request_conflict。新确认动作需生成新编号 |
| 预览后名额或邀请码状态变化 | 409 squad_full / already_squad_member，或沿用 #111 的 404、410。刷新队伍或重新获取邀请 |
| 空关系 UUID、关系已结束或不属于这次操作 | 400 invalid_membership_id 或 404 membership_not_found。刷新成员列表 |
| 当前账号没有成员权限、普通成员尝试管理 | 404 squad_not_found 或 403 leader_required |
| 队长直接退出、对自己执行移除或转让 | 409 leader_must_transfer 或 target_must_be_member |

成员操作按当前成员关系执行。响应丢失后先重读本人队伍和成员角色，再决定是否重试。已结束的关系不会因旧请求而恢复。

## 失败与兼容性

| 状态 | 适用情况 | 调用方动作 |
| --- | --- | --- |
| 400 | 空名称、缺少必填字段、格式错误 | 保留输入，提示修改 |
| 401 | 缺少有效凭据或登录失败 | 登录时提示重试；受保护页面回到登录流程 |
| 403 / 404 | 已认证但无操作权限 / 资源不存在或按归属不可见 | 显示相应提示；本人私有资源按归属查询，未找到统一返回 404 |
| 409 | 唯一约束、幂等内容或版本冲突 | 根据错误类型提示修改或刷新 |
| 429 / 5xx | 请求受限 / 服务异常 | 显示可重试状态，写入重试复用 requestId |

新增业务错误使用稳定的 errorCode 和可读 message，例如 `{"errorCode":"invalid_habit_name","message":"请输入习惯名称"}`。版本冲突在允许读取该资源时附 currentVersion。现有认证接口部分错误仅有 message，401 可能无正文；客户端先处理状态码。已发布字段改名、改变类型或将可选字段改为必填时，提供兼容期或新增版本。接口 PR 附一份成功、一份失败的脱敏请求响应，标清已验证的状态码。

## 个人记录、周报和图文方案（#381、#382）

- `GET /api/v1/check-ins/records?from=2026-12-14&to=2026-12-20` 只返回本人记录及本人通过的审核动作。日期按北京时间，两个边界均含当天，可单独省略。起日迟于终日返回 400。本人图文按提交日展示一次，审核动作按通过日排序。
- `reviewedByMe` 区分审核动作。本人投通过票且双方原小队成员关系有效时，本周可读取 `submitterName`、习惯名、留言和图片。跨周或资格失效后只保留动作，不允许查看队友原文和图片。周一零点未决记录显示 `Expired`，不增加行动点。
- `GET /api/v1/weekly-reports/{weekStart}` 使用周一日期。本周返回 `Live`，按实时进度展示，不调用远程模型。每周一北京时间 00:00 后由后台按账号配置生成上周报告。本周建议读取上周的正式结果。客户端只用 GET 查询进度，不提供生成按钮。新建议中的 `suggestedTarget` 是每周建议天数或次数。旧报告缺少该字段时不得把本地估算标作模型返回值。
- 周一以 `yyyy-MM-dd` 表示。GET 历史周返回 200 和 `Generating`、`Completed`、`Failed` 或 `Empty`。尚无报告时返回 `404 weekly_report_not_found`，并附 `statistics`。无效周次返回 `400 invalid_report_week`。
- 后台启动时补查最近结束的一周，已有报告不会重复排队。运维联调用同路径 POST 请求生成已结束周的报告，处理中返回 202，可用 GET 查询完成情况。当前周或未来周不能 POST。非空周缺少个人模型配置时返回 `400 agent_settings_required` 和统计数据。
- AI 方案 `method=review` 使用正整数 `weeklyTargetCount`。天数、每日次数、时长及单位为 null。预览不入库，确认后保存。详细配置见 [Agent](../../server/HabitRaid.Api/Modules/Agent/README.md)。
