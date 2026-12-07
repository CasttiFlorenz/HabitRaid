# Identity

账户、认证与角色权限。

## 账号模块分层

Presentation 承接 HTTP 与 Bearer 响应，Application 的 IdentityService 编排注册和登录，只通过 IAccountRepository 查询或保存账号。Domain 的 Account 独立于 HTTP 与 EF Core。Infrastructure 实现数据库查询并处理邮箱唯一约束冲突。Program.cs 负责装配，共用的上下文与迁移仍在 Persistence。后续模块沿用此依赖方向，多实体写操作由用例统一控制提交边界。
