# 经验入账与资料展示验收（#165）

基线为 b69ea70。使用 .NET 10、PostgreSQL 17、Android API 35 模拟器和调试包。两名用户均通过注册接口建立，邮箱来自 example.test。仅测试库预置注册验证码，无外发邮件。

## 同一账号四次对账

| 阶段 | 数据库累计经验 / 等级 | 入账行数 | GET /api/v1/auth/me 累计经验 / 等级 | Android 累计经验 / 等级 | 本级进度 |
| --- | --- | --- | --- | --- | --- |
| 初始 | 0 / 1 | 0 | 0 / 1 | 0 / 1 | 0 / 10 |
| 来源 A 加 4 | 4 / 1 | 1 | 4 / 1 | 4 / 1 | 4 / 10 |
| 来源 B 加 6 | 10 / 2 | 2 | 10 / 2 | 10 / 2 | 0 / 20 |
| 重放来源 B | 10 / 2 | 2 | 10 / 2 | 10 / 2 | 0 / 20 |

初始无成长行时按资料接口默认值读取 0 点、1 级。测试入口在事务里调用 F05-09 的 ExperienceService.PostAsync，使用版本 1 曲线。两次入账返回 Added=true，重放同一来源、金额和版本返回 false。脚本只查询成长表和流水，没有直接更新等级。

退出登录并输入原账号密码后仍为 10 点、2 级，距下级还有 20 点。再退出并登录对照账号，显示 0 点、1 级，经验流水为零。脚本核对页面邮箱以识别当前用户。

| [重登原账号](relogin.png) | [未获奖账号](control.png) |
| --- | --- |
| ![重登后累计 10 点](relogin.png) | ![对照账号累计 0 点](control.png) |

## 复现

准备独立、已解锁的 1080 × 2400 模拟器，使用默认显示比例，adb 在 PATH 上。使用新安装的验收包。以下命令从仓库根目录运行，按实际设备修改序列号。

~~~powershell
Push-Location android
.\gradlew.bat '-PacceptanceApplicationId=com.habitraid.acceptance165' :app:assembleDebug
Pop-Location
adb -s emulator-5570 install android/app/build/outputs/apk/debug/app-debug.apk
python scripts/test-profile-growth.py --serial emulator-5570
~~~

默认需空闲的 8080 端口。本次 8080 已占用，在 git archive 导出的 Android 临时副本中，仅将 ServerRepository.kt 的 10.0.2.2:8080 换为 10.0.2.2:18165，测试命令追加 `--port 18165 --api-image habitraid-readiness:local` 复用同版发布镜像。保留原仓库客户端配置和已有服务。

脚本自动构建测试入口，在独立 Compose 项目启动 API 和数据库，用 UI Automator 读实际界面，输出六张原始截图到 artifacts/issue165，最后销毁临时容器和卷。重复运行前请在专用模拟器重新安装干净的验收包。该测试覆盖发奖到展示，未模拟副本发奖调度。
