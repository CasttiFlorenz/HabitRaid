# Identity

账户、认证与角色权限。

## 头像框

`PUT /api/v1/auth/me/avatar-frame` 只接受本人的已拥有头像框，显式传 null 卸下，重复操作幂等。服务端从 UserItems 选择本人所有的物品并写入 UserProgresses，保留等级和经验。成功后个人资料、物品和活跃小队成员展示同一选择。详见 [API 契约](../../../../docs/standards/API.md)。

## 账号模块分层

Presentation 承接 HTTP、Bearer 响应和会话授权。Application 的 IdentityService 校验注册输入，LoginService 校验密码、管理会话及生成刷新凭据。Infrastructure 在事务内消费验证码并保存账号，通过 PostgreSQL 条件更新原子轮换会话的刷新令牌摘要。刷新凭据只以摘要落库，30 天截止时间由会话创建时间计算。Program.cs 负责装配，共用的上下文与迁移在 Persistence。接口、数据表和兼容性见 [HTTP API 契约](../../../../docs/standards/API.md)与 [PostgreSQL 规约](../../../../docs/standards/DATABASE.md)。

## 找回密码与注销

设置 `ACCOUNT_RECOVERY_RESET_LINK_BASE_URL` 指向部署后的 HTTPS 重置页面（Compose 映射到 `AccountRecovery__ResetLinkBaseUrl`），并提供现有 Resend 邮件配置。客户端从重置链接的 fragment 读取 token，通过 JSON 提交新密码。账号恢复请求进入后台队列并立即返回通用响应。队列随 API 实例运行，发生发送失败或重启后可重新发起请求。

密码重置只保存随机 token 的摘要。有效期 10 分钟，成功消费后以同一事务更新密码和结束所有会话。登录提交时锁定并重新检查已验证的密码摘要，避免旧密码的并发登录绕过撤销。

注销申请保留 30 天，期间可使用当前密码取消。后台定期处理到期申请，也会重试回滚的清理事务。删除范围包括当前已实现的账号私有习惯、打卡、行动点、Agent 草稿、验证码、重置记录与登录会话等。审计仅保留随机事件编号及 UTC 日期。以后接入小队成员或共享历史时，应在新增持久化模型的同一个变更中接入退出、队长转让和匿名化规则。

在 Docker 可用时运行 `python scripts/test-account-recovery.py`，使用临时 PostgreSQL 数据卷和假邮件接收端。
