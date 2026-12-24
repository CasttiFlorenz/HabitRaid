# #357 多人审核、失败重试与入账一致性

对应 [Issue #357](https://github.com/CasttiFlorenz/HabitRaid/issues/357)，设计依据为 [CHANGELOG F13](../../../CHANGELOG.md#f13-图文打卡与队友审核) 和 [挑战与互审接口](../../standards/CHALLENGE_REVIEWS.md)。

## 执行

需要 Docker Compose。无需本机 .NET SDK、真实同学账号、邮件服务或模型密钥。

```sh
python scripts/test-review-concurrency.py
```

也可复用从当前源码构建的镜像；旧镜像可能不包含 #349 的接口和迁移。

```sh
docker build -f deploy/Dockerfile -t habitraid-review357:local .
python scripts/test-review-concurrency.py --api-image habitraid-review357:local
```

脚本创建随机命名的 `habitraid-review357-*` Compose 项目、数据库、密钥卷和动态回环端口。A、B、C 均为临时 `example.test` 账号，经现有注册和邀请码接口组成小队。只修改该项目内的测试数据，结束时清理容器和卷。禁用继承的模型配置。

## 复用与覆盖

- `test-challenge-reviews.py`：真实图片上传夹具和已有互审契约；保留原脚本的边界与权限检查。
- `test-squad-invitations.py`：注册验证码、账号、小队、邀请码加入、认证 HTTP 和 readiness 检查。
- `test-data-model.py`：隔离 Compose 项目、动态端口、PostgreSQL SQL 和资源清理。
- `test-raid-preparation.py`：屏障同步的双请求并发工具。
- `test-checkins.py`：沿用计时器测试行的时间夹具，不改变主机或共享服务时间。

按序执行全拒、先拒后通过、双人同时通过、同日第二笔通过、提交与审核回执丢失后重放、写流水故障回滚及重试、普通计数和计时。每次提交前后、每次决定后核对周进度、余额、流水和有效记录；将公开余额/流水 API 与 PostgreSQL 原始记录逐项比较，审核人余额始终为零。已通过、全拒和相反决定重放须保持完整快照不变。

并发通过使用新习惯，断言两个响应奖励分别为 0 和 1，数据库仅新增一条打卡和流水。该习惯同日第二笔通过时，周次数再加 1，余额和流水不变。失败注入使用仅作用于 A 的流水触发器；通过非事务序列证明请求确实到达流水写入，随后比较审核票、提交状态、打卡、余额和流水的完整快照。

“断线重放”固定复现服务端提交完成、客户端未读到回执的情况：收到成功 HTTP 响应头后关闭连接，不读取响应体；先核对数据库已提交，再使用相同请求重试。它不模拟真实设备断网或请求尚未到达服务器的情况，不交付虚构的网络录像。

## 证据与 CI

运行后在 `artifacts/review-concurrency/` 生成：

- `results.json`：源码版本、环境、各阶段 API/数据库快照、HTTP 写请求结果、预期与实测增量及清理结果。
- `results.md`：脱敏结果表，列顺序为周进度、账号余额、流水条数、该习惯有效打卡数。
- `compose.log`：最近的脱敏容器日志。注入失败对应的 500 是预期结果。
- `build.log`：仅启动/构建失败时产生的诊断。

GitHub Actions 的独立 `review-concurrency` 任务执行同一脚本，成功或失败均上传证据。本地实测记录见 [RESULTS.md](RESULTS.md)。报告不保存密码、令牌、邀请码、原图或留言。实际设备验收、跨周隐私及跨功能端到端流程仍由 #358、#359 承接。
