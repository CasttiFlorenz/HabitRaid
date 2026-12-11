# 未登录访问与创建失败完整性验收

关联：[Issue #51](https://github.com/CasttiFlorenz/HabitRaid/issues/51)、[Issue #47](https://github.com/CasttiFlorenz/HabitRaid/issues/47)。

## 实现与运行

测试代码：[test-private-data-integrity.py](../../../scripts/test-private-data-integrity.py)。复用现有 `test-data-model.py` 的 Compose、迁移就绪检查和 SQL 执行工具，以及 `test-account.py` 的验证码种子工具。

在仓库根目录执行（Python 3 标准库、Docker Compose，无需本机安装 .NET SDK）：

```sh
python scripts/test-private-data-integrity.py
```

每次生成随机 Compose 项目名，使用独立 PostgreSQL 17 数据卷和回环地址随机 API 端口，从本地代码构建 .NET 10 API 并执行迁移。脚本不接受外部 API 或数据库地址；故障注入只作用于本次新建的测试库。注册验证码直接写入测试库，无需真实邮件服务或密钥。`finally` 中保存日志并执行 `down -v --remove-orphans`。

生产接口已经通过 `RequireAuthorization()` 保护资料、习惯列表与创建；`HabitRepository.TryCreateAsync` 将习惯和方案交给同一次 `SaveChangesAsync`，由 EF Core 的关系数据库事务保证原子性。本次补充实际 PostgreSQL 与 HTTP 的验收测试，未修改生产接口或事务实现。

## 实际结果

2026-12-11 14:36:22–14:37:13（Asia/Shanghai），本地 Docker 执行退出码 **0**，13 项检查全部通过。项目名 `habitraid-integrity-test-9a133989`，容器及数据卷清理退出码 **0**。

表中记录数为 `Habits / CheckInPlans`。原始逐行前后快照见 [results.json](results.json)，包括 HTTP 状态、故障触发次数及清理结果。快照仅包含本次生成的合成习惯和方案，无密码或登录令牌。

| 检查 | HTTP | 前 → 后 | 结果 |
| --- | --- | --- | --- |
| #47 成功创建，名称去除两端空白 | 201 | 0/0 → 1/1 | 通过；归属账号正确，方案关联该习惯，版本 1、ManualConfirmation |
| #51 无凭据读取本人资料 | 401 | 1/1 → 1/1 | 通过；空响应体 |
| #51 无凭据读取习惯列表 | 401 | 1/1 → 1/1 | 通过；空响应体 |
| #51 无凭据创建习惯 | 401 | 1/1 → 1/1 | 通过；空响应体，无新增记录 |
| #47 非法名称：null、空串、空白、1 字符、31 字符、含 NUL（6 项） | 400 | 每项 1/1 → 1/1 | 通过；invalid_habit_name，完整行快照相等 |
| #47 方案写入故障 | 500 | 1/1 → 1/1 | 通过；习惯与方案均无残留，原有数据完整 |
| #47 解除故障，同一 requestId 重试 | 201 | 1/1 → 2/2 | 通过；新增一组关联记录 |
| #47 重复提交已成功的重试请求 | 201 | 2/2 → 2/2 | 通过；返回相同习惯，无额外记录 |

## 关键证据

匿名检查在已创建私人资料和习惯后执行，先确认带令牌可读取资料和列表，再使用全新的无 Cookie、无 Authorization、无代理凭据的 HTTP opener 发起三个请求，逐次检查 401、空响应体和数据库快照完全相等。

故障注入使用 PostgreSQL `BEFORE INSERT ON CheckInPlans` 触发器：先确认待关联习惯已在事务内可见，再递增不随事务回滚的测试 sequence，最后抛出 `integrity_injected_plan_failure`。测试断言 sequence 恰好触发一次，因此可确认请求确实走到了方案写入，而非在其他步骤提前失败。API 返回 500 后，从独立 SQL 连接读取两张表，断言与写入前完整行快照相等，并通过列表接口确认失败的习惯不可见。触发器、函数与 sequence 随后在 `finally` 中删除，再验证恢复与幂等重试。

本次容器日志同时包含 PostgreSQL 和 API 的 `integrity_injected_plan_failure`，对应预期的故障注入。

## CI 与产物

[ci.yml](../../../.github/workflows/ci.yml) 新增独立任务 `private-data-integrity`，在 push、目标为 main 的 PR 和手动触发时执行上述命令。无论成功失败，都上传 `private-data-integrity-results` artifact：

- `results.json`：逐项数据库前后快照与状态；
- `compose.log`：API 和数据库日志，包含故障注入证据。

本地产物位于被 Git 忽略的 `artifacts/private-data-integrity/`。本记录附带一次成功运行的 JSON 副本供代码审查；每次 CI 会产生对应运行的新证据。

本地复测基于分支 `47-51-integration-tests` 的远端基线 `4ce30fc`。远端执行结果见[分支 Actions 记录](https://github.com/CasttiFlorenz/HabitRaid/actions?query=branch%3A47-51-integration-tests)。PR 可使用 `Closes #51`、`Closes #47`，附上述测试路径、命令、实际结果及对应 Actions 链接。
