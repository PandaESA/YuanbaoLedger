# 元宝记账

[![License Apache-2.0](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)

<img src="app/src/main/res/drawable-xxxhdpi/ic_yuanbao_foreground.webp" alt="元宝记账应用图标" width="112" align="right">

元宝记账是一款离线优先的 Android 记账应用。你可以记录日常收支，为不同用途建立独立账本，查看预算、资产和月度报告。日常记账无需注册或联网。

[下载安装](#下载安装) · [功能](#主要功能) · [数据备份与更新](#数据备份与更新) · [本地开发](#本地开发) · [反馈](#反馈) · [开源协议](#开源协议)

## 应用截图

| 收支明细 | 新增账单 | 收支图表 | 月度报告 |
| :---: | :---: | :---: | :---: |
| <img src="docs/readme/home.png" alt="按日期分组的收支明细和月度汇总" width="190"> | <img src="docs/readme/record.png" alt="选择支出类别和输入记账金额" width="190"> | <img src="docs/readme/charts.png" alt="月度支出趋势和分类排行" width="190"> | <img src="docs/readme/monthly-report.png" alt="月度账单的收支结余和分类环图" width="190"> |

截图取自 Android 模拟器，账本和交易均为虚构样例。

## 下载安装

**[下载元宝记账 v0.1.1（APK）](https://github.com/PandaESA/YuanbaoLedger/releases/download/v0.1.1/YuanbaoLedger-0.1.1-vc2-release.apk)** · [版本说明](https://github.com/PandaESA/YuanbaoLedger/releases/tag/v0.1.1) · [SHA256SUMS.txt](https://github.com/PandaESA/YuanbaoLedger/releases/download/v0.1.1/SHA256SUMS.txt)

安装前可将下载文件的 SHA-256 与校验文件中的值比对。已安装 v0.1.0 正式版的用户请参阅[覆盖更新](#覆盖更新)。

- 手机须运行 **Android 8.0（API 26）或更高版本**。项目的编译和目标 API 均为 35。现有验收记录覆盖 Android 9 和 Android 17 模拟器中的部分场景，最低版本真机和部分厂商系统仍待验证。
- **安装到手机**时，将 APK 传到手机并用文件管理器打开。若系统提示，按提示允许当前来源安装应用，再确认安装。已安装旧自用测试版时，请先阅读[旧测试版迁移](#旧测试版迁移)，不要直接卸载。开发者可按[本地开发](#本地开发)的步骤构建 Debug APK。
- **首次打开**时，应用自动建立人民币「个人」账本。点底栏「记账」，选择收入或支出、类别和金额后保存。

## 主要功能

| 功能 | 可以做什么 |
| --- | --- |
| 收支明细 | 新增、查看、编辑和删除账单，可指定日期并填写备注。明细按天分组，支持切换月份和复用当前账本、当前类别的最近备注。 |
| 多账本与类别 | 创建、切换和管理账本，每个账本单独选择币种，金额按原币显示及统计。支持自定义类别及图标、拖动排序、停用和恢复类别。 |
| 统计与报告 | 按周、月、年查看收支趋势、分类占比和排行，进入分类查看对应账单。支持年度汇总和单月报告，月度汇总可保存为 PNG 或通过系统分享。 |
| 预算与资产 | 设置月度、年度的总预算和分类预算，查看支出与剩余额度。管理现金、银行卡和负债等账户，查看资产、负债及净资产的历史趋势。 |
| 导入、导出与个性化 | 导入和导出账单 CSV，导出并恢复单个账本的备份 CSV。支持选择主题色和默认记账类型。 |

## 数据备份与更新

### 本地存储与迁移

账本、账单、类别、预算、资产及历史快照保存在应用私有目录下的 Room（SQLite）数据库中。主题色和默认记账类型由 SharedPreferences 保存。当前应用未对数据库额外加密。卸载应用或清除应用存储前，请先将所需数据导出至应用外并核对文件。

当前数据库为 **v8**，注册了 v1 至 v8 的逐版本迁移，未启用缺少迁移时清库重建的回退策略。v4 → v5 的资产历史由旧记录按创建时间和已有余额回填，无法补回当时未记录的余额变化。[迁移实现](app/src/main/java/com/yuanbao/ledger/data/local/AppDatabase.kt) · [已导出的 Room schema](app/schemas)

### 备份与恢复

在「我的 → 设置」中操作。CSV 文件以 UTF-8 明文保存，请妥善保管。

| 入口 | 内容与限制 |
| --- | --- |
| 数据导出 | 保存当前账本的账单 CSV，包含日期、类型、类别、金额和备注。适合在表格中查看，也可重新导入。 |
| 导出账本备份 CSV | v2 格式包含单个账本的资料、账单及相关类别、资产账户和历史快照。预算、独立的历史备注列表及全局应用偏好不在该文件中。多个账本需逐个导出。 |
| 导入 CSV | 支持五列账单 CSV 和本应用的账本备份 CSV。选择已有或新建目标账本及文件，预览后确认。恢复资产账户和历史快照时，如目标已有资产数据，需确认替换。 |

- **系统备份与换机**由 Android 管理。项目配置允许系统备份和迁移数据库及偏好文件，实际能否恢复取决于设备、系统设置和备份服务。OneDrive 自动备份和恢复目前暂停。[Android 自动备份说明](https://developer.android.com/identity/data/autobackup)
- **月报 PNG**保存的是月度统计。迁移逐笔账单请使用 CSV。

**v0.1.1 已修复部分 v2 备份能导出却无法恢复的问题。** 如果 v0.1.0 在恢复备份时提示文件超限，请保留原文件。更新后可按下列限额检查文件，再选择合适的目标账本。

- 普通 v2 备份每份最多 **10 万笔账单、800 万个 CSV 字符、单字段 65,536 个字符**。文本体积按 UTF-16 代码单元计数，包含分隔符、换行和转义引号。应用在打开保存位置前校验整份文件，超限时会提示失败。
- 已有的旧版超限 v2 文件，可在「我的 → 设置 → 导入 CSV」整份恢复到**新建账本或没有账单的现有账本**。旧文件恢复上限为 12.5 万笔、1,200 万个 CSV 字符、单字段 131,072 个字符，类别、资产账户和历史快照合计最多 1 万条。目标有资产数据时仍需确认替换。
- 恢复后的账本仍受普通 v2 导出上限约束，可能无法重新导出完整 v2。请在应用外保留完整原文件。五列 CSV 仅适合留存或迁移账单，缺少账本设置、资产账户和历史快照。

### 旧测试版迁移

此前分发的自用测试 APK 与正式 APK 签名不同，不能直接覆盖。如果还在用旧测试版，请在卸载前逐个账本导出 v2 备份 CSV，保存到应用之外（例如电脑），确认文件可读，并记下各账本的名称、币种和笔数。预算、独立的历史备注列表和全局偏好不在 v2 备份中，需另行记录。旧版若只支持五列账单 CSV，还需另行记录币种和资产资料。

如有另一台设备，请先在那台设备安装正式版，在「我的 → 设置 → 导入 CSV」选择文件和目标账本，核对预览中的币种、笔数和总金额，导入后再检查明细。请先确认账本能够完整恢复。若文件超限、预览不符或无法验证恢复，请保留旧测试版，不要卸载或清除数据。详见[首发迁移说明](https://github.com/PandaESA/YuanbaoLedger/releases/tag/v0.1.0#安装与测试版迁移)。

### 覆盖更新

**从 GitHub 正式版 v0.1.0 更新到 v0.1.1**

1. 建议先将各账本的 v2 备份分别保存到应用外。
2. 用文件管理器打开新版 APK，确认系统提示“更新”后继续。若系统拒绝覆盖、提示签名冲突或要求卸载，请停止操作，保留原应用和数据。
3. 更新后先检查当前账本、月份、收支和备注。正常覆盖无需导入备份。若明细看起来为空，请先切换到有账单的月份核对，不要清除数据。

两版正式 APK 的应用 ID 和签名证书一致，内部版本号从 1 升至 2。我们用虚构账本测试了两种更新方式，在 Android 9 模拟器上通过包管理器覆盖安装，在 Android 17 模拟器上通过系统安装器更新。两种环境都验证了重启后读取旧账和新增账单。此次升级尚未在真机上验证。

覆盖更新还需系统允许安装该版本，并有适用的数据库迁移。Debug APK 使用调试签名。详见[签名与发布说明](RELEASE_SIGNING.md)和 [Android 应用签名说明](https://developer.android.com/studio/publish/app-signing)。

## 本地开发

### 技术栈与项目结构

项目为单一 `:app` 模块，使用 Kotlin、Jetpack Compose 和 Material 3 构建界面。Compose 通过 ViewModel 和 Kotlin Flow 读取页面状态，仓储负责访问 Room、处理导入导出数据，Hilt 提供依赖注入。

| 路径 | 用途 |
| --- | --- |
| [应用源码](app/src/main/java/com/yuanbao/ledger) | `ui/` 存放界面组件和 ViewModel，`domain/` 存放领域模型、接口与统计和 CSV 逻辑，`data/` 存放仓储、DAO 与迁移，`di/` 存放依赖注入配置。 |
| [应用资源](app/src/main/res) · [开屏素材](splash-preview) | 应用图标、主题、备份规则和打包到本地的开屏动画。 |
| [本地测试](app/src/test) · [Android 仪器测试](app/src/androidTest) | 业务计算、数据库迁移以及 UI 和导入导出流程。 |

### 环境与构建

1. 获取仓库源码，用 Android Studio 打开根目录。将 Gradle JDK 设为 **JDK 17**，并在 SDK Manager 安装 **Android SDK Platform 35** 和 **Platform-Tools**。
2. 让 Android Studio 同步项目并配置本机 SDK 路径，或在命令行环境设置 `ANDROID_HOME` 指向 SDK。使用仓库自带的 Gradle Wrapper，版本以 [AGP 配置](build.gradle.kts)和 [Wrapper 配置](gradle/wrapper/gradle-wrapper.properties)为准。首次同步需能访问 Gradle 分发地址和依赖仓库。
3. 在项目根目录构建 Debug APK 并运行本地单元测试。

   **Windows PowerShell**

   ```powershell
   .\gradlew.bat :app:assembleDebug :app:test
   ```

   **macOS / Linux**

   ```sh
   sh ./gradlew :app:assembleDebug :app:test
   ```

生成的安装包位于 `app/build/outputs/apk/debug/app-debug.apk`。可按上文在手机上安装，或用 Android Studio 的 **Run** 安装到模拟器或已开启 USB 调试的设备。在独立测试设备上可执行 `:app:connectedDebugAndroidTest` 运行仪器测试，例如 Windows 下使用 `.\gradlew.bat :app:connectedDebugAndroidTest`。

需要用自己的密钥生成可持续覆盖安装的个人构建时，按[日常开发与个人构建](RELEASE_SIGNING.md#日常开发与个人构建)设置个人签名。个人 Release 使用应用 ID `com.yuanbao.ledger.personal`。

### CSV 与备份恢复专项测试

在 Windows 上使用专用 Android 9（API 28）模拟器和虚构账本。将 `ANDROID_HOME` 设为 Android SDK 目录，`JAVA_HOME` 设为 JDK 17，使用 Python 3.10 或更高版本。CSV 与 Excel 往返测试还需要安装桌面版 Excel 和 Power Query。

从项目根目录构建两份 Debug APK。将 `$serial` 与 `$avd` 换成专用模拟器的实际值，核对 `emu avd name` 的第一行与预期名称一致后再安装。启动应用并等待默认账本建立。

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest
$adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
$serial = '填入专用模拟器的 adb 序列'
$avd = '填入专用 AVD 名称'
& $adb devices
& $adb -s $serial emu avd name
& $adb -s $serial install -r app/build/outputs/apk/debug/app-debug.apk
& $adb -s $serial install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
& $adb -s $serial shell am start -W -n com.yuanbao.ledger/.MainActivity
```

下表链接记录历史 Debug 构建的结果及复现命令。运行各工具后，本次验证结果写入命令指定的 `--output` 目录。正式 APK 的签名、安装与功能结果由对应候选的验收记录跟踪。

| 专项 | 历史结果与复现命令 |
| --- | --- |
| CSV 与外部表格往返、无效文件及读取授权撤销 | [CSV 外部兼容性](docs/csv-external-compatibility/validation.json) |
| v2 备份在生成、保存选择和写入期间的中断恢复 | [v2 备份进程恢复](docs/v2-backup-process-recovery/validation.json) |
| CSV 导入中断后保留目标账本并恢复或重试 | [CSV 导入进程恢复](docs/csv-import-process-recovery/validation.json) |
| CSV、v2 备份和 PNG 导出在授权撤销、缓存失效后的反馈与重试 | [导出失效处理](docs/export-expiry-validation/validation.json) |

## 已知限制与开发计划

- **导出失败**时，若系统文件提供器无法清理目标，可能留下不完整的文件。第三方云盘、微信等接收方及较旧 Android 真机仍待专项验收。[写入验收记录](EXPORT_WRITE_RELIABILITY.md) · [分享验收记录](REPORT_SHARE_RELIABILITY.md)
- **设备适配**已在常规屏幕、小屏大字体和横屏模拟器上验收。真机、较旧 WebView、平板、折叠屏和多窗口仍待验证。
- **大账本性能**已有万笔级 Debug 模拟器测量。后续重点是低端真机的 Release 帧率、长期内存和导出表现。[性能基线](LARGE_LEDGER_PERFORMANCE.md)
- **停用内置类别**会影响所有账本的可选类别。历史账单保留原类别，自定义类别按账本保存。

## 反馈

请在本项目的 Issues 中搜索已有问题，再提交 Bug 或功能建议。Bug 请附应用版本、系统版本、设备型号、复现步骤及实际和预期结果。功能建议可说明使用场景和期望行为。公开反馈前请遮盖账单、账户和其他个人信息。

## 开源协议

Copyright 2026 PandaESA

PandaESA 有权授权的项目代码、构建脚本和文档采用 Apache-2.0。[完整许可证](LICENSE)

当前应用图标和新版开屏图层已获准随项目源码及 APK 分发，素材的授权沿用各自的条款。第三方组件遵循各自的上游条款。[第三方许可证与版权声明](THIRD_PARTY_NOTICES.md)

在 App 的「我的 → 设置 → 关于 → 开源许可」可以离线查阅协议原文和第三方声明。

## 致谢

感谢 Kotlin 与协程、AndroidX（Compose、Material 3、Room、AndroidX Test）、Dagger/Hilt、Gradle 和 JUnit 4 的维护者与贡献者。[Kotlin](https://kotlinlang.org/) · [Android Jetpack](https://developer.android.com/jetpack) · [Dagger/Hilt](https://dagger.dev/hilt/) · [Gradle](https://gradle.org/) · [JUnit 4](https://junit.org/junit4/)
