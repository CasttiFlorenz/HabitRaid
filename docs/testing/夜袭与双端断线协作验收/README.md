# 夜袭与双端断线协作验收

本目录记录 #222、#223 的新增验收，实际过程及 11 张截图见 [验收报告](report.md)。

复跑命令：

```powershell
python scripts/test-night-acceptance.py
python scripts/test-raid-collaboration.py
```

- [夜袭专项结果](night-results.json)：精确无盾伤害、两项周豁免、全勤、白天行动与跨周救援。
- [协作专项结果](collaboration-results.json)：双端状态、行动与流水对应、未参战账号订阅拒绝。
- [手动场次复核](manual-verification.json)：按实际战况版本记录操作时间、角色、贡献、余额与关联流水。

护盾、回滚、离线补算等已覆盖内容引用[前一轮记录](../空库注册与备战启动验收/report.md)，不复制报告或测试实现。

隔离手动场景可通过 `python scripts/prepare-raid-collaboration.py` 准备，依赖本机保留的测试队伍及私有账号文件。脚本保留已有场次，不重置数据。网络断连使用仅作用于乙模拟器的临时无效代理；恢复后关闭代理。
