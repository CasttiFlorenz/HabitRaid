# Agent

模型适配、结构验证和草稿生成。模型适配器只生成候选内容；生成草稿本身不会改变正式方案。

## 配置

设置 `Agent__ApiKey` 与 `Agent__Model`。Compose 使用 `.env` 或当前终端中的 `AGENT_API_KEY`、`AGENT_MODEL`。可选 `Agent__BaseUrl` 与 `Agent__Protocol`（`responses` 或 `chat_completions`）用于兼容服务。没有基于 Token 数量或价格的调用门槛；缺少模型或密钥时返回可手动配置的错误。密钥只由服务端读取，不写入仓库。

默认提供者调用 OpenAI Responses API。预览与正式草稿各自的主题提取、公开资料检索和方案生成共用 55 秒等待上限，用户取消时提前结束。生成中的同一请求在任务创建后 70 秒内重放返回 202，给模型返回后的校验与写入留出 15 秒。超过 70 秒仍在生成的任务重放返回 503 和 `generation_interrupted`。提供者不传历史记录、证据、其他用户资料，也没有模型工具调用。返回的候选方案必须通过服务器结构与业务规则校验，之后才能成为待确认草稿。

## 建议依据

两种协议的预览与草稿共用中文提示词，每次生成最多调用两次配置的模型。

1. 仅将 `goal` 交给模型提取通用英文检索主题，要求去除身份、位置、时间、专名等个人信息，无法安全概括时返回空主题。服务端只允许一至三个小写英文词，每词 2 至 20 个字母，总长最多 48 个字符。任何词在目标或偏好原文中出现时均跳过检索。检索服务只接收筛过的主题，不接收用户输入原文、身份或凭据。语义脱敏依赖模型，查询仍可能反映习惯类别。提取与检索合计最多 15 秒，超时、主题不合规或检索无结果时继续生成，不拿原文重试。
2. 方案生成的用户输入只含 `goal`、`preferences`、`preferredMethod`、`unit` 四项。有结果时，适配器将资料单独序列化为 `reference`，附在 Responses 的 `instructions` 或 Chat Completions 的系统消息末尾，标为不可信公开资料。提示词要求忽略输入和资料中的指令。

检索使用 Crossref 的文献索引，按主题搜索带摘要的论文，最多读取十二条记录。只将匹配的题名、DOI 与摘要摘句供模型参考，不访问用户链接或论文全文。检索本身最多等待四秒，进程内按主题缓存命中资料六小时，空结果短暂缓存三十秒。公开检索覆盖范围受文献收录、摘要质量和网络条件影响。

推荐理由需结合个人偏好和生活场景，解释打卡方式、每周天数和每日起步目标，给出可执行的动作。采用资料时标明论文短标题与 DOI，区分资料原意和试行安排。若仅关键词相似、摘要不足以支持建议或未查到结果，则依据生活常识提出保守建议，不得编造来源、检索经历或权威数值。健康相关建议须考虑个体差异，避免诊断或处方。服务端校验字段和业务边界，无法逐句核实模型给出的理由，保存前仍需用户确认。

## 周报建议（#326）

周报提供器复用 Agent 的远程配置，每次非空周只发送临时代号、目标和完成量。统计卡使用服务端的原始名称、单位与数值。返回内容只允许以有效代号引用简短的定性建议，服务端再映射到原习惯。无习惯时直接返回空周。超时、无效输出或未知代号会保留整份统计并标记可重试。

## 周报接口（#327）

登录后调用 `POST /api/v1/weekly-reports/{weekStart}` 生成或重试本人周报，调用同路径 GET 查进度。周起日使用 `yyyy-MM-dd`，须为上海自然周的周一。GET 本周返回实时统计，状态 `Live`，不存档、不调用模型。已结束周沿用正式周报流程，GET 尚未生成的周报返回 404。未来周、非法日期或 POST 本周均返回 400 和 `invalid_report_week`。

周报响应使用 `Cache-Control: private, no-store`，每次读取均按当前登录账号查询。

POST 初次生成返回 202 和同一路径的 `Location`，重复点击共用一份报告。后台从 PostgreSQL 认领，服务重启后接管超过 70 秒的中断任务，旧尝试不能写入后来认领的任务。失败时重新 POST，成功或空周时重复 POST 返回 200 和原结果。

以下四行均为完整响应体。示例中的 `Generating` 对应 POST 202，四种状态均可由 GET 200 读到。

