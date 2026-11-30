# 账单操作与图表长按查数

2026-11-15 完成。本轮 APK、完整 Gradle 测试和 API 37 模拟器交互验收均通过。机器可读结果、APK 哈希和截图索引见 `docs/transaction-interactions/validation.json`。

## 已完成行为

- 首页账单行长按提供“删除、修改、查看明细”，选中行显示浅灰背景；直接点击可打开详情。
- 详情显示原类别图标、名称、收支类型、完整金额、日期/星期和备注，底部提供编辑、删除。
- 编辑复用新增记账表单，回填类型、类别、金额、日期和备注；支持全字段修改、跨月移动、重建恢复草稿与取消。保存原位更新，保留账单 ID 和创建时间，不插入重复账单。
- 删除必须确认，取消保留数据；更新、删除均锁定原账本和账单 ID。Room 明细、年月汇总和日期统计观察同一数据表。
- 允许历史账单保留已停用的原类别；禁止新账单使用停用类别，事务校验类别类型与账本归属。备注继续按账本/类别保留最近十条。
- 金额沿用严格分位解析，拒绝额外小数位与 Long 溢出；保存期间拦截重复完成。
- 首次账本尚未加载时打开新增表单，账本就绪后可正常显示类别；初始化后的草稿保留原账本，不跟随后续账本选择变化。
- 周/月/年收支趋势、分类趋势和资产趋势支持长按及按住滑动，显示完整日期/月份、精确金额、定位线和选中点，支持零点、首尾点；切换周期、日期、类型或数据后清除旧提示。
- 展开的分类占比环图支持长按/滑动查类别、金额和占比；空心与圆外不对应类别。

数据库仍为 v6，无迁移；OneDrive 保持归档。

## 实际验证

| 项目 | 结果 |
| --- | --- |
| `test` | Debug / Release 各 35 项通过，零失败、错误或跳过 |
| `assembleDebug` / `assembleDebugAndroidTest` | 成功 |
| `connectedDebugAndroidTest` | 同一轮完整 74 项通过，零失败、错误或跳过 |
| 本轮新增仪器测试 | 数据库 4 项、账单/图表交互 7 项、延迟账本加载 1 项，均通过 |
| 小屏大字体 | 720×1280、density 320、字体 1.5；3 项通过 |
| 真实横屏布局 | 1280×720、density 320、字体 1.0；3 项通过，断言 Activity 方向为横屏 |
| 旧收入流程回归 | 日期、备注、历史备注复用专项通过 |
| 系统文件选择器回归 | 真实保存/取消各 1 项，连续两轮通过，并纳入最终完整回归 |
| 最终 APK | 已安装并冷启动到首页；哈希见下方验证资料 |

新增 `ChartSelectionTest` 的 5 项单元测试覆盖触点首尾/越界、最近点、空/单点、周/年分桶、圆环方向/空心/圆外、零值及超大金额。

`TransactionMutationTest` 验证更新身份/创建时间、跨月和年月/天数汇总、账本隔离、错误类别/类型、停用类别、删除及十条备注。`TransactionInteractionUiTest` 使用独立账本，Activity 启动前准备数据，结束后清理并恢复原选择。`RecordFormLoadingUiTest` 先复现持续加载失败，再验证延迟加载修复与草稿账本隔离。

完整回归发现并修复旧测试的背景“工资”/备注重复定位和 DocumentsUI 单次触点偶发失败；前景控件限定、原生可点击节点及有界重试保留实际保存内容与抽屉关闭断言。完整回归通过后仅调整测试截图同步，再补跑 7 项交互专项通过。截图等待 Compose、原生 UI 空闲及合成帧，删除确认明确等待弹窗可见；业务源码和断言未再改变。

## 工具链与环境

交付 APK 和完整 74 项回归使用 AGP **8.6.1**、Gradle **8.7**、Kotlin **2.0.21**、JDK **17**，Java/Kotlin 编译目标均为 **17**，验证工作副本保留基准提交的构建配置。

主目录开始时已有 AGP 8.13.2 / Gradle 8.13 的未提交修改，保留原字节且不纳入本轮提交。同一最新业务源码在该配置另行执行 `test assembleDebug assembleDebugAndroidTest` 成功；测试定位修复后再次编译测试 APK 成功。不能把主目录的工具链改动误认为本轮升级。

先前路径访问和 Git 锁错误由受限进程访问边界引起，本轮在授权 Windows 进程执行正常构建。既有专用 AVD 通过官方 `emulator.exe`、仅进程级 DLL 路径和 SwiftShader 恢复，ADB 复用现有密钥获得授权；不直接探测底层 QEMU、不清空 AVD、不复制第三方 DLL、不修改系统 PATH。启动日志在 `%TEMP%`，测试后恢复原尺寸、density、字体和旋转设置。

既有 KAPT 回退/处理器选项及 SDK XML 兼容提示仍按 `BUILD_TOOL_WARNINGS.md` 跟踪。本轮没有关闭 JVM 一致性检查、升级固定工具链或恢复云端备份。

## 验收记录

- `artifacts/AndroidLedger-debug.apk`：固定工具链的本轮 Debug APK，Git 忽略构建产物。
- [验证结果和 SHA-256](docs/transaction-interactions/validation.json)、[测试汇总](docs/transaction-interactions/unit-tests.txt)。

## 复验与后续

在 JDK 17、SDK 已配置且专用模拟器在线的环境执行：

```powershell
$env:ANDROID_SERIAL = 'emulator-5558'
.\gradlew.bat test assembleDebug assembleDebugAndroidTest connectedDebugAndroidTest --max-workers=1 --console=plain
```

截图可另外传入带引号的 `'-Pandroid.testInstrumentationRunnerArguments.captureInteractions=true'` 和 `'-Pandroid.testInstrumentationRunnerArguments.captureProfile=review'`。

本轮范围为上述模拟器规格；真机、较低 Android、平板/折叠屏和更大字体仍沿用 AGENTS.md 的待办。下一预定目标仍为 PNG 分享面板生命周期验收；OneDrive 继续暂停。
