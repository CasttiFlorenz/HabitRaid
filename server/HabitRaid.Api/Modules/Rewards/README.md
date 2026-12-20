# Rewards

用户通过 [本人资料接口](../Identity/README.md#头像框) 佩戴或卸下拥有的头像框，佩戴选择与副本发奖独立。

## 副本奖励入账（#230、#231）

`RaidSettlementGrants` 消费 #229 的 `RaidReward`。调用方在同一个结算事务内依次调用 `GrantExperienceAsync(runId, reward, experienceRuleVersion, ct)` 和 `GrantItemAsync(runId, reward, ct)`，保留实际获得的经验和物品报告数据。无经验或物品时相应方法返回 null。

经验来源使用场次编号及账号唯一定位，调用现有 `ExperienceService` 更新等级和累计经验，并随来源保存原经验与等级。即使其后又获得经验，重试仍返回首次发奖的经验与等级前后值。物品按账号和物品编号去重，已拥有的物品保留当前佩戴选择，并登记本场来源。旧经验记录缺乏历史快照或旧库存没有场次来源时保留原值。

参见[经验与物品发放验收](../../../../docs/testing/经验与物品发放验收/report.md)。

结算、奖励流水与用户成长。