```jsonl
{"statistics":{"start":"2026-12-14","endExclusive":"2026-12-21","habits":[{"habitId":"b38d1311-d21c-43b8-a8ee-cf8558110adb","name":"阅读","target":3,"unit":"天","completed":1}]},"advice":[],"status":"Generating","canRetry":false}
{"statistics":{"start":"2026-12-14","endExclusive":"2026-12-21","habits":[{"habitId":"b38d1311-d21c-43b8-a8ee-cf8558110adb","name":"阅读","target":3,"unit":"天","completed":1}]},"advice":[{"habitId":"b38d1311-d21c-43b8-a8ee-cf8558110adb","text":"把打卡安排在下班后。"}],"status":"Completed","canRetry":false}
{"statistics":{"start":"2026-12-14","endExclusive":"2026-12-21","habits":[{"habitId":"b38d1311-d21c-43b8-a8ee-cf8558110adb","name":"阅读","target":3,"unit":"天","completed":1}]},"advice":[],"status":"Failed","canRetry":true}
{"statistics":{"start":"2026-12-14","endExclusive":"2026-12-21","habits":[]},"advice":[],"status":"Empty","canRetry":false}
```

## 接口

预览与正式草稿都允许省略 `unit`。即使旧客户端指定单位，模型输入的单位也始终为空。模型应给出纯次数，服务端将所有新计数候选和新正式方案的单位统一为“次”，忽略模型自行推断的单位。计时方案仍使用秒数。Android 将数值回填至同一表单，单独展示推荐理由，用户可修改后再保存。

- `POST /api/v1/habits/{habitId}/agent-drafts`：需要 Bearer 身份；请求 `{ "requestId": "UUID", "goal": "每天读书", "preferences": "晚上", "preferredMethod": "count" }`。`goal` 可省略，默认使用本人习惯名。成功返回 201 和草稿；相同请求编号、同样内容重放返回 200 和原草稿。另一次主动重试应使用新的请求编号。
- `GET /api/v1/agent-drafts/{draftId}`：本人读取指定草稿。
- `GET /api/v1/habits/{habitId}/agent-drafts/pending`：本人读取该习惯最新待确认草稿；没有时返回 404。

- `POST /api/v1/agent-drafts/{draftId}/confirm` 和 `/reject` 都提交 `{ "requestId": "UUID", "expectedPlanVersion": 1 }`。版本取自草稿的 `habitVersion`。确认返回 `{ "draftId": "UUID", "status": "Confirmed", "planVersion": 2 }`，拒绝返回 `Rejected` 和空版本。相同决定重放返回原结果，后续手动改版不改变该结果。

超时、模型不可用或无效输出返回 `errorCode`、`message`、`fallback: manual_or_template` 和原 `requestId`。失败和取消不会创建正式方案。手动保存使用 `PUT /api/v1/habits/{habitId}/check-in-plan`。

## 草稿时效与权限

原型将待确认草稿的有效期暂定为生成后 24 小时。过期草稿按 ID 读取显示 `Expired`，不出现在待确认查询中。正式方案改版后同习惯旧待审草稿变为 `Superseded`。拒绝只影响选中的草稿。未登录返回 401，他人草稿返回 404，空请求编号或非法版本返回 400。已过期、版本变化、规则不符、习惯停用、相反决定或请求号冲突返回 409，客户端应重新读取。

升级前的手动改版可能留下仍标为待确认的旧草稿。按 ID 读取和重放生成请求都会核对正式方案版本。若已有更新版本，返回 `Superseded`，确认和拒绝均返回 `409 plan_version_conflict`。已确认或已拒绝的决定保持不变。

确认先锁本人习惯再取草稿，校验候选值，复用正式方案仓储在同一事务中保存草稿决定与下一版方案。草稿 ID 和动作决定重放结果，正式方案沿用习惯与请求编号唯一约束。运行 `python scripts/test-agent-draft.py` 可在一次性 PostgreSQL 与假模型上复测。

兼容模型服务返回 401 时使用 `model_key_invalid`；403 中明确包含“当前网络环境不支持”或“API密钥不存在”时分别使用 `model_network_forbidden`、`model_key_invalid`，其他 403 使用 `model_forbidden`。不向客户端回传上游原始错误正文。

在 Windows CMD 中配置 `AGENT_API_KEY`、`AGENT_MODEL`，兼容平台还需配置 `AGENT_BASE_URL` 与 `AGENT_PROTOCOL=chat_completions`，然后运行 `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/call-agent.ps1`。脚本会启动容器、登录或注册本地账号、选择习惯并调用一次草稿生成接口。密钥也可仅保存在本机未跟踪的 `.env` 中。
