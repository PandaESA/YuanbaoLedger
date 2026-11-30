# 报告 PNG 导出恢复验收

日期：2026-11-14。基于 OneDrive 隔离后的 `<private-development-baseline-09>`，本轮完成报告 PNG 在系统目的文件选择期间的旋转、Activity 重建和后台进程终止恢复；不包含 CSV 或写入中途的进程终止。

## 问题与修正

原实现把保存回调放在惰性列表的操作行内，导航使用 `remember`，生成/保存协程也属于页面组合。修复前，在真实 DocumentsUI 打开期间重建 Activity，取消后报告页丢失；修复后相同回归通过。

- 报告入口、月份、年份、列表层级和滚动位置使用可保存状态，月份只保存字符串。账单数据仍从本地数据库加载。
- 结果回调在应用根部持续注册，列表滚出屏幕或 Activity 重建不会移除回调。注册方式遵循 [Android Activity Result 文档](https://developer.android.com/training/basics/intents/result)。
- `MonthlyReportExportViewModel` 使用 Activity 范围的 `viewModelScope` 承接后台生成/写入；`SavedStateHandle` 保存阶段、月份、文件路径、目标 URI、文件名及反馈状态，PNG 保留在应用私有缓存，不把图片或年度账单列表放入 Bundle。恢复依据见 [Compose 状态保存文档](https://developer.android.com/develop/ui/compose/state-saving)。
- 返回后继续复制先前生成的文件；缓存已失效时提示重新导出，生成阶段恢复时提示中断并允许重试。成功、取消及失败均恢复按钮可用状态，保存/取消后清理该临时 PNG；分享继续保留原有只读授权与缓存到期策略。
- 实测发现从横屏选择器返回后提示可能处于屏幕下方；导出结束后一次性定位到对应月份的“保存与分享”，显示保存或取消结果，后续手动滚动不受干扰。

## 实际验证

环境为专用 `AndroidLedger_Visual_1114` / `emulator-5558`，Android 17 / API 37、SwiftShader、density 420、字体 1.0；常规竖屏 1080×2400，选择器旋转为 2400×1080。结束后恢复自动旋转和用户方向原值，不操作其他模拟器。工具链和数据库版本未改动。

| 检查 | 实际结果 |
| --- | --- |
| `test assembleDebug assembleDebugAndroidTest` | 成功，Debug/Release 各 27 项单元测试，零失败/错误/跳过 |
| 导出专项仪器测试 | 8 项通过：PNG/只读分享、保存、取消、写入失败重试、Activity 重建，以及三项恢复边界 |
| 完整 `connectedDebugAndroidTest` | 36 项通过，零失败/错误/跳过；包含记账、图表、资产、预算、报告、页面巡检与开屏 |
| 恢复后切换显示月份 | 使用 SavedStateHandle 重建导出 ViewModel，改变页面月份再返回结果；保存字节与原 PNG 相同，选择器没有重复打开 |
| 私有缓存被清除 / 生成阶段恢复 | 显示明确重试提示，不报告保存成功，按钮可用 |
| 真实后台进程终止后保存 | 选择前一月报告，旋转系统选择器，`am kill` 后确认旧 PID 消失；保存后新 PID 不同、月份正确、结果与按钮可见、临时 PNG 删除；源文件与目标 SHA-256 相同 |
| 真实后台进程终止后取消 | 同样确认进程真正终止及 PID 变化；返回相同月份、取消提示可见、按钮可重试、临时 PNG 删除 |

上述真实进程验收由主机脚本执行，避免把测试进程自身结束误当作仪器测试通过。`am force-stop` 仅用于每个用例开始前重置 UI，实际恢复检查使用 `am kill` 并检查旧进程已退出。

统计、PID 与文件哈希见 [验证数据](docs/report-export-lifecycle/validation.json)。完整本机输出（含原始保存 PNG）位于 `app/build/reports/export-lifecycle/`，不提交构建产物。

## 复现

在项目根目录运行下列命令。先将 `ANDROID_HOME` 设为本机 Android SDK 目录。示例中的模拟器序列号和 AVD 名称对应历史验收，复跑时请替换为专用测试模拟器的序列号和 AVD 名称。后续命令块沿用同一个 PowerShell 窗口中的 `$adb`。

仅针对无个人日常数据的专用模拟器。脚本默认校验 AVD 名称，使用唯一文件名导出到 Downloads，不删除业务数据库或重置应用数据。系统横屏键盘可能遮挡按钮，脚本确认键盘关闭后再保存；取消只发送必要返回键并等待应用恢复，避免第二次返回误关报告。

```powershell
$adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
$env:ANDROID_SERIAL = 'emulator-5558'
$env:ANDROID_USER_HOME = Join-Path $env:USERPROFILE '.android'
$env:ANDROID_SDK_HOME = $env:USERPROFILE
.\gradlew.bat test assembleDebug assembleDebugAndroidTest connectedDebugAndroidTest --max-workers=1 --console=plain

# connectedDebugAndroidTest 会卸载测试使用的 APK，主机验收前重新安装。
& $adb -s $env:ANDROID_SERIAL install -r app/build/outputs/apk/debug/app-debug.apk
python -u tools/verify_report_process_restore.py --serial $env:ANDROID_SERIAL --expected-avd AndroidLedger_Visual_1114 --adb $adb
```

## 后续边界

- 本轮真实终止发生在 API 37 的系统选择器打开期间。后续已分别验收写入恢复、生成恢复及分享面板生命周期。真实第三方提供器和物理设备待验收。见 [写入恢复](EXPORT_WRITE_RELIABILITY.md)、[生成恢复](EXPORT_GENERATION_RELIABILITY.md) 和 [分享面板生命周期](REPORT_SHARE_RELIABILITY.md)。
- 未完成导出且源缓存失效时允许重新导出；已完成生成可从原快照继续保存，写入已完成时恢复既有结果。用户主动移除任务或强行停止应用不等同于系统保留任务后的后台进程回收。
- CSV 的选择器期间旋转/进程恢复已由后续独立专项完成，见 [CSV 导出恢复验收](CSV_EXPORT_RELIABILITY.md)；PNG 原专项与 CSV 专项各自记录实际验证范围。
- 2026-11-23 在 Android 9 与 Android 17 的系统文件选择器上通过调用方 Activity 重建后的保存与取消。真实 Downloads 文件与原 PNG 逐字节一致，取消未创建目标，保存和取消均清理本次缓存。见 [双版本原生验收](REPORT_SHARE_RELIABILITY.md#android-9-原生保存与分享验收)。

## Android 9 后台进程恢复

2026-11-24 在专用 Android 9（API 28）模拟器上，使用当前 Debug 构建和 2026 年 10 月报告复验。选择器转到横屏后，读取应用任务状态，确认主 Activity 已停止且保存了状态，再执行 `am kill`。旧 PID 消失后，系统文件选择器仍保有同一个 ActivityRecord 和任务 ID。直接在该选择器保存或取消，两次均由不同的新 PID 恢复原月份及操作按钮。保存到 Downloads 的文件与原 PNG 哈希一致。取消未创建目标文档，两条路径均清理本次私有快照。用例完成后，脚本删除自己创建的 Downloads 文件，验收副本留在本地输出目录。

```powershell
python tools/verify_report_process_restore.py --serial emulator-5568 --expected-avd AndroidLedger_Index_API28 --adb $adb
```

主机脚本使用已有测试账本验证系统任务恢复和文件完整性。结果与分享分支同列在 [API 28 验收数据](docs/report-api28-process-death/validation.json)。
