# PNG 分享面板生命周期验收

2026-11-18 的验收在专用 API 37 模拟器上验证了系统面板、调用方重建、后台进程回收和本地受控接收。2026-11-23 补验了 API 28 的原生保存、取消与分享。

2026-11-18 完成。固定工具链的 `test assembleDebug assembleDebugAndroidTest connectedDebugAndroidTest --max-workers=1 --console=plain` 成功，Debug/Release 各 35 项单元测试、77 项仪器测试零失败/错误/跳过，包含新增 3 项分享测试。首次完整回归发现的旧类别测试加载等待已修正，专项复查后最终整轮补跑通过。机器可读汇总和 APK SHA-256 见 [验证结果](docs/report-share-lifecycle/validation.json)，原始记录见 [完整仪器测试](docs/report-share-lifecycle/full-tests.xml)、[分享三项](docs/report-share-lifecycle/share-tests.xml)、[类别等待专项](docs/report-share-lifecycle/category-wait-test.xml)。

生产 APK 全部 DEX 与合并 Manifest 中无测试接收器、控制提供器或主机工具；权限清单无网络权限。最终 APK 为 `artifacts/AndroidLedger-debug.apk`，SHA-256 为 `f108c0f4ed162b422680c1ed0d24c3af40c88074f879b02ac984d2b8d2af359a`，APK 不入库。

最终 APK 已重新安装并实际冷启动至首页，确认开屏 WebView 已退出。专用模拟器的测试 APK 已移除，旋转恢复为自动旋转开启、方向 0；主应用账本数据保留。

## 真实进程回收结果

2026-11-18 在 `AndroidLedger_Visual_1114` / `emulator-5558` 上三个场景全部通过，记录见 [原始结果](docs/report-share-lifecycle/process-death/results.json)。

| 场景 | 主应用 PID 变化 | 回收方式 | 结果 |
| --- | --- | --- | --- |
| 分享面板内回收，再取消 | 4071 → 4715 | `am kill` | 所选月份和按钮恢复，无重复面板或图片 |
| 分享面板内回收，再选择受控接收器 | 5039 → 5662 | `am kill` | 原附件可读，只读授权，完成后撤销 |
| 接收页停留时回收，再重新读取并返回 | 6144 → 6809 | 本应用 UID 对旧 PID 发 SIGKILL | 接收进程 3460 存活，重新打开附件成功，返回后授权撤销 |

接收 UID 为 10375，与主应用不同。每次接收均只有一次启动；附件为 1080×3082、197152 字节，SHA-256 为 `b531442258ddfb3492a0e533d4928348c4e0585f93b231f1284b5c6d07904240`。两个接收场景均实际重新打开 FileProvider 附件校验字节；完成后，文件仍存在时从接收方 UID 读取已被拒绝，随后脚本仅清理本项快照。

主机使用既有账本 2026 年 10 月的空报告，验证生命周期和字节一致性；不作为真实大数据或性能验收。PNG 渲染和有账单报告继续由既有报告测试覆盖。


## 验证方式

- `MonthlyReportShareLifecycleTest` 操作真实系统分享面板，覆盖取消、调用方 Activity 重建、再次显式分享、面板旋转、接收页旋转和返回后的按钮。
- 测试 APK 提供 `Ledger PNG receiver` 原生 Activity 和观察用 ContentProvider，运行在与主应用不同的 UID 和独立进程。接收器只使用 Android 系统 API，不依赖主 APK 的类或测试运行器注入。
- 接收器验证 ACTION_SEND、PNG MIME、EXTRA_STREAM 与 ClipData 相同，以及实际读取的完整文件大小、SHA-256 和 PNG 尺寸。通过 `openFileDescriptor(uri, "rw")` 验证写入权限被拒绝；该模式不截断或修改文件。
- 在未分享和接收页结束后，从接收方 UID 再次尝试读取和以读写方式打开。观察端点清除 Binder 调用身份，避免把测试运行器或 shell 的权限误当成接收器权限。
- `tools/verify_report_share_restore.py` 验证真实后台进程回收。先确认任务已停止并保存状态，记录旧 PID，执行 `am kill`（必要时只向该 Debug 应用 PID 发送 SIGKILL），确认 PID 消失；恢复既有任务后核对新 PID。实际回收步骤不使用 force-stop；force-stop 仅用于每项开始前的冷启动准备。

