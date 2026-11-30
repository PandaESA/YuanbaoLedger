# CSV 导出恢复验收

日期：2026-11-15。基于 `<private-development-baseline-01>`。本轮修复 CSV 在系统目的文件选择期间旋转、Activity 重建及后台进程回收后导出空文件的问题，并保留设置页与导出反馈。

## 问题与修改

修复前，CSV 字符串只在 `remember` 中保存，回调虽已重新注册，Activity 重建后却拿不到内容。真实 DocumentsUI 复现中，点击保存后文件为空，测试以“CSV must contain its header after Activity recreation; the chosen document was empty”失败。

- 新增 `CsvExportViewModel`：点击导出时按当前账本 ID 一次查询全部历史账单，在 IO 线程逐行写入私有 `cache/csv_exports/` UTF-8 文件。保存状态只包含阶段、路径、文件名、目标 URI、反馈，不包含 CSV 字符串或账单列表。
- 文件选择结果在应用根部持续注册；`viewModelScope` 承接生成和写入，Activity 重建后继续保存之前的快照，待保存期间数据变化或重复点击不重新查询、不开第二个选择器。
- 设置页打开状态和滚动位置保存。导出结束后一次性滚动到数据导出区域，展示成功、取消或错误；进行中禁止重复点击。
- 成功、取消与写入失败清理本次缓存文件；缓存失效或生成阶段恢复时提示重新导出并允许重试。被进程中断留下的孤立缓存，后续生成时按七天到期策略清理。
- CSV 保留原来的五列、UTF-8、双引号转义和换行格式，金额改用 `BigDecimal.valueOf(fen, 2)`，避免 Double 精度与系统区域小数分隔符影响。未增加 BOM 或改变金额单位。
- 删除旧 `LedgerViewModel.prepareCsvExport` 和根部 `csvContent` 内存传递；不更改数据库、账单保存规则、PNG 导出实现或固定工具链。主机验收复用既有 ADB 工具，Python 缓存加入忽略规则。

## 实际结果

专用 `AndroidLedger_Visual_1114` / `emulator-5558`，Android 17 / API 37、SwiftShader、字体 1.0；竖屏 1080×2400 / density 420，选择器旋转为 2400×1080。脚本结束后恢复自动旋转和用户方向设置；不操作其他模拟器。

| 检查 | 实际结果 |
| --- | --- |
| `test assembleDebug assembleDebugAndroidTest` | 成功，Debug/Release 各 30 项单元测试，零失败/错误/跳过 |
| 新增格式测试 | 空账本表头；逗号、双引号、多行中文/emoji；德语区域下 Long 最大/最小金额及一分钱精确显示 |
| CSV 专项仪器测试 | 6 项通过：真实选择器重建后的保存/取消；恢复后原字节与一次查询；缓存失效、写入失败重试、生成中断恢复 |
| 填充数据的真实保存 | 独立测试账本含 2024-12-31 支出 `12345678901234.56`、2025-01-01 收入 `100.01`，含逗号、引号及换行备注；只导出当前账本，另一个账本的标记未泄漏；测试结束删除自建账本并恢复原选择 |
| 真实后台进程回收 | 主机脚本旋转系统选择器、执行 `am kill`、确认旧 PID 消失；保存/取消返回后新 PID 不同，设置页与反馈可见，缓存文件删除；保存字节 SHA-256 与原缓存一致 |
| 完整回归 | 最终 `test assembleDebug assembleDebugAndroidTest connectedDebugAndroidTest --max-workers=1` 成功，42 项仪器测试全部通过 |

主机进程回收测试使用新安装的空账本，验证的是包含表头的 **35 字节合法 CSV**；业务数据内容、跨年和账本隔离由前述填充数据的 Activity 重建测试及快照测试覆盖，不将空账本测试计作真实大数据量验收。`am force-stop` 只用于每个用例开始前重置 UI，实际恢复检查使用 `am kill` 与 PID 验证。

首次完整回归有一处旧收入备注测试在关闭备注面板后立即检查可见性失败。测试改为等待面板关闭、滚动到备注行并等待布局可见；未修改收入业务。该用例与 6 项 CSV 测试共 7 项复查成功，再完整运行 42 项成功，未把首次失败当作通过。

