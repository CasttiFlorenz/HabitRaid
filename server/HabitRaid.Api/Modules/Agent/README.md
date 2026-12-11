# Agent

模型适配、结构验证和草稿生成。模型适配器只生成候选内容；生成草稿本身不会改变正式方案。

## 配置

设置 `Agent__ApiKey` 与 `Agent__Model`。Compose 使用 `.env` 或当前终端中的 `AGENT_API_KEY`、`AGENT_MODEL`。可选 `Agent__BaseUrl` 与 `Agent__Protocol`（`responses` 或 `chat_completions`）用于兼容服务。没有基于 Token 数量或价格的调用门槛；缺少模型或密钥时返回可手动配置的错误。密钥只由服务端读取，不写入仓库。

默认提供者调用 OpenAI Responses API，最长等待 8 秒；服务在 9 秒时终止生成。提供者不传历史记录、证据、其他用户资料，也没有模型工具调用。返回的候选方案必须通过服务器结构与业务规则校验，之后才能成为待确认草稿。

## 接口

- `POST /api/v1/habits/{habitId}/agent-drafts`：需要 Bearer 身份；请求 `{ "requestId": "UUID", "goal": "每天读书", "preferences": "晚上", "preferredMethod": "count", "unit": "页" }`。`goal` 可省略，默认使用本人习惯名。成功返回 201 和草稿；相同请求编号、同样内容重放返回 200 和原草稿。另一次主动重试应使用新的请求编号。
- `GET /api/v1/agent-drafts/{draftId}`：本人读取指定草稿。
- `GET /api/v1/habits/{habitId}/agent-drafts/pending`：本人读取该习惯最新待确认草稿；没有时返回 404。

超时、模型不可用或无效输出返回 `errorCode`、`message`、`fallback: manual_or_template` 和原 `requestId`。失败和取消不会创建正式方案。确认、拒绝和手动保存由后续任务 #106 与 #97 实现。

兼容模型服务返回 401 时使用 `model_key_invalid`；403 中明确包含“当前网络环境不支持”或“API密钥不存在”时分别使用 `model_network_forbidden`、`model_key_invalid`，其他 403 使用 `model_forbidden`。不向客户端回传上游原始错误正文。

在 Windows CMD 中配置 `AGENT_API_KEY`、`AGENT_MODEL`，兼容平台还需配置 `AGENT_BASE_URL` 与 `AGENT_PROTOCOL=chat_completions`，然后运行 `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/call-agent.ps1`。脚本会启动容器、登录或注册本地账号、选择习惯并调用一次草稿生成接口。密钥也可仅保存在本机未跟踪的 `.env` 中。
