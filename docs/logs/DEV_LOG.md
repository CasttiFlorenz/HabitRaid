# 开发日志

## 2026-12-12 每日计数、计时打卡与行动点

- **关联** Issue #98–#102，依赖 #97 的正式方案与版本锁。
- **更新** 保存每日打卡、计时状态、行动点余额及流水。服务端按生效方案验证，成功后原子发点，重复请求回放原结果。数据库通过复合外键校验账号与方案归属，通过部分唯一索引限制同日的有效记录。
- **规则** 当前采用 UTC 日历、周一开周、一次完整提交和版本 1 的每次达标发 1 点。计时累计仅计运行区间，跨日计入提交日。
- **迁移** `20261212110301_AddDailyCheckInsAndActionPoints` 新增四张业务表及归属所需的约束，保留已有方案和版本。
- **验证命令** `dotnet run --project server/HabitRaid.CheckIns.Tests`、`python scripts/test-checkins.py`、`python scripts/test-data-model.py`。
- **验证** 本地 .NET 单元测试和 EF 模型快照检查通过。隔离 PostgreSQL 与 API 测试通过权限和版本校验、同日并发、跨习惯并发入账、周进度、计时过程、请求重放和模拟余额写入后发点失败的事务回滚。


## 2026-12-12 找回密码和账号注销

- **关联** Issue #117 后端。重置链接接收和注销界面由 Android 端衔接。
- **找回密码** 接受请求后由后台发送重置邮件。链接有效期 10 分钟，成功重置时原子消费 token、更新密码并撤销全部会话。Compose 配置 `ACCOUNT_RECOVERY_RESET_LINK_BASE_URL` 应指向 HTTPS 重置页。
- **账号注销** 可申请、查询并在 30 天内取消。后台事务清理到期账号的私有数据，失败后重试。审计保留随机事件编号和 UTC 日期。
- **验证** Identity 测试和 EF Core 快照检查通过。隔离 PostgreSQL 与假 Resend 验证了重置过期、并发消费、两设备会话撤销、注销权限和取消。人为阻断账号删除后，旧数据和审计保持一致，解除阻断后自动重试并删除习惯、方案、打卡、计时和行动点记录。复跑命令为 `dotnet run --project server/HabitRaid.Identity.Tests` 和 `python scripts/test-account-recovery.py`。
- **Android 衔接** 增加找回密码入口、统一提示、token 重置密码页面，以及注销状态查询、30 天注销申请和取消申请页面；注销操作要求当前密码，并在会话失效时清理本地登录状态。

## 2026-12-12 正式打卡方案配置和版本查询

- **关联** Issue #97，前置为 #96。
- **更新** 新增本人正式方案读取和保存接口。计数、计时和每周达标天数可独立配置。保存时按习惯锁定版本，同一请求可重放，迟到的其他更新返回版本冲突。历史方案保留并可按生效时点读取。
- **迁移** `20261212105749_AddFormalPlanConfiguration` 增加目标单位和保存请求编号唯一约束。曾应用 #59 的库沿用已有的目标单位字段，旧方案保留空请求编号。
- **验证** Habits 单元测试、EF 快照核对以及隔离 PostgreSQL 集成测试通过。`python scripts/test-plans.py` 覆盖横向隔离、两种方案、重放、并发冲突和按时点读回。`python scripts/test-data-model.py` 覆盖空库、旧账号库、旧方案库及含 #59 代表性历史结构的升级。

## 2026-12-12 打卡方案的每周达标目标

