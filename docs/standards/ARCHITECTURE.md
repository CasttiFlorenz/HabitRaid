# 架构、分层与命名

## 后端按业务模块组织

沿用 ASP.NET Core 模块化单体。先按用例归属选择 `Modules/Identity`、`Habits`、`CheckIns` 等业务目录，再在模块内分职责。全局数据库映射和迁移放在 `Persistence`，实时连接入口在 `Realtime`。设计中的 BCE（边界、控制、实体）落实到以下代码职责。

| 职责 | 在“创建习惯”里做什么 |
| --- | --- |
| Boundary · HTTP 端点 | 读取请求 DTO、提取认证身份、传递取消信号，把用例结果转换成 HTTP 响应。 |
| Control · 用例逻辑 | 校验习惯、日程和方案，核对重试请求摘要，在同一事务保存三份配置后返回结果。 |
| Entity · 业务实体 | Habit 表达账号归属。HabitSchedule 和 CheckInPlan 各自保留版本。 |

简单查询可沿用现有 Minimal API 写法。涉及多实体写入、并发或多个入口共用的规则时，将用例逻辑提取到所属模块。跨模块操作调用规则的所有者，例如打卡触发发点时由奖励逻辑记账。Agent 生成的候选方案以草稿保存，用户确认后由确定性的业务用例激活。

## Android 按状态驱动界面

Compose 页面渲染 UI 状态并上报用户操作；ViewModel 使用 StateFlow 表达加载、成功和错误；Repository 管理网络访问、响应解析和会话。创建失败时 ViewModel 保留已输入名称并恢复保存按钮。切换账号后，旧请求即使返回也不能覆盖新账号的列表。令牌仅交给会话与网络层使用。

## 命名速查

| 对象 | 约定 | 示例 |
| --- | --- | --- |
| C# 类型、公开属性 | 英文 PascalCase，实体用单数名词 | `Habit`、`AccountId` |
| C# 方法、参数和局部变量 | 方法用动词开头的 PascalCase，参数与局部变量用 camelCase；新增普通 Task 方法用 Async 后缀 | `CreateHabitAsync`、`accountId` |
| Kotlin 类型、函数和属性 | 类型 PascalCase，函数和属性 camelCase；返回 Unit 的 Compose 界面函数用 PascalCase | `HomeViewModel`、`createHabit`、`HabitListScreen` |
| 传输模型 | 明示操作和用途，文件名与主要类型一致 | `CreateHabitRequest`、`HabitResponse` |
| 布尔与时间字段 | 布尔名可读作判断；时间名说明发生的事件 | `isActive`、`createdAt` |
| 同一概念跨层 | 沿用模块已有词汇，在边界做大小写转换 | C# 属性 `AccountId` → JSON `accountId` → Kotlin 属性 `accountId` |

业务名沿用设计与已有映射，例如账户在当前代码中是 Account。新代码避免为同一概念另造 User、Member 等别名；小队成员关系则有独立业务含义。

## 账号模块分层

Presentation 承接 HTTP 与 Bearer 响应，Application 的 IdentityService 编排注册和登录，只通过 IAccountRepository 查询或保存账号。Domain 的 Account 独立于 HTTP 与 EF Core。Infrastructure 实现数据库查询并处理邮箱唯一约束冲突。Program.cs 负责装配，共用的上下文与迁移仍在 Persistence。后续模块沿用此依赖方向，多实体写操作由用例统一控制提交边界。
