# 最低 Android 版本与厂商真机验收

## Android 8.0（API 26）模拟器

2026-11-27 使用专用 Google APIs x86_64 镜像（修订版 16），竖屏 1080 × 1920、420 dpi。脚本先确认应用尚未安装，经系统设置切换飞行模式，并在安装前、首次进入明细、保存后和重开后查询系统默认网络。使用基于 `<private-development-baseline-08>` 的 Debug APK，应用 ID 为 `com.yuanbao.ledger`，`minSdk` 为 26，`targetSdk` 为 35。

首次启动和结束进程后的重开均离线播完开屏动画。脚本按进程核对开屏结束日志，等淡出后再截取明细。记账操作都通过实际控件完成。重开前停止应用，复制专用模拟器上的 Room 数据库及存在的 WAL，在主机以只读模式核对账本、交易和金额，再从启动入口打开应用，确认进程已更换、明细仍可读。

| 检查 | 实际结果 |
| --- | --- |
| 安装和首次建账本 | 全新 Debug 安装成功。应用离线进入空白明细，生成唯一、已选中的人民币「个人」账本。 |
| 原生日期选择 | 打开日期弹窗，按系统返回键后保留「今天」。再次打开，点选 11 月 15 日并确定，记账表单更新为 `11/15`。 |
| 键盘展开后取消和完成 | 展开 Gboard 后输入不同备注。取消后原备注保持为空，完成后保留 `offline-api26`。Gboard 的首次提示遮住了「取消」左侧，点露出的右侧可以操作。再次打开备注框时如未自动弹出键盘，点输入框即可展开。 |
| 保存、关闭和重开 | 明细出现一笔 `−¥12.34` 餐饮账单。进程停止后检查 Room v8，金额为 `1234` 分，日期、备注及账本归属正确。离线启动新进程后显示同一笔账单。 |

使用仓库固定的 AGP 8.6.1、Gradle 8.7 和 JDK 17 核验 `assembleDebug test`，构建成功，Debug 和 Release 各 44 项单元测试通过。证据记录系统版本、APK 与截图校验和，以及重开前后的进程 ID。[机器可读结果](docs/minimum-android-validation/validation.json)

### 复现

使用 Android SDK Manager 安装 `system-images;android-26;google_apis;x86_64`。创建名称为 `AndroidLedger_Minimum_API26` 的专用 AVD，以未安装元宝记账的状态启动。运行 `gradlew assembleDebug` 后在项目根目录执行脚本。以实际端口和 SDK 路径替换示例值。[Android SDK Manager](https://developer.android.com/studio/intro/update) · [模拟器命令行参数](https://developer.android.com/studio/run/emulator-commandline)

```powershell
python tools/verify_minimum_android.py `
  --adb "$env:ANDROID_HOME/platform-tools/adb.exe" `
  --serial emulator-5592 `
  --app app/build/outputs/apk/debug/app-debug.apk `
  --output .gradle/minimum-android-audit
```

## 厂商真机

当前无可连接的厂商真机，旧版 Android 和 Android 15（API 35）及以上两类设备均待验收。每台设备需记录机型、系统版本、导航模式及输入法，核对系统返回、状态栏与导航栏、原生日期选择的确定与取消，以及软键盘展开时完成或取消备注。首次连接时需在手机上确认 USB 调试授权。[Android 真机连接说明](https://developer.android.com/studio/run/device)