[验证统计与 PID/哈希](docs/csv-export-lifecycle/validation.json)。本机完整结果位于 `app/build/reports/csv-lifecycle/`，包括原始保存 CSV，不提交构建输出。

## 复现

在项目根目录运行下列命令。先将 `ANDROID_HOME` 设为本机 Android SDK 目录。示例中的模拟器序列号和 AVD 名称对应历史验收，复跑时请替换为专用测试模拟器的序列号和 AVD 名称。后续命令块沿用同一个 PowerShell 窗口中的 `$adb`。

```powershell
$adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
$env:ANDROID_SERIAL = 'emulator-5558'
$env:ANDROID_USER_HOME = Join-Path $env:USERPROFILE '.android'
$env:ANDROID_SDK_HOME = $env:USERPROFILE
.\gradlew.bat test assembleDebug assembleDebugAndroidTest connectedDebugAndroidTest --max-workers=1 --console=plain

# connectedDebugAndroidTest 会卸载其测试 APK，主机验收前重新安装。
& $adb -s $env:ANDROID_SERIAL install -r app/build/outputs/apk/debug/app-debug.apk
python -u tools/verify_csv_process_restore.py --serial $env:ANDROID_SERIAL --expected-avd AndroidLedger_Visual_1114 --adb $adb
```

若冷启动 ADB 出现 `unauthorized`，可用 `Join-Path $env:USERPROFILE '.android\adbkey'` 找到已有的本机 ADB 密钥路径，用它设置 `ADB_VENDOR_KEYS` 后重启 ADB 连接。脚本校验专用 AVD 名称，使用唯一文件名导出，保留业务数据库和应用数据。

## 范围与下一步

- 2026-11-15 的真实进程回收发生在 API 37 文件选择器打开期间。后续在 API 37 分别验收写入及生成阶段恢复。真实第三方文档提供器待验收。见 [写入恢复](EXPORT_WRITE_RELIABILITY.md) 与 [生成恢复](EXPORT_GENERATION_RELIABILITY.md)。
- 真机与第三方 CSV 消费应用尚未完成验收。当前五列账单 CSV 已改为在固定事务中每页读取至多 512 笔，性能与并发验证见 [CSV 分页对照](CSV_SNAPSHOT_COMPARISON.md)。
- OneDrive 继续暂停归档；本轮没有新增云端依赖、网络权限或后台上传。

## 2026-11-24 跨页账单的真实后台进程回收

在专用 Android 9（API 28）和 Android 17（API 37）模拟器上各执行保存和取消两个场景。验收夹具创建 1,033 笔账单，覆盖第 512/513 笔和第 1024/1025 笔的边界，包含同日同创建时间、较早创建、跨年、精确大金额和带逗号、引号、换行及 emoji 的备注。另一测试账本包含隔离标记。用现有全量查询生成对照，再核对两条路径的分页快照、笔数和关键行顺序。

系统文件选择器转到横屏并定位真实 Downloads 后，确认主 Activity 已停止且保存状态，执行 `am kill`。旧 PID 消失后，核对系统选择器保留同一个 ActivityRecord 和任务 ID，再直接保存或取消。两条路径均由新 PID 回到设置页，导出反馈可见，按钮恢复可用，本次私有 CSV 缓存清理。保存的 60,877 字节与回收前快照逐字节一致。取消未创建目标文档。验收结束删除临时文件和两本测试账本，并恢复原选中账本。

在固定工具链下构建并安装 Debug 应用和仪器测试 APK，再从项目根目录运行。脚本限定专用模拟器，`--paged-fixture` 启用仅存在于测试 APK 的夹具；默认运行使用当前选中账本。

```powershell
python -u tools/verify_csv_process_restore.py --serial emulator-5568 --expected-avd AndroidLedger_Index_API28 --paged-fixture --adb $adb
python -u tools/verify_csv_process_restore.py --serial emulator-5564 --expected-avd CsvReadClean --paged-fixture --adb $adb
```

输出默认位于 `app/build/reports/csv-lifecycle/`。复跑两台设备时可用 `--output` 指定不同目录。见 [进程、任务、文件哈希与夹具清理记录](docs/csv-api28-process-death/validation.json)。
