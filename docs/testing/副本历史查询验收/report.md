# 副本历史查询验收（#238，本地联调草稿）

前置 #237 报告接口仍待交付。本地历史查询使用冻结参战名单鉴权，已在真实 API 和一次性 PostgreSQL 16 中验证。

`GET /api/v1/raid-runs/history?pageSize=20&cursor=<可选>` 要求 Bearer 会话，返回 `{items,nextCursor}`。条目包含场次编号、开战时队伍编号和名称、结束时间、结果及结算阶段。客户端可用场次编号进入 #237 的报告接口。

按结束时间和场次 UUID 倒序读取，页大小允许 1 到 100，非法参数返回 `400 invalid_pagination`。首次省略 cursor，后续原样传回 nextCursor，末页值为 null。空账号返回 `{"items":[],"nextCursor":null}`。

同一结束时间下的两条记录，通过 UUID 稳定分成两页，重试结果相同。新增较晚的第三场后旧游标继续读取下一页，既有记录未重复。原队员退队后仍有前两场，后来入队者只有第三场；改换 accountId 查询参数不能读取他人历史。响应仅含摘要，未返回私人奖励。

本地验证通过。构建零警告、零错误，测试入口为 `python scripts/test-raid-history.py`。待 #237 解阻后补充报告跳转的接口联调，再提交 PR。
