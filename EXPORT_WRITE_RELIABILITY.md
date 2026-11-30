# PNG/CSV 写入中断恢复验收

日期：2026-11-15。基于 `<private-development-baseline-03>`，完成 AGENTS.md 中的“PNG/CSV 导出写入阶段恢复”目标。改动只涉及导出写入、恢复及相关测试；数据库、业务账单、固定工具链和 OneDrive 归档保持原状。

## 发现与修复

受控失败测试首先复现了两类问题：PNG/CSV 写入失败留下部分目标文件；后台写入完成并删除源缓存后，旧的选择器状态恢复会误报缓存失效。分别以真实文件提供器验证失败，再实施修复。

- 两种导出共用 `ExportDocumentWriter`，在 IO 线程从既有快照复制到目标，恢复时用 `wt` 从头写入，避免在半成品后追加重复内容。
- 写入前用 `AtomicFile` 在私有 `noBackupFilesDir/export-writes/` 保存目标 URI 和阶段；成功关闭输出或失败清理后保存终态。记录以源快照路径的 SHA-256 为键，不存账单内容。旧检查点即使停留在 PICKING、没有目的 URI，也能找到对应写入结果。
- 恢复时优先读取终态：成功不再打开目标，失败恢复相应提示；源缓存已删除也不会将完成结果误判为失效。只有可靠记录终态后才删除写入源快照；记录失败时保留源文件。孤立快照和元数据使用既有七天清理策略。
- 写入失败或恢复时源缓存丢失，只尝试删除本次 CreateDocument 新建且声明支持删除的文档。删除被拒绝时显示“目标文件可能不完整，请重新导出”，允许另选新文件重试；非文档 URI 不执行删除。