API 37 的半透明分享面板只让调用方进入 PAUSED，尚无已保存任务状态。主机验收先用系统设置首页遮挡原分享任务，使调用方和面板均进入 STOPPED 并保存状态，再回收主应用；关闭设置页后返回同一个面板。设置页只用于遮挡，不修改其中的设置。直接按 Home 会关闭分享面板，直接 `am start MainActivity` 会新增调用方，因此这两种方式均不作为分享任务恢复验收。独立接收页为不透明页面，可直接在其前台回收已停止的主应用。

分享启动后已有实现将一次性待启动状态清除，因此重建和返回不会重开面板；已分享快照继续保留，由既有七天缓存策略清理。取消分享也保留快照，以免提前破坏系统面板或接收方持有的 URI。验收脚本在接收页结束及授权撤销后只删除本项新生成的缓存文件，不清理其他报告或账本数据。

接收器处理原生系统栏边距，并隐藏默认标题栏，确保坐标点击能触发完成按钮；不只依赖可访问性节点的直接 ACTION_CLICK。测试 APK 替换后，系统可能重新启动不带附件的旧任务，接收器会直接结束，不将其记录为接收成功。有效附件仍必须满足完整字节与权限断言。

完整回归发现旧类别测试在切换收入类别后立即寻找恢复按钮，早于异步 Room 列表到达。`LedgerNavigationUiTest` 改为等待六个恢复入口实际出现，并逐个确认恢复后的停用入口；停用、空状态及恢复断言继续保留。专项复查已通过，未修改类别业务代码。

## 复验

在固定 AGP 8.6.1、Gradle 8.7、Kotlin 2.0.21、JDK 17 的工作副本中执行：

```powershell
$env:ANDROID_SERIAL = 'emulator-5558'
.\gradlew.bat test assembleDebug assembleDebugAndroidTest connectedDebugAndroidTest --max-workers=1 --console=plain
```

只运行新增仪器测试时，传入 `'-Pandroid.testInstrumentationRunnerArguments.class=com.yuanbao.ledger.MonthlyReportShareLifecycleTest'`。

主机验收需另外安装 Debug 和 androidTest APK（Gradle 可能在测试后卸载测试 APK），并保持既有 `AndroidLedger_Visual_1114` 模拟器在线：

```powershell
python tools/verify_report_share_restore.py --serial emulator-5558 --output docs/report-share-lifecycle/process-death
```

脚本保存并恢复旋转设置，严格检查 AVD 名称，不操作其他模拟器。接收器与控制端点仅存在于测试 APK，不能随生产 APK 分发。

冷启动时等待无障碍服务发布新界面快照；未成功生成快照时有限重试，不读取旧快照。报告滚动使用列表自身边界，避免横屏滑动起点落入固定底栏。

## 边界

本地接收器证明系统 URI 授权及原始附件跨进程可用，不能代表微信、邮件、网盘等应用的兼容性或异步上传成功。任务被移除、强行停止、七天后缓存过期、系统主动清理缓存和第三方长期保存 URI 不属于通过范围。PNG 仍为报告汇总，完整逐笔明细由 CSV 提供。

本轮保留主目录既有 AGP 8.13.2 / Gradle 8.13 修改、IDE 暂存与参考图。验证使用 `.gradle/share-validation` 隔离副本的固定工具链；未改动业务数据库、应用分享代码或 OneDrive 归档。

## Android 9 原生保存与分享验收

2026-11-23 在 Android 9（API 28，`AndroidLedger_Index_API28`）和 Android 17（API 37，`CsvReadClean`）使用合成账本，每次包含一笔 125.75 元支出和一笔 400.00 元收入。两端各通过 8 项仪器测试，包括月报 PNG 保存与取消 2 项、分享 3 项，以及共用选择器的账单 CSV 和账本备份回归 3 项。Debug/Release 各 43 项单元测试通过，Debug 应用 APK 的 SHA-256 与基准提交 `<private-development-baseline-10>` 构建一致。见 [验收数据](docs/report-native-api28/validation.json)。

