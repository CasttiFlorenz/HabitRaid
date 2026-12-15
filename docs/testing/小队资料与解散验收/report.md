# #119 小队资料编辑、读取和解散的后端验收

2026-12-15 16:01–16:02（北京时间），[生产代码基线 4daba5f](https://github.com/CasttiFlorenz/HabitRaid/commit/4daba5f8e032bfbbee85acd1033e4cadd834bdc2)。[Issue #119](https://github.com/CasttiFlorenz/HabitRaid/issues/119) 的后端场景通过。队长变更后，双方沿用原登录会话即可从列表与详情读到一致的新权限。Android 页面刷新和按钮行为未纳入本次验收。

## 实测结果

测试使用四个临时账号、本机 .NET 10 API 和一次性 PostgreSQL 17.12 数据库。通过真实 HTTP 调用接口。注册验证码由测试程序写入隔离库，未发送邮件。并发场景使用未提交的成员插入事务模拟加入，队长交接场景通过真实建队、邀请、加入和转让接口建立数据。

| 验收场景 | 实际结果 |
| --- | --- |
| 资料修改和读回 | 队长可修改名称、描述、可见性和成员上限。返回值与重新读取的详情一致。普通成员编辑或解散返回 403，非成员写入返回 404。 |
| 加入与缩容并发 | 第三名成员正在加入时尝试将上限降为 2，接口返回 409 和 `below_member_count`，完成后人数为 3。 |
| 加入与解散并发 | 未确认解散返回 400。确认后保留解散时的 3 名成员，提前退出者不能读取历史，历史名单不含用户后续昵称或头像。 |
| 交接后权限与版本 | 版本 1 时乙是成员。甲转让给乙后版本升至 2，甲为成员，乙为队长。每人从列表和详情读到的本人权限一致。甲按版本 2 编辑和解散均返回 403 和 `leader_required`，乙按版本 1 执行相同操作均返回 409 和 `squad_version_conflict`。 |
| 新队长编辑 | 乙提交版本 2，名称由 Day Readers 改为 Night Readers，描述同步修改，可见性从私密改为公开，上限从 4 改为 3。双方都读回版本 3 和新配置。 |
| 解散失败回滚 | 针对测试小队临时设置约束 `TestRejectDisband119`，拒绝最后一次小队状态写入。API 返回 500，PostgreSQL 返回 23514。队伍仍为 Active、版本 3、两名成员，邀请码预览仍返回 200。 |
| 重试与旧码失效 | 移除测试约束后，乙使用同一版本重试，返回 200。双方活跃列表均移除该队，历史详情显示两人且无编辑或解散权限。非成员查询历史返回 404，旧码预览与加入均返回 410 和 `invitation_revoked`。 |

重试后直接查库，状态为 `Disbanded`，版本为 4，结束原因为解散的成员关系共 2 条，已撤销邀请共 1 条。临时 API 与数据库在测试结束后清理。

## 复跑

本次调用 [test-squads.py](../../../scripts/test-squads.py) 的 `verify(base, sql)`，其中包含新增的 `verify_settings_after_transfer`。现有 [API integration](../../../.github/workflows/ci.yml) 已调用该脚本。以下命令用于在仓库根目录用独立 Compose 项目复跑，API 仅映射到本机随机端口。

```powershell
$env:COMPOSE_PROJECT_NAME = "habitraid-119-" + [guid]::NewGuid().ToString("N")
$env:POSTGRES_PASSWORD = [guid]::NewGuid().ToString("N")
$env:RESEND_API_KEY = "local-test-only"
$compose = @("-f", "compose.yaml", "-f", "compose.data-model-test.yaml")
try {
    docker compose @compose up -d --build db api
    if ($LASTEXITCODE -ne 0) { throw "启动失败" }
    $env:HABITRAID_TEST_URL = "http://" + (docker compose @compose port api 8080).Trim()
    curl.exe -fsS --retry 30 --retry-delay 2 --retry-all-errors "$env:HABITRAID_TEST_URL/health/ready"
    if ($LASTEXITCODE -ne 0) { throw "API 未就绪" }
    python scripts/test-squads.py
    if ($LASTEXITCODE -ne 0) { throw "验收失败" }
} finally {
    docker compose @compose down -v
}
```

本次本机运行的测试脚本 SHA-256 为 `127164c067de107b8b791d24ee83ee4482d38b325ed330012ccdaa638bf21917`，API 程序集 SHA-256 为 `22e1e4e28634dce23a0d21b7651db29060d9017246c9cd99e0ab3ef4dbaa13ef`。
