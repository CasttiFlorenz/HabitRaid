# Identity

账户、认证与角色权限。

## 账号模块分层

Presentation 承接 HTTP、Bearer 响应和会话授权。Application 的 IdentityService 校验注册输入，LoginService 校验密码、管理会话及生成刷新凭据。Infrastructure 在事务内消费验证码并保存账号，通过 PostgreSQL 条件更新原子轮换会话的刷新令牌摘要。刷新凭据只以摘要落库，30 天截止时间由会话创建时间计算。Program.cs 负责装配，共用的上下文与迁移在 Persistence。接口、数据表和兼容性见 [HTTP API 契约](../../../../docs/standards/API.md)与 [PostgreSQL 规约](../../../../docs/standards/DATABASE.md)。