后台完成需要独立的小型持久记录，因为 Activity 停止后修改 SavedStateHandle，不保证立即进入下一次可恢复的保存状态。[Android Saved State 文档](https://developer.android.com/topic/libraries/architecture/viewmodel/viewmodel-savedstate)

清理范围限定于 CreateDocument 返回的新文档，并检查提供器的删除标志；系统创建文档操作不覆盖同名既有文件。[Storage Access Framework 文档](https://developer.android.com/training/data-storage/shared/documents-files)

## 测试装置与实际结果

`androidTest` APK 增加独立 UID、`:export_documents` 进程的 DocumentsProvider，通过代理文件描述符在真实写调用中留下部分字节并阻塞，支持继续、报错和拒绝删除。不是内存输出流或仅重建 Activity 的替代测试。[StorageManager 代理文件描述符 API](https://developer.android.com/reference/android/os/storage/StorageManager)

目标设备仅为 `AndroidLedger_Visual_1114` / `emulator-5558`，Android 17 / API 37、SwiftShader、1080×2400 / density 420 / 字体 1.0。测试装置只访问测试 APK 私有目录和它新建的 URI，不重置业务数据库或删除用户文档。

| 检查 | 实际结果 |
| --- | --- |
| 写入中 Activity 重建 | PNG/CSV 各 1 项；保留同一 ViewModel/写入任务，目标只打开 1 次，输出 SHA-256 一致 |
| 部分写入报错、恢复与重试 | PNG/CSV 各 1 项；新建半成品删除、错误恢复、重新导出成功 |
| 提供器拒绝删除 | PNG/CSV 各 1 项；显示目标可能不完整，恢复提示并可另建目标重试 |
| 旧 PICKING 检查点恢复已完成结果 | PNG/CSV 各 1 项；缓存已删除仍恢复成功，不重复打开目标 |
| 相关仪器专项 | 19 项通过，包含上述新增 8 项及原 CSV/PNG 状态回归 |
| 两项真实 CSV 原生选择器复查 | 均通过；保留跨年、大金额、多行中文备注和账本隔离断言 |
| 最终完整 Gradle 命令 | `test assembleDebug assembleDebugAndroidTest connectedDebugAndroidTest --max-workers=1` 成功；Debug/Release 各 30 项单元测试、50 项仪器测试，零失败/错误/跳过 |
| 最终 APK | 重新安装并冷启动进入首页；APK DEX、Debug/Release 合并 Manifest 无测试装置或新增网络权限 |

主机脚本另外执行了以下 **8 项真实进程回收**：每行分别验证 PNG 和 CSV。

| 回收时机 | 恢复结果 |
| --- | --- |
| 真实写入阻塞，目标只有部分字节 | 从原快照重新写入，最终大小/哈希一致；共打开 2 次（被中断的一次和恢复的一次） |
| Activity 停止后写入完成，再回收 | 恢复成功提示；目标只打开 1 次 |
| Activity 停止后写入失败，再回收 | 恢复失败提示；目标已删除，只打开 1 次 |
| 写入阻塞时回收并移除本次源快照 | 恢复失败提示；清理部分目标，不再次打开输出 |

所有用例先确认 Activity 已 STOPPED 且系统已有保存状态，再执行 `am kill`，确认旧 PID 消失、恢复 PID 改变、提供器 PID 不变。本次 8 项实际均使用 `am kill`；工具保留在系统近期前台保护导致其无效时，按应用自身 UID 对指定 PID 发 SIGKILL 的回退。force-stop 仅用于每例开始前的 UI 设置，不用于恢复断言。

本轮空账本 CSV 为 35 字节合法表头，部分目标 17 字节；PNG 为 201,881 字节，部分目标 128 字节。业务内容由前述填充数据仪器测试及格式测试覆盖，不将空账本进程测试计作大数据验收。

首轮全量回归有 2 项旧 CSV 原生测试失败：依赖系统上次保存目录，以及要求整个快照缓存目录为空。测试改为显式选择 Downloads，等待抽屉稳定、刷新节点，并只检查/清理本次快照。保留真实 CSV 内容和隔离检查；两项专项及最终 50 项完整回归已重新成功，未将失败尝试计为通过。文件选择器取消导航不保证重置它记住的上次保存目录。

[统计、PID、哈希与 APK 校验](docs/export-write-interruption/validation.json)

## 复现

在项目根目录运行下列命令。先将 `ANDROID_HOME` 设为本机 Android SDK 目录。示例中的模拟器序列号和 AVD 名称对应历史验收，复跑时请替换为专用测试模拟器的序列号和 AVD 名称。后续命令块沿用同一个 PowerShell 窗口中的 `$adb`。

仅使用无日常个人数据的专用模拟器；脚本校验 AVD 名称，提供器 reset 只清理自己的测试文件。

```powershell
$adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
$env:ANDROID_SERIAL = 'emulator-5558'
$env:ANDROID_USER_HOME = Join-Path $env:USERPROFILE '.android'
$env:ANDROID_SDK_HOME = $env:USERPROFILE
.\gradlew.bat test assembleDebug assembleDebugAndroidTest connectedDebugAndroidTest --max-workers=1 --console=plain

# Gradle 连接测试会卸载应用与测试 APK，主机验收前安装二者。
& $adb -s $env:ANDROID_SERIAL install -r app/build/outputs/apk/debug/app-debug.apk
& $adb -s $env:ANDROID_SERIAL install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
python -u tools/verify_export_write_restore.py --serial $env:ANDROID_SERIAL --expected-avd AndroidLedger_Visual_1114 --adb $adb
```

原始 16 张写入/恢复截图和主机报告位于 `app/build/reports/export-write-interruption/`；不提交构建产物。工具结束时释放阻塞、清理专属提供器文件并恢复方向设置；原生测试显式选择目的目录，不依赖选择器历史。

## 后续边界

- 后续分别验收了快照生成及月报分享。见 [生成恢复验收](EXPORT_GENERATION_RELIABILITY.md) 和 [报告分享验收](REPORT_SHARE_RELIABILITY.md)。
- 受控提供器验证同步写入语义。真实第三方或云端异步文档提供器、物理设备及微信等分享目标待验收。提供器拒绝删除时，应用提示目标可能不完整。
- 恢复依赖系统保留任务状态和有效 URI 授权；用户主动移除任务、强行停止、长期超过七天及元数据损坏不属于本轮已验收范围。源快照丢失时允许重导，不自动重新查询并替换当时的数据。
- 万笔数据性能基准见 [大账本性能记录](LARGE_LEDGER_PERFORMANCE.md)。OneDrive 继续暂停归档。

## 2026-11-24 Android 9 跨页账单 CSV 写入阶段恢复

在专用 Android 9 与 Android 17 模拟器上复用五列账单 CSV 的 1,033 笔测试夹具。两个分页边界的快照与全量查询对照一致，共 60,877 字节。独立测试提供器实际写入 128 字节并阻塞。应用进入后台时，主 Activity 已停止且系统保存了状态。验收记录持久写入状态、原任务标识、旧进程退出、新 PID 和持续存活的提供器 PID/UID。恢复时回到原应用任务及设置页。

| 回收时机 | 回收时的持久状态 | 恢复结果 |
| --- | --- | --- |
| 写入仍阻塞 | `WRITING` | 从原快照重写，全文件逐字节一致。原目标共打开两次 |
| 后台写入已完成 | `SUCCESS` | 恢复成功提示，全文件逐字节一致。原目标只打开一次 |
| 后台写入已失败 | `FAILED` | 恢复失败提示，已删除半成品，原目标只打开一次。手动重试成功 |
| 停在写入阶段并移除本次快照 | `WRITING` | 恢复失败提示并删除半成品，原目标只打开一次。手动重试成功 |

两次重试均从设置页触发，新建独立目标、只打开一次，并与同一账本的对照逐字节一致。验收清理本次快照、写入记录及提供器文件，删除两本夹具账本并恢复原选择。旧主机脚本在 Android 9 首次试跑时仅检查 Android 17 的前台字段，无法确认退到后台。现在从两种系统的 ActivityRecord 读前台与任务状态，并在终止后核对实际持久状态。

两端的四条 CSV 回收路径均使用 `am kill`，另各通过 8 项 PNG/CSV 写入仪器回归。Android 9 另用同一主机工具验证 PNG 写入失败后的进程恢复、半成品删除和成功重试。

安装应用和仪器测试 APK 后，在项目根目录运行：

```powershell
python -u tools/verify_export_write_restore.py --serial emulator-5568 --expected-avd AndroidLedger_Index_API28 --formats csv --paged-fixture --output app/build/reports/csv-write-api28 --adb $adb
python -u tools/verify_export_write_restore.py --serial emulator-5564 --expected-avd CsvReadClean --formats csv --paged-fixture --output app/build/reports/csv-write-api37 --adb $adb
```

见 [进程、任务、写入检查点与文件验证数据](docs/csv-api28-write-death/validation.json)。

## 2026-11-24 Android 9 有账单月报 PNG 写入阶段恢复

在 Android 9 和 Android 17 专用模拟器上创建独立月报账本和另一个隔离账本。月报含两笔支出合计 150 元、一笔收入 400 元，结余为 250 元。每例从发现页进入当月报告，核对账本名、月份和三个金额，再触发真实保存。两端 PNG 尺寸均为 1080×3082，各自读取私有快照的完整字节作为对照。

| 回收位置 | 恢复和文件验证 |
| --- | --- |
| 正在写入，独立提供器已写 128 字节 | 回到原月报，从原快照重新写入。原目标共打开两次，最终文件逐字节一致 |
| 应用在后台，写入已完成 | 从持久状态恢复成功提示。目标只打开一次，文件逐字节一致 |
| 应用在后台，写入失败 | 恢复失败提示并确认半成品已删除。手动重试创建新目标，文件逐字节一致 |
| 正在写入时回收，随后移除本次源快照 | 恢复失败提示并删除半成品。手动重试创建新目标，文件逐字节一致 |

两端四条路径均通过 `am kill` 验证。每例核对旧 PID 消失、新 PID 进入原 ActivityRecord 和任务，独立提供器 PID/UID 与发送方分离。恢复后保存按钮可用。两个失败分支的重试目标都只打开一次。测试只清理本次生成的快照、写入记录和提供器文件，删除临时账本并恢复模拟器原选中账本。

两端各通过 8 项 PNG/CSV 写入仪器回归。共享跨页 CSV 夹具在 Android 9 上再次复核，仍生成 1,033 笔、60,877 字节，与上一轮的 SHA-256 一致。

安装应用和测试 APK 后，在项目根目录运行：

```powershell
python -u tools/verify_export_write_restore.py --serial emulator-5568 --expected-avd AndroidLedger_Index_API28 --formats png --populated-report --output app/build/reports/png-write-api28 --adb $adb
python -u tools/verify_export_write_restore.py --serial emulator-5564 --expected-avd CsvReadClean --formats png --populated-report --output app/build/reports/png-write-api37 --adb $adb
```

[写入检查点、文件哈希、打开次数及回归数据](docs/png-api28-write-death/validation.json)
