# 小队邀请验收（#111）

关联：[Issue #111](https://github.com/CasttiFlorenz/HabitRaid/issues/111)，基于主线 `77eef6c`。接口、状态与 #112 接入规则见 [API 契约](../../standards/API.md#f07-小队邀请码111)，迁移与密钥配置见 [数据库规约](../../standards/DATABASE.md#邀请签发与密钥111)。

## 1. 运行摘要

| 项目 | 实测记录 |
| --- | --- |
| 本地时间（Asia/Shanghai） | 2026-12-14 15:42:36–15:43:26 |
| Compose 项目 | `habitraid-invite-test-26563f43` |
| 集成结果 | 16 组全部通过 |
| 单元与回归 | 可控时钟及既有 Identity 测试、小队 API、EF 漂移及空库/旧库升级通过 |
| 进程 / 清理退出码 | 0 / 0，数据库与密钥卷已删除 |
| 日志扫描 | 未发现本次邀请码明文 |
| 原提交 CI | `dee92a8` 的 [运行结果](https://github.com/CasttiFlorenz/HabitRaid/actions/runs/49239162616) 全部通过 |

## 2. 场景与结果

| 场景 | 实测结果 |
| --- | --- |
| 四接口未登录或伪造会话 | 401，无私人数据 |
| 空库及旧摘要邀请升级 | 原 ID/摘要保留，新增列为空；旧码不可预览，可重新签发 |
| 普通成员、非成员管理及无效请求编号 | 403 / 404 / 400 |
| 签发、元数据与重试 | 46 字符，86400 秒；摘要匹配，加密副本存在；同请求返回原邀请 |
| 预览字段与私密范围 | 仅规定配置、人数及期限，无成员信息或代码；常规私密详情/名单仍拒绝 |
| 伪造、错误格式及已是成员 | 404 / 404 / 409 |
| 强制重建 API 容器 | 密钥卷保留，原会话和邀请码可继续使用 |
| 轮换、撤销及旧请求重放 | 旧码 410；旧请求不激活旧码或替换当前邀请；重复撤销时间不变 |
| 到期 | 调整隔离库到期夹具后，API 返回 410 invitation_expired |
| 满员 | 重新读取实际人数，返回 409 squad_full |
| 轮换插入故障 | 500；数据库仅原邀请，仍 active 且可预览 |
| 同请求及不同请求并发签发 | 相同请求仅 1 行；不同请求轮换后仅 1 条未撤销邀请 |
| 撤销与预览交错 | sequence 确认撤销已到临界区后延迟 2 秒，预览等待队伍锁，重读后返回 410 |
| 解散 | 不能继续签发或预览 |
| 每账号限流 | 超额账号 429，其他账号仍可管理和预览 |
| 退出及既有小队回归 | 退出后 401；创建、查询、配置、解散、并发及历史权限回归通过 |

单元测试覆盖随机格式、摘要差异、非法格式、签发前、到期前一个 tick、恰好到期、到期后，以及撤销、满员、已加入和解散条件。

迁移验收先恢复上一版表结构及索引、写入旧摘要邀请，再执行真实 Up。空库、仅账号旧库、旧习惯/方案库和遗留日程库均升级成功；EF 模型无待迁移变更，故意移除列可检测漂移。本地使用锁定的 EF 10.0.9 生成 SQL，并执行原数据模型脚本的全部断言。

## 3. 脱敏响应与数据库核对

实际预览响应：

```json
{
  "invitationId": "daf2241b-2fa5-49f7-a4e9-99049f38887b",
  "squadId": "897dc38f-f243-431c-9c90-25f1139a2c4b",
  "name": "Private readers",
  "description": "Evening club",
  "visibility": "private",
  "memberLimit": 5,
  "memberCount": 2,
  "expiresAtUtc": "2026-12-15T07:42:55.627506Z"
}
```

逐字段核对确认无成员字段及邀请码。签发核对为 `codeLength=46`、`lifetimeSeconds=86400`、`hashMatches=true`、`protectedCopyPresent=true`；轮换故障后 `invitationRows=1`、`originalStillActive=true`；并发后 `retryRows=1`、`unrevokedAfterRotation=1`。

## 4. 复跑与 CI

[单元测试](../../../server/HabitRaid.Identity.Tests/SquadInvitationTests.cs)和[集成脚本](../../../scripts/test-squad-invitations.py)的标准命令：

```sh
dotnet run --project server/HabitRaid.Identity.Tests
python scripts/test-squad-invitations.py
```

集成脚本按仓库 Dockerfile 构建 API，自行创建随机 Compose 项目、PostgreSQL 17 数据卷、密钥卷和回环端口。账号为合成数据，验证码直接写入测试库；结束清理容器及卷。

本机使用缓存 .NET 10 SDK 发布当前源码、构建具备同样非 root 用户和密钥目录的临时镜像，实际执行 `python scripts/test-squad-invitations.py --api-image habitraid-invitations-verified:local`。镜像参数仅替代构建产物，数据库与密钥仍独立创建。

[CI](../../../.github/workflows/ci.yml) 的 `squad-invitations` 使用标准命令，上传 `artifacts/squad-invitations/` 中运行时生成的 `results.json`、`database-comparison.json`、容器及可选构建日志。上传列表不包含密钥或本地构建输出；发现邀请码泄漏时先脱敏日志，再将任务标为失败。后续结果以新提交的 Checks 为准。