- **保存与取消。** 真实系统文件选择器打开时重建调用方 Activity，验证文件名和所选月份保留。保存后读取 Downloads 中文档的完整字节，与原私有 PNG 快照逐字节一致。取消后没有目标文档，显式重试只生成一份新快照。两条路径均恢复报告和保存按钮，并清理本次私有缓存。
- **分享。** 系统面板取消后恢复报告及按钮，重建和返回均未重复打开面板。实际接收时，受控接收器与发送方的 UID、PID 均不同，旋转后仍只有一次接收。校验 `image/png`、ClipData、文件全量 SHA-256 和解码尺寸。接收期间读取成功、读写打开被拒绝，结束接收 Activity 后同一接收进程也无法读取。未授予 URI 的报告同样拒绝打开。
- **缓存。** 分享快照在接收结束时仍可由发送方读取，继续适用现行到期策略。用例结束后，测试夹具只删除各自生成的快照与合成账本，并恢复原选中账本。

Android 9 初次运行时，接收器按钮被旧系统显示为全大写，原测试按原大小写匹配失败。测试接收器现在有稳定的无障碍标签。Android 17 横屏面板的接收器标签会被底部导航栏裁切。用例读取显示器实际角度，确认系统面板保留在前台，转回竖屏后选中接收器，再在接收页实测旋转和重新读取。真实 DocumentsUI 的公共测试驱动按前台包名定位控件，并用 Downloads 文件名核对取消结果。改动位于测试 APK。

使用固定 AGP 8.6.1、Gradle 8.7、Kotlin 2.0.21、JDK 17 构建。安装应用及仪器测试 APK 后，在专用模拟器上运行以下命令。结果末尾的 `nativeReportSave`、`nativeReportCancel`、`nativeShareReceipt` 和 `nativeShareCancel` 记录文件和授权断言。

```powershell
.\gradlew.bat test assembleDebug assembleDebugAndroidTest --max-workers=1 --console=plain
adb -s emulator-5568 shell am instrument -w -r -e reportNativeAudit true -e class 'com.yuanbao.ledger.MonthlyReportLifecycleTest,com.yuanbao.ledger.MonthlyReportShareLifecycleTest,com.yuanbao.ledger.CsvExportLifecycleTest' com.yuanbao.ledger.test/androidx.test.runner.AndroidJUnitRunner
```

2026-11-23 的 Android 9 结论覆盖同进程 Activity 重建。

## Android 9 后台进程恢复

2026-11-24 补验 Android 9 的三条分享路径。面板场景用系统设置临时遮挡，关闭遮挡后回到原面板。接收页场景让独立接收页保持在前台。记录原 ActivityRecord 和任务 ID，核对发送进程旧 PID 消失、返回报告后新 PID 改变，并确认独立接收进程持续存活。

- 面板中回收再取消，原月报及按钮恢复，接收器启动次数为零。
- 面板中回收再选择接收器，实际从 FileProvider 打开原附件，核对完整 SHA-256、尺寸、MIME 与 ClipData。
- 接收器已打开时回收发送方，再由同一接收进程重新打开原附件。接收与恢复后共一次接收。两个接收场景均核验读取成功、写入被拒及接收页结束后读取被拒。

脚本会先转到横屏确认原面板能显示，再转回竖屏选择接收目标。API 28 的 `dumpsys` 使用 `haveState=true`，API 37 使用 `mHaveState=true`。共享脚本识别两种字段；仅在原任务已停止并保存状态后终止应用进程。接收结束时先验证授权撤销，再由验收脚本清理自己的分享快照。

Android 9 的三次分享回收均由 `am kill` 完成。Android 17 回归的两个面板场景同样使用 `am kill`，接收页已打开时由应用 UID 向仍存在的旧 PID 发送 SIGKILL。两端都确认回收前后的系统任务标识一致。

```powershell
python tools/verify_report_share_restore.py --serial emulator-5568 --expected-avd AndroidLedger_Index_API28
```

第三方接收、云端提供器与物理设备待验收。见 [原生后台进程恢复数据](docs/report-api28-process-death/validation.json)。