- **关联** Issue #96，前置为 #92，后续由 #97 接入方案配置接口。
- **更新** 迁移 `20261212104839_AddCheckInPlanWeeklyTargetDays` 为正式方案增加可空的 `WeeklyTargetDays`。目标以不同自然日计数，数据库约束允许 1 到 7，空值表示未配置。
- **兼容** 新增字段与程序读取逻辑兼容旧方案数据，以及曾应用 #59 的开发库保留的日程和附加字段。
- **验证命令** 在仓库根目录执行 `dotnet build server/HabitRaid.Api`、`dotnet ef migrations has-pending-model-changes --project server/HabitRaid.Api --context HabitRaidDbContext --no-build` 和 `python scripts/test-data-model.py`。
- **验证** 后端构建无警告或错误。EF Core 模型快照检查以及 Habits、Identity 和 Agent 测试通过。隔离 PostgreSQL 验证空库、旧账号库、旧习惯库及带 #59 代表性历史结构的库。既有数据和标识保留，未配置方案读取为空，1、3 和 7 可写入并读回，0 和 8 触发数据库约束。

## 2026-12-12 EF Core 迁移快照与 CI 漂移检测

- **关联** Issue #92，基于主线 `fe7d0f8` 的六份迁移。
- **更新** 建立 EF Core 模型快照。迁移 `20261212102436_EstablishModelBaseline` 补齐 `IX_AgentTasks_HabitId` 索引。CI 检查模型变更是否有对应迁移，并在一次性 PostgreSQL 中核对迁移后的列、键、索引和关键约束。空库及旧库使用同一套迁移执行升级。
- **验证** 本地 EF CLI 检查通过，模型单独改动后按预期拒绝。使用本地构建产物与缓存 Docker 运行时，PostgreSQL 空库、仅含账号的旧库，以及含账号、习惯和打卡方案的旧库均通过验证。保留了既有标识与数据，注入缺失列后按预期检出。迁移命令及两类故障注入步骤见 [PostgreSQL 与 EF Core 规约](../standards/DATABASE.md)。
## 2026-12-12 Android 当前设备退出与登录生命周期联调

- **关联** Issue #91；基于 `feat/90-token-refresh-recovery`，前置为 #88、#90。
- **更新** 退出开始时立即使当前会话世代失效，阻止退出前发起的刷新响应再次写入 Keystore；退出成功或服务端返回 `401` 后清除本机凭据、习惯列表和表单并返回登录页。退出请求遇到网络故障时保留会话，显示失败提示并允许重试；恢复成功退出后不可通过返回导航或冷启动恢复旧会话。
- **验证** 新增 `SessionLifecycleTest`，覆盖退出与刷新并发、刷新响应失效及退出网络失败重试；`SessionRefreshTest` 继续覆盖自动续期。`cd android` 后执行 `:app:testDebugUnitTest :app:assembleDebug --offline --no-daemon` 通过。同账号另一设备保持登录需使用两个模拟器/设备进行手动联调。

## 2026-12-12 Android 接入接口自动续期与网络故障恢复

- **关联** Issue #90；基于最新 `main` 的 `c67f584`，前置为 #88、#89。
- **更新** 在 Android 受保护请求的统一路径中加入访问令牌临近到期检查和 `401` 续期。使用互斥刷新门保证并发请求只发起一次刷新，刷新成功后原子替换 Keystore 中的会话凭据；原请求最多使用新令牌重试一次。创建习惯沿用原 `requestId`，仅在接口支持幂等重放时重试。断网时保留原会话和续期请求编号，网络恢复后可继续续期；服务端确认刷新令牌失效时清除本机凭据并回到登录页。
- **验证** 新增 `SessionRefreshTest`，覆盖并发 `401` 共享刷新、令牌轮换后的重试、续期拒绝清除会话及断网保留凭据。`cd android` 后执行 `:app:testDebugUnitTest :app:assembleDebug --offline --no-daemon` 通过。

按日期倒序追加。一次 Issue 有多个独立更新时可以分别记录，以 Issue 或 PR 编号串联。以下初始记录根据已有文件和历史验证整理。

## 2026-12-12 Agent 草稿生成提交修正

- **关联** Issue #105。
- **更新** 取消模型 Token 单价和输出数量门槛，增加兼容 Chat Completions 的模型适配配置；区分模型密钥、网络和一般 403 拒绝。生成期间正式方案变更会返回版本冲突，草稿仍不会写入正式方案。提供 PowerShell 手动调用脚本。
- **验证** Agent 单元测试和服务端构建通过；使用假模型验证结构解析与错误分类，使用 SQLite 验证草稿持久化、重放与账号隔离。隔离 PostgreSQL + 本地假模型联调通过草稿生成、超时、无效输出、重放、账号隔离及正式方案不变，CI 增加同一联调。真实模型调用由使用者自行完成。

