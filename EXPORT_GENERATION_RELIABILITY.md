# PNG/CSV 生成阶段恢复验收

日期：2026-11-15。基于 `<private-development-baseline-02>`，完成 AGENTS.md 中的 PNG/CSV 生成阶段中断恢复目标。

## 问题与修改

修复前，生成中的状态没有记录正在写入的缓存路径；恢复时虽提示重新导出，却没有清理本次半成品。两项回归预置生成状态与 CSV/PNG 私有半成品路径，以 `Interrupted generation must remove its own partial snapshot` 失败；真实进程回收随后在修复版本验收。

- 开始生成前就确定唯一目标和 `.part` 暂存路径，随 PREPARING/GENERATING 写入 SavedStateHandle；保存的仍是路径、文件名、阶段等小型元数据，不包含账单列表或图片。PNG 同时保存用户选择的保存/分享动作。
- 新增共享 `ExportSnapshotFile`。查询/绘制和文件写入在 IO 线程完成，输出先写入私有 `.part` 文件，flush、同步文件描述符并关闭后，使用同目录 `Os.rename` 发布完整快照。文件选择器和分享只接收完整目标路径。[Android Os.rename API](https://developer.android.com/reference/android/system/Os)
- 旋转保留同一 ViewModel 与工作任务。恢复旧生成检查点时，完整目标已发布则继续原保存/分享动作，不重新查询或绘制；尚未发布则清理本次暂存并提示重新导出。旧生成路径的半成品也清理，目录外路径被拒绝。
- 查询、渲染或文件输出失败时清理本次暂存/目标、恢复错误提示和重试能力；孤立暂存沿用新生成时的七天到期清理。CSV 仍使用原格式和精确金额，PNG 仍使用原绘图。未修改业务数据库或固定工具链，OneDrive 继续暂停归档。
- PNG 渲染器可通过内部构造参数替换，以控制测试中的慢生成和异常；默认仍为 `MonthlyReportImage.write`，保留标准 Application/SavedStateHandle 构造入口，真实页面启动与导出已回归。

## 实际验证

专用 `AndroidLedger_Visual_1114` / `emulator-5558`，Android 17 / API 37、SwiftShader、1080×2400 / density 420 / 字体 1.0。未操作其他模拟器或重置日常用户数据库。

| 检查 | 实际结果 |
| --- | --- |
| 修复前清理回归 | 2 项实际失败，分别为 PNG/CSV 半成品未删除 |
| 基础修复与 Debug 构建 | `assembleDebug` 和两项清理回归成功 |
| 生成阶段仪器专项 | 新增 12 项全部通过 |
| 查询中旋转 | CSV 保持一次查询，重复 prepare 不启动第二次任务，写出原始行数据 |
| 绘制中重建 | PNG 保留同一写入任务与字节；发布前目标不可用，完成后可解码 |
| 查询/渲染失败重试 | CSV 查询异常、PNG 写出部分字节后异常均清理本次文件，重试成功 |
| 恢复边界 | 旧半成品、新 `.part`、已发布 CSV/PNG、PNG 保存/分享动作，以及目录外文件保护通过 |
| 最终完整命令 | `test assembleDebug assembleDebugAndroidTest connectedDebugAndroidTest --max-workers=1` 实际成功，Debug/Release 各 30 项单元测试、62 项仪器测试，零失败/错误/跳过 |
| 最终 APK | 重新安装后冷启动进入首页；DEX 与生产 Manifest 不包含主机断点工具或测试提供器，无新增网络权限 |

主源码重编译仍出现既有 KAPT 1.9 回退与处理器选项未识别提示；构建和测试成功，相关待办继续保留，未升级或屏蔽工具链警告。

## 六项真实进程回收

主机 Java 工具 `LedgerGenerationGate` 通过 ADB 的 JDWP 转发及 JDK 17 JDI，在真实 Debug APK 中设置生成断点。断点采用 `SUSPEND_EVENT_THREAD`，停住对应后台工作线程，主线程仍能完成 Home/Stop 与任务状态保存。工具源码位于 `tools/`，不进入 Android APK，也不增加应用调试组件。[ADB 转发](https://developer.android.com/tools/adb) · [JDI 事件暂停策略](https://docs.oracle.com/en/java/javase/17/docs/api/jdk.jdi/com/sun/jdi/request/EventRequest.html)

每种情况分别执行 PNG、CSV：

| 暂停/回收时机 | 实际恢复结果 |
| --- | --- |
| 输出前，暂存为 0 字节 | 清理未完成暂存，提示生成中断；重新导出并取消成功 |
| 发布前，字节已生成但目标尚未改名发布 | 清理未发布暂存，提示生成中断；重新导出并取消成功 |
| Activity 已停止后释放断点，让生成完成，再回收 | 从系统旧的生成检查点恢复到保存选择器，不另建快照；真实保存的大小/哈希与原暂存一致，目标只打开 1 次 |

每例先确认 MainActivity 为 STOPPED 且系统已有保存状态，再实际 `am kill`；6 例均确认旧 PID 消失、恢复后 PID 改变，独立测试提供器进程保持不变。force-stop 仅用于每例之前设置初始 UI。所有断点实际停在 DefaultDispatcher 工作线程。

“发布前”用例暂停在输出关闭/同步之后、改名之前，明确验证的是尚未发布的完整暂存；不把它描述为任意编码字节位置的终止。输出异常留下部分字节的清理由前述渲染失败专项覆盖。

本轮真实进程验收使用空账本：CSV 为 35 字节合法表头，PNG 为 201,881 字节；保存后 SHA-256 一致。中文、多行备注和超大金额由仪器/单元测试覆盖；这组进程测试不能替代万笔数据性能基准。

[统计、PID、断点、哈希和 APK 校验](docs/export-generation-interruption/validation.json)

## 复现

在项目根目录运行下列命令。先将 `ANDROID_HOME` 设为本机 Android SDK 目录。示例中的模拟器序列号和 AVD 名称对应历史验收，复跑时请替换为专用测试模拟器的序列号和 AVD 名称。后续命令块沿用同一个 PowerShell 窗口中的 `$adb`。

```powershell
$adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
$env:ANDROID_SERIAL = 'emulator-5558'
$env:ANDROID_USER_HOME = Join-Path $env:USERPROFILE '.android'
$env:ANDROID_SDK_HOME = $env:USERPROFILE
.\gradlew.bat test assembleDebug assembleDebugAndroidTest connectedDebugAndroidTest --max-workers=1 --console=plain

# Gradle 连接测试会卸载两个 APK，主机验收前重新安装。
& $adb -s $env:ANDROID_SERIAL install -r app/build/outputs/apk/debug/app-debug.apk
& $adb -s $env:ANDROID_SERIAL install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
python -u tools/verify_export_generation_restore.py --serial $env:ANDROID_SERIAL --expected-avd AndroidLedger_Visual_1114 --adb $adb
```

需要本机 JDK 17 的 java/javac；工具从 JAVA_HOME 查找，也支持 `--java`、`--javac`。仅接受指定专用 AVD。脚本结束释放断点、撤销本次端口转发、清理专属提供器文件并恢复方向设置。12 张原始截图、主机报告与断点日志位于 `app/build/reports/export-generation-interruption/`；不提交构建输出。

## 范围

- 月报分享面板和本地受控接收后来已单独验收，见 [报告分享验收](REPORT_SHARE_RELIABILITY.md)。
- 查询/绘制未完成时提示重导，不承诺恢复具体的查询或编码执行位置；已发布的原快照才继续交付。旧版本未记录路径的孤立缓存继续按七天到期策略清理。缓存过期、用户移除任务或强行停止与本轮系统保留任务的回收不同。
- 真实第三方或云端异步文档提供器、微信等接收目标与物理设备仍待验收。万笔性能基准见 [大账本性能记录](LARGE_LEDGER_PERFORMANCE.md)。

## 2026-11-24 Android 9 跨页账单 CSV 生成阶段恢复

使用 Android 9 和 Android 17 的专用模拟器及 1,033 笔账单的测试夹具。每页最多 512 笔，完整五列 CSV 为 60,877 字节，以同一账本的全量查询为对照。主机 JDI 只暂停 Debug 应用的生成线程。每例先把应用退到后台，确认 Activity 停止且保存状态，再回收进程。核对旧 PID 消失、新 PID、原 ActivityRecord 和任务 ID。通过独立提供器实际保存文件并逐字节比较。

| 回收位置 | 磁盘状态 | 恢复结果 |
| --- | --- | --- |
| 调用输出函数前 | 暂存为 0 字节，尚未发布 | 提示中断并清理暂存。手动重试生成新快照，完整保存 |
| 第一页账单处理后 | 磁盘已有 16,384 字节，尚未发布 | 提示中断并清理暂存。手动重试的 CSV 保留原前缀，完整文件与对照一致 |
| 暂停在改名前，退到后台后继续生成 | 等待完整文件发布并确认暂存消失，再回收 | 原任务自动打开系统保存选择器，沿用原快照路径和字节，目标只打开一次 |

前两条路径在手动重试前均未创建目标文件。生成、恢复和写入的验收只清理本次快照、检查点和提供器文件。结束后删除两本测试账本并恢复原选中账本。

两端的三条 CSV 路径均通过 `am kill` 验证，各另通过 12 项 PNG/CSV 生成仪器回归。Android 9 也通过已发布 PNG 的回收与原字节保存，验证原有 PNG 入口。

安装固定工具链构建的 Debug 应用和仪器测试 APK 后，从根目录运行：

```powershell
python -u tools/verify_export_generation_restore.py --serial emulator-5568 --expected-avd AndroidLedger_Index_API28 --formats csv --paged-fixture --output app/build/reports/csv-generate-api28 --adb $adb
python -u tools/verify_export_generation_restore.py --serial emulator-5564 --expected-avd CsvReadClean --formats csv --paged-fixture --output app/build/reports/csv-generate-api37 --adb $adb
```

各时点的断点、暂存字节、PID、任务标识及输出见 [验收数据](docs/csv-api28-generation-death/validation.json)。

## 2026-11-24 Android 9 有账单月报 PNG 生成阶段恢复

复用有账单的月报夹具，在 Android 9 和 Android 17 专用模拟器上各执行三个场景。月报包含三笔账单，支出 150 元、收入 400 元、结余 250 元。主机在每次生成前核对实际页面的账本名、月份和金额。JDI 只暂停 Debug APK 的生成线程，主线程按正常流程退到后台并保存任务状态。

| 回收时点 | 验收结果 |
| --- | --- |
| 输出函数开始前 | 0 字节暂存被清理，显示中断提示。手动重试生成新快照，由独立提供器实际保存 |
| 编码完成但尚未发布 | 暂存是带完整 PNG 头和结束块的图片，目标路径尚不存在。回收后清理暂存并提示重试，重试图片与原暂存逐字节一致 |
| 完整快照发布后 | 在 Activity 停止后释放断点，确认暂存消失，再回收进程。原任务自动打开系统保存选择器，沿用原快照路径和字节，目标只打开一次 |

前两条路径在重试前均未创建目标文件。两端保存出的 PNG 均为 1080×3082。每例核对旧 PID 退出、新 PID 恢复原 ActivityRecord 和任务，以及独立提供器进程持续存活。验证完成后清理本次快照、检查点和提供器文件，删除测试账本并恢复原选中账本。

两个版本各执行三次 `am kill`，各通过 12 项 PNG/CSV 生成仪器回归。Debug 和 Release 各通过 43 项单元测试。

安装 Debug 应用及测试 APK 后，从项目根目录运行：

```powershell
python -u tools/verify_export_generation_restore.py --serial emulator-5568 --expected-avd AndroidLedger_Index_API28 --formats png --populated-report --output app/build/reports/png-generate-api28 --adb $adb
python -u tools/verify_export_generation_restore.py --serial emulator-5564 --expected-avd CsvReadClean --formats png --populated-report --output app/build/reports/png-generate-api37 --adb $adb
```

[断点、进程、任务、文件和回归数据](docs/png-api28-generation-death/validation.json)
