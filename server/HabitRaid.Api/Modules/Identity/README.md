# Identity

账户、认证与角色权限。

## 账号模块分层

Presentation 承接 HTTP、Bearer 响应和会话授权。Application 的 IdentityService 校验注册输入，LoginService 校验登录密码、创建会话及结束当前会话。Infrastructure 的仓储查询账号、事务内消费验证码并保存账号，以及按账号和会话编号查询和更新会话。Program.cs 负责装配，共用的上下文与迁移在 Persistence。接口、数据表和兼容性见 [HTTP API 契约](../../../../docs/standards/API.md)与 [PostgreSQL 规约](../../../../docs/standards/DATABASE.md)。