### 2026-12-14 后续工作　确认与拒绝 Agent 草稿

- #106 复用 #97 的习惯行锁和正式版本写入。确认、手动修改在同一锁上排序，拒绝只改草稿。重放返回首次确认的版本。草稿时效暂定 24 小时，无新增迁移。
- 补测升级前手动改版遗留的待确认草稿。按 ID 读取及重放均返回 `Superseded`，确认和拒绝均返回 409。已完成的决定不变。Agent 单元测试和 PostgreSQL 16 隔离回归通过。
- .NET 10 构建通过。在 WSL 临时 PostgreSQL 16 上运行 `scripts/test-agent-draft.py` 的 verify 函数与假模型，确认、拒绝、过期、越权、手动改版冲突和 100 次重放均通过，重放只新增一版。[cf468d6 的 CI](https://github.com/CasttiFlorenz/HabitRaid/actions/runs/49193781738) 已通过，Compose 复跑命令为 `python scripts/test-agent-draft.py`。未调用真实模型。

## 2026-12-11 Android 冷启动恢复设备登录状态

- **关联** Issue #89；基于包含 #88 续期接口的最新 `main`（`eb969f3`）。
- **实现** 登录后保存访问令牌、刷新令牌、到期时间和账号邮箱；使用 Android Keystore AES-GCM 加密后写入本机偏好存储，关闭应用备份。冷启动先显示恢复状态，有效访问令牌验证本人身份后进入首页；访问令牌过期时使用 `POST /api/v1/auth/refresh` 轮换令牌。刷新前持久化请求 UUID，网络失败保留原凭据和编号供重试；会话到期、刷新返回 `401` 或本地密文不可用时清除凭据并进入登录页。退出成功或令牌失效时清除本地凭据。令牌不写入日志。
- **验证** `android/app/src/test/java/com/habitraid/app/ui/SessionRestoreTest.kt` 使用模拟仓库和存储覆盖首次打开、有效凭据、访问令牌过期、恢复中的加载状态、网络中断后同编号重试、会话到期、本地凭据不可用及刷新拒绝。`cd android` 后执行 `gradlew.bat :app:testDebugUnitTest :app:assembleDebug --offline --no-daemon` 通过，新增用例再次单独运行通过。模拟器杀进程重开及真实 Keystore 存储待手动验收。
## 2026-12-11 退出与账号切换验收记录

- **关联** Issue #52。
- **更新** A 创建并刷新、B 登录后列表为空、切回 A 后原习惯仍存在的三张截图，整理[退出与账号切换验收记录](../testing/退出与账号切换验收/report.md)，保存原始截图并补充复测步骤。
- **设计变更与理由** 无，仅整理手工验收证据。
- **验证** A 创建并刷新、B 登录后列表为空、切回 A 后原习惯保留三项页面检查通过。

## 2026-12-11 未登录访问与创建失败完整性

- **关联** Issue #51、#47。
- **更新** 新增 `scripts/test-private-data-integrity.py`，使用随机 Compose 项目、独立 PostgreSQL 数据卷和随机回环端口，覆盖匿名资料/列表/创建、成功创建、6 种非法名称、方案插入故障回滚以及恢复后的重试。保存完整行快照及容器日志，结束后清理容器和卷。CI 新增独立任务并始终上传证据。
- **设计变更与理由** 无。沿用现有授权与一次 `SaveChangesAsync` 的事务边界；只在隔离测试库注入触发器，通过非事务 sequence 证明方案插入故障确实发生。
- **验证** 2026-12-11 本地运行 `python scripts/test-private-data-integrity.py`，13 项检查全部通过，退出码 0，资源清理退出码 0。详见[验收记录与逐行快照](../testing/未登录访问与创建失败完整性验收/report.md)。在 `47-51-integration-tests` 的远端基线 `4ce30fc` 上复测通过；远端 Actions 由该分支推送触发。

## 2026-12-11 隔离认证续期限流额度

- **关联** Issue #88。
- **更新** 续期单独使用每实例每分钟 60 次的限流策略。发验证码、注册和登录沿用现有策略及额度。
- **设计变更与理由** 后台续期高峰与注册、登录流量分别计数。超额仍返回 `429`。
- **验证** Identity 单元测试及隔离 PostgreSQL 的 `python scripts/test-account.py`、`python scripts/test-account.py --rate-limits` 均通过。限流用例分别用尽两组额度并检查另一组的响应。CI 在账号和习惯联调后执行该用例。

## 2026-12-10 服务端会话续期

- **关联** [Issue #88](https://github.com/CasttiFlorenz/HabitRaid/issues/88)，基于主线 `6772c4d`，供 #89–#91 接入。
- **更新** 登录与续期签发最长两小时的访问令牌。会话从登录起固定保留 30 天。`POST /api/v1/auth/refresh` 使用条件更新轮换刷新令牌，只存摘要。两分钟内使用同一个请求编号可恢复丢失的轮换响应。退出撤销当前设备会话及其刷新资格。
- **设计变更与理由** SRS §5.2 FR-ACC-02 的两小时会话调整为两小时访问令牌，以支持设备持久登录。FR-ACC-08 的退出行为继续适用。接口与重试约定见 [HTTP API 契约](../standards/API.md)，增量迁移与兼容性见 [PostgreSQL 规约](../standards/DATABASE.md)。
- **验证** `dotnet run --project server/HabitRaid.Identity.Tests` 和 `dotnet run --project server/HabitRaid.Habits.Tests` 通过。使用隔离 PostgreSQL 执行 `python scripts/test-account.py`、`python scripts/test-habits.py` 和 `python scripts/test-data-model.py` 中的测试，账号续期、并发、退出、习惯回归，以及空库和旧账号库迁移均通过。联调使用本地生成的 API 程序和缓存的 Docker 运行时。CI 通过既有 API 和数据库任务执行这些用例。
- **后续** Android 安全存储、启动恢复和自动续期由 #89–#91 实现。

## 2026-12-10 阻止旧账号列表覆盖新账号页面

- **关联** Issue #50；基于最新 `main` 的 `24cdae0`，依赖已合入的 #46 与 #49。
- **设计** 沿用列表请求的版本号及会话令牌校验：退出与登录都使旧请求版本失效并清空列表。A 的请求即使在 B 登录后返回，也不能修改 B 的列表或页面状态；本次补齐跨账号乱序响应的回归测试。
- **验证** `android/app/src/test/java/com/habitraid/app/ui/HabitListTest.kt` 中 `delayedAccountAResponseCannotOverwriteAccountBList` 使用模拟认证与习惯仓库，先挂起 A 的列表响应，退出 A 并登录 B，确认列表清空；随后先返回 B 的习惯，再返回 A 的习惯，最终页面仍只显示 B 的数据。`cd android` 后运行 `gradlew.bat :app:testDebugUnitTest :app:assembleDebug --offline --no-daemon` 通过；单独运行 `gradlew.bat :app:testDebugUnitTest --tests com.habitraid.app.ui.HabitListTest --offline --no-daemon` 也通过。CI 的 Android job 执行 `:app:testDebugUnitTest :app:assembleDebug`，会包含此用例。

## 2026-12-10 Android 退出当前登录身份

- **关联** Issue #49；依赖主线已合入的 #48 服务端退出接口。
- **更新** 退出按钮调用 `POST /api/v1/auth/logout`。收到 `204` 或 `401` 后清除本机令牌、账号资料、习惯列表及表单，返回登录界面并清空旧登录输入。登录界面的系统返回键结束当前 Activity，不能返回旧账号页面。网络无响应或其他服务端错误时保留令牌与当前页面，显示重试提示。
- **验证** `:app:testDebugUnitTest :app:assembleDebug --offline` 通过。`HomeViewModelTest.kt` 覆盖退出成功、令牌失效和网络失败后重试；模拟器端按返回键和重开应用待手动验收。

## 2026-12-10 Android 首页习惯列表与刷新

- **关联** Issue #46；依赖已合入的 #43 列表接口，接续本地 #45 保存流程。
- **更新** 登录进入首页、保存返回首页与点击“刷新习惯”时请求 `GET /api/v1/habits`，展示当前账号的习惯。非鉴权失败时保留已显示列表并提示重试；`401` 时清除失效会话并返回登录页。每次成功以最新响应替换列表，不重复追加。迟到的旧刷新响应不会覆盖较新的结果，退出或切换登录身份时清空列表状态。
- **验证** `:app:testDebugUnitTest :app:assembleDebug --offline` 通过。`HabitListTest.kt` 使用模拟仓库覆盖刷新后页面状态、重复刷新无重复项、旧响应迟到的顺序与失效令牌。模拟器端创建后可见与刷新后仍可见待手动验收。

## 2026-12-10 Android 创建习惯保存与重试

- **关联** Issue #45；基于包含 #42 创建接口和 #44 表单的 `main`。
- **更新** 方案预览后可保存习惯，提交期间禁用重复点击并显示进度；成功返回首页并提示保存成功；普通失败保留名称和预览，允许重试，`401` 时清除失效会话并返回登录页。同一次保存重试沿用相同 `requestId`，修改名称或主动创建另一条习惯时生成新的 `requestId`。
- **接口** 向 `POST /api/v1/habits` 提交 `name` 与 UUID `requestId`；主线已回退 #59 的组合配置创建接口，当前请求与主线契约一致。
- **验证** Android `:app:testDebugUnitTest :app:assembleDebug --offline` 通过。`HabitSaveTest.kt` 以模拟仓库覆盖连续点击只发一次请求、失败保留输入、重试复用编号、新习惯使用新编号及失效令牌。模拟器端交互待手动验收。

## 2026-12-10 注册、登录、习惯与退出联调

- **基线** 本地分支 `feat/31-registration-habits` 基于 GitHub main 的 `2c8efba`，包含 #34、#41 的会话和习惯数据模型。注册流程保留主线的密码确认、登录后资料查看和习惯表单。
- **接口** #31 注册使用邮箱验证码创建账号。#35 登录签发带会话编号的 Bearer 令牌。#42 创建习惯时同事务写入初始方案，使用由账号与请求 UUID 派生的习惯主键处理重复请求。#43 按当前账号查询习惯。#48 退出仅更新当前会话的 `EndedAtUtc`，旧令牌访问本人资料或习惯时返回 `401`。未收到 HTTP 响应时，客户端无法确认服务端是否完成退出；重新发送原退出请求后，`204` 或 `401` 说明可清除本地凭据。
- **数据库与配置** 沿用 `Accounts`、`RegistrationCodes`、`LoginSessions`、`Habits`、`CheckInPlans`。退出复用已有的会话字段和服务配置。日常开发库已应用四份迁移，升级时保留了原数据库卷，原有账号与验证码记录数一致。
- **验证** 本地 .NET 10 后端发布成功。身份与习惯单元测试、隔离 PostgreSQL 17 的账号和习惯集成测试均通过。实测退出前资料为 `200`，退出为 `204`，旧令牌查资料与习惯为 `401`，其他活跃会话和重新登录均可访问。并发创建只得到一条习惯与第 1 版手动确认方案，另一账号返回空列表。空库及原账号库迁移测试通过。命令与测试文件见[自动化验收](../setup/DEVELOPMENT.md#自动化验收)，CI 已配置执行。
- **联调范围** 之前整合时 Android 调试 APK 和 12 个单元测试通过。本轮退出验收从 HTTP 入口执行，使用测试库验证码。Android 退出按钮的接入与页面回退验证由 #49 验收。请求、响应及失败处理见[接口契约](../standards/API.md)。

## 2026-12-10 账号与习惯方案数据关系

- **关联** Issue #30、#34、#39、#40、#41。
- **更新** 保留现有 Accounts 主键、邮箱唯一索引和密码哈希；新增 LoginSessions、Habits、CheckInPlans 实体及两份迁移。会话和习惯引用账号，方案引用习惯；同一习惯的方案版本唯一。初始手动确认方案无需计数和计时目标。
- **设计变更与理由** 无。账号表及已有账号不修改；外键使用限制删除，避免删除账号或习惯时级联丢失业务数据。
- **验证** 在最新 main（`74dd55c`）上用本机 WSL 的 .NET 10.0.115 构建，0 警告、0 错误；用 PostgreSQL 16 独立测试库运行 `scripts/test-data-model.py` 的空库及已有账号库测试，均通过，测试库已删除。CI 使用仓库 Compose 的 PostgreSQL 17，待提交后验证。
- **后续** 登录状态与令牌和退出接口的联动由 #35、#48 完成；创建和查询习惯接口由 #42、#43 完成。迁移 Down 会删除新表及其数据，仅在隔离库使用。

## 2026-12-08 创建习惯入口与表单

- **关联** Issue #44。
- **更新** 在登录后的首页增加创建入口、名称输入和初始确认打卡方式展示；名称去除首尾空格后须为 2–30 字符，符合规则时可进入方案预览。增加名称边界单元测试。
- **设计变更与理由** 无。服务端保存由后续 Issue #45 接入。
- **验证** `:app:testDebugUnitTest :app:assembleDebug` 构建成功，2 个名称规则测试通过；模拟器中已验证入口、表单和名称边界。
- **后续** 在 #45 接入保存状态、失败重试和返回首页。

## 2026-12-07 注册邮箱验证码

- **关联** [#31](https://github.com/CasttiFlorenz/HabitRaid/issues/31)
- **更新** 新增 Resend 发码接口、验证码迁移和 Android 注册交互。验证码 10 分钟有效，每个邮箱 60 秒内只可成功发码一次，每个验证码最多校验失败 5 次。
- **设计变更与理由** 注册请求新增 `code` 字段，验证邮箱所有权。新注册密码要求 8 至 128 字符且同时包含字母和数字。已有账号继续使用现有登录规则。
- **验证** 后端构建通过。CI 增加验证码与账号生命周期测试。真实投递、数据库迁移和 Android 整包联调待验证。

## 2026-12-07 项目开发 SOP 与缺陷复测

- **更新** 明确测试失败、修复、复测、审核与发布的交接条件，同步 Issue 和 PR 模板。
- **设计变更** 无产品设计变更。
- **验证** 检查本地文档链接和模板。流程待下一次真实 PR 演练。

## 2026-12-03 项目文档与协作规范

- **关联** 本地初始化阶段，远程 Issue 和 PR 尚未创建。
- **更新** 整理项目概况、技术选型、环境搭建、协作规范及日志，加入 Issue 和 PR 模板。
- **设计变更与理由** 无系统设计变更。引入可追溯的协作记录，便于审核实现并整理作业 3 的设计变更。
- **验证** 核对文档路径和 Git 状态。本次变更仅涉及文档和模板。

## 2026-11-30 Android 预览与账户开发基线

- **关联** 本地初始化阶段，尚无 Issue 或 PR 编号。
- **更新** 搭建 Android、ASP.NET Core、PostgreSQL 与 Nginx，接通账户注册、登录和鉴权，加入 EF Core 迁移与 Windows 启动脚本。
- **设计变更与理由** Android 最低版本暂设 API 26，为原型提供明确构建目标，兼容性仍需验证。开发环境使用绑定回环地址的 HTTP，便于模拟器联调。Android 登录状态暂存内存，先验证账户链路。生产 TLS 与持久会话待设计。
- **验证** 后端容器就绪，注册与登录接口验证通过。APK 构建和安装通过，模拟器显示登录页。模拟器内的注册和登录操作未点测。

## 2026-12-07 工程规约

新增 [工程规约](../standards/README.md)，统一后续开发的分层、命名、HTTP 契约及数据库迁移约定。F02 的请求响应作为待实现契约供前后端联调。沿用现有账户表和认证路由，本次只更新文档。

## 2026-12-07 Android 调试打包

[PR #2](https://github.com/CasttiFlorenz/HabitRaid/pull/2) 展开 README 目录，并针对间歇性的 `:app:packageDebug` 失败调整构建配置。默认 512 MiB 堆下，本地干净构建期间老年代采样占用约 99.9%。将 Gradle 堆上限提高至 2 GiB，并在 CI 启用异常堆栈。此前失败日志只有打包器外层异常，具体触发条件仍待确认。

本地使用 JDK 21 清理后重新构建，39 个构建任务实际执行，生成的调试 APK 通过 v2 签名校验。Android 单元测试任务显示 `NO-SOURCE`。

## 新记录模板

```markdown
## YYYY-MM-DD 更新标题

- **关联** Issue、PR 或已知提交链接
- **更新** 新增、修改或移除的功能与文件
- **设计变更与理由** 原设计、实际变更、原因与影响。无差异时填“无”
- **验证** 执行的检查、结果和未验证项
- **后续** 剩余工作或待验证问题
```

## 账号模块分层

Presentation 承接 HTTP 与 Bearer 响应，Application 的 IdentityService 编排注册和登录，只通过 IAccountRepository 查询或保存账号。Domain 的 Account 独立于 HTTP 与 EF Core。Infrastructure 实现数据库查询并处理邮箱唯一约束冲突。Program.cs 负责装配，共用的上下文与迁移仍在 Persistence。后续模块沿用此依赖方向，多实体写操作由用例统一控制提交边界。

如果实现修改了图中的设计，负责人须在开发日志中写明图名和章节、原设计、实际改动、原因及影响，并关联 Issue/PR；同步更新受影响的图或标明待更新位置。

## 2026-12-09 Android 注册入口与登录引导

- **关联** Issue #32；本地分支 `feat/32-registration-flow`，未推送或创建 PR。
- **更新** 登录页的注册入口改为独立注册表单，加入邮箱、密码和确认密码提示。注册失败时保留输入供修改重试；成功后返回登录表单并保留邮箱。补充注册状态及输入规则单元测试。
- **设计变更与理由** 注册不再复用登录按钮直接提交，避免误操作，并让成功与失败反馈对应清晰的后续操作。账户接口及后端契约未变。
- **验证** 本地执行 `:app:testDebugUnitTest :app:assembleDebug --offline`，4 项单元测试通过，APK 构建成功；模拟器端完整交互待手动确认。

## 2026-12-09 应用运行期登录身份

- **关联** Issue #36；与 #32、#44 一起保存在 `feat/32-44-android-forms`，本次更新未推送。
- **更新** 登录后在运行期保留访问凭据，首页可再次请求本人资料，无需重新输入密码。登录失效时清除当前身份并返回登录状态。
- **设计变更与理由** 沿用现有登录和本人资料接口，仅在 ViewModel 内保存本次运行所需凭据；冷启动恢复不在本任务范围。
- **验证** `:app:testDebugUnitTest :app:assembleDebug --offline` 通过；新增重复读取本人资料及身份失效测试。模拟器交互待手动确认。

## 2026-12-09 登录结果与重试

- **关联** Issue #37；沿用 `feat/32-44-android-forms`，未推送。
- **更新** 错误密码时保留登录页与输入，提示修改后重试；正确凭据进入显示本人邮箱的首页。补充失败后重试成功的单元测试。
- **设计变更与理由** 无。顺带将 #32 的 Android 密码提示和校验补齐为 8 至 128 字符且同时含字母与数字，与 #31 的设计要求对齐；后端规则仍待 #31 交付。
- **验证** Android 单元测试与 APK 构建通过；模拟器完整登录重试待手动确认。
