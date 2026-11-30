# 构建工具警告跟进

2026-11-13 核验。保留 AGP 8.6.1、Gradle 8.7、Kotlin 2.0.21、Hilt 2.52、Room 2.6.1、JDK 17 与 Java/Kotlin JVM 17。

| 警告 | 调整前 | 调整后 | 处理状态 |
| --- | --- | --- | --- |
| 处理器选项未识别 | Debug/Release 单元测试、Debug 仪器测试各 1 次 | 0 次 | 已解决 |
| KAPT 回退到 1.9 | 5 个存根任务 | 2 个主源码存根任务 | 已移除测试中的多余处理；主源码兼容提示保留 |
| graphics-path 原生库无法剥离符号 | 1 次 | 0 次 | 已核对预编译文件并配置原样打包 |
| SDK XML v4 / 解析器 v3 | 新 Gradle 进程可复现 | 新 Gradle 进程仍可复现 | 已定位，等待工具链兼容性升级 |

次数以执行 `test assembleDebug assembleDebugAndroidTest` 的全部编译任务为口径；增量构建的缓存命中会减少提示，不能据此判定警告已解决。

## 已完成的配置调整

`kaptTest`、`kaptAndroidTest` 会继承 `kapt`。项目测试目前没有需要 Room/Hilt 生成代码的注解，原配置仍将两个处理器和相应参数传给测试编译，导致选项未识别。现在将处理器放入 `kaptDebug`、`kaptRelease`，并设置 `includeCompileClasspath = false`。测试 KAPT 自然跳过，主源码继续生成 Room/Hilt 代码。[Kotlin KAPT 配置说明](https://kotlinlang.org/docs/kapt.html#gradle)、[Hilt 维护者对无注解源码的说明](https://github.com/google/dagger/issues/2040)

以后新增 `@HiltAndroidTest`、测试专用 `@Database`、DAO 等注解时，需向对应的 `kaptTest` / `kaptAndroidTest` 显式添加处理器；新增产品变体也应检查处理器覆盖范围。

本机没有 NDK。检查 `androidx.graphics:graphics-path:1.0.1` 的 x86、x86_64、armeabi-v7a、arm64-v8a 文件，四者均没有 `.symtab`、`.debug_*`、`.zdebug_*` 或 `.gnu_debugdata` 节，属于已剥离调试符号的预编译库。`jniLibs.keepDebugSymbols` 只匹配 `libandroidx.graphics.path.so`，按原样打包此库。四种 ABI 的 APK 内文件 SHA-256 均与原 AAR 相同。升级该依赖后需重新核对这些条件；新增其他原生库按其实际构建需求配置 NDK。

## 保留的兼容提示

Kotlin 2.0.21 的默认 KAPT 仍使用旧编译前端，自动将存根处理切换到 1.9；应用 Kotlin 编译仍使用 K2，Java/Kotlin 字节码目标保持 17。官方将早期 K2 KAPT 标为实验功能，K2 KAPT 从 Kotlin 2.1.20 起默认启用。本轮保留已验证版本，后续单独评估 Kotlin/Compose 编译插件、Room、Hilt 的兼容升级，并重新验证生成代码、迁移及完整测试。[KAPT 回退机制](https://kotlinlang.org/docs/whatsnew19.html#compatibility-of-the-kapt-compiler-plugin-with-the-k2-compiler)、[早期 K2 KAPT 状态](https://kotlinlang.org/docs/whatsnew1920.html#preview-kapt-compiler-plugin-with-k2)、[Kotlin 2.1.20 默认 KAPT](https://kotlinlang.org/docs/whatsnew2120.html#new-default-kapt-plugin)

SDK XML 提示来自 AGP 8.6.1 使用的 `com.android.tools:repository/sdklib:31.6.1`。已检查其 `SchemaModuleUtil` 源码和 `sdklib` 中非 legacy 的 `sdk-repository-01/02/03.xsd`；本机 SDK 的平台及工具元数据声明了 repository2/04。Command-line Tools 已为 22.0，仅更新该工具不会替换 AGP 进程中的解析器。后续结合 AGP 版本约束评估兼容工具链；保留 SDK 元数据原文件。

## 验证及复现

在主项目执行强制重编译验证配置后，又在独立工作副本执行 `clean test assembleDebug assembleDebugAndroidTest connectedDebugAndroidTest --no-daemon`，避免旧生成文件影响结论。Debug/Release 各 34 项单元测试、30 项仪器测试通过，设备明确选择 `AndroidLedger_UI_API37`（`emulator-5556`）。主项目另执行 `test assembleDebug assembleDebugAndroidTest --no-daemon`，确认工作目录产物可重新生成。

复现全部编译警告并保留日志：

```powershell
.\gradlew.bat test assembleDebug assembleDebugAndroidTest --rerun-tasks --no-daemon --console=plain *> "$env:TEMP\ledger-build-warnings.log"
if ($LASTEXITCODE -ne 0) { throw 'Gradle verification failed; inspect the log.' }
```

本机主目录的 `clean` 曾因运行中的模拟器持有 `app/build/onedrive-emulator.log` 与 `onedrive-emulator-error.log` 而失败。本轮保留该模拟器，改用独立副本验证干净构建。后续启动模拟器应将日志写入 `%TEMP%` 等构建目录之外；已有进程正常结束并释放句柄后，再核对主目录 `clean`。


## 2026-11-14 视觉验收后的增量复查

主工程最终 `test assembleDebug assembleDebugAndroidTest connectedDebugAndroidTest --max-workers=1` 成功，Debug/Release 各 41 项单元测试、41 项仪器测试通过。本次增量日志的 `kaptDebugKotlin` 再次出现处理器选项未识别提示，列出 `dagger.fastInit`、Hilt、Room schema 等选项；测试 KAPT 与存根任务仍为 `SKIPPED`。主源码旧前端回退提示仍有记录。

主源码在无新增注解的增量轮次中的选项行为列为待核对事项，本轮保留现有处理器作用域和工具链版本，未屏蔽日志。上述成功结果不能视为所有构建警告已经消失。实际成功日志：本机 `%TEMP%/ledger-main-visual-full2.log`。
