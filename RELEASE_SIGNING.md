# Android 签名与发布

元宝记账的正式应用 ID 为 `com.yuanbao.ledger`。官方证书 SHA-256 记录在 [official-certificate.sha256](release/official-certificate.sha256)。公开源码包含证书指纹、构建配置及校验逻辑。

## 日常开发与个人构建

普通开发继续使用 `.\gradlew.bat :app:assembleDebug :app:test`。正式签名相关变量仅在生成 Release 时需要。个人构建可使用自己的 PKCS12 密钥库。首次创建个人密钥时，JDK 17 的 `keytool -genkeypair` 会在终端提示输入库密码。选用自己目录中尚不存在的文件名，并妥善保管密码和密钥。

```powershell
keytool -genkeypair -storetype PKCS12 -keystore "$env:LOCALAPPDATA\yuanbao-personal.p12" -alias yuanbao-ledger-personal -keyalg RSA -keysize 3072 -sigalg SHA256withRSA -validity 10958 -dname 'CN=Yuanbao Ledger personal'
.\tools\Build-ReleaseApk.ps1 -Personal -KeystorePath "$env:LOCALAPPDATA\yuanbao-personal.p12"
```

个人包输出在 `app/build/outputs/apk/release/`，应用 ID 为 `com.yuanbao.ledger.personal`，显示版本以 `-personal` 结尾。个人签名需沿用原私钥才能覆盖个人安装。其他系统可在可信的本机终端中临时设置 `YUANBAO_PERSONAL_STORE`（绝对路径）、`YUANBAO_PERSONAL_ALIAS` 和 `YUANBAO_PERSONAL_PASSWORD`，使用 `./gradlew -PpersonalRelease=true :app:assembleRelease --no-daemon --no-configuration-cache --no-build-cache --no-scan`，完成后清除这些环境变量。库密码与密钥密码采用同一个随机长密码。

## 维护者正式构建

工具链采用提交指定的 Gradle Wrapper、AGP、Kotlin、JDK 17、Android SDK Platform 35 与 Build Tools 34.0.0。准备已审核并提交的干净源码副本，确认显示版本为 `X.Y.Z`，内部 `versionCode` 大于 [最近一次已发布的内部编号](release/last-published-version-code.txt)。首发前该文件的值为 `0`。每次正式发布后登记实际已发编号，供下一次构建检查。

在签名用 Windows 电脑上设置 Android SDK 路径。维护者从项目根目录本机执行以下命令，将占位的密钥库路径换成实际绝对路径。

```powershell
.\tools\Build-ReleaseApk.ps1 -KeystorePath 'C:\本机私人目录\yuanbao-ledger-release.p12'
```

脚本使用隐藏输入读取正式密钥库密码，只在当前进程及其构建子进程中提供。签名要求 PKCS12 中的 `yuanbao-ledger-release` 私钥条目与库使用同一密码。正式的钥库与密码保存在仓库外。签名时关闭配置缓存、构建缓存和构建扫描，使用正常日志级别。请在受信任的本机使用该流程。

正式 Release 打包前会核对私钥条目和公开证书指纹。打包后会检查 APK 签名、唯一签名者、v2 方案、应用 ID、版本、最低和目标 API 及调试标记。正式准备任务还执行 Release Lint。它从干净提交生成以下文件，并拒绝覆盖同版本已验签目录。

- `.gradle/verified-releases/YuanbaoLedger-<versionName>-vc<versionCode>/YuanbaoLedger-<versionName>-vc<versionCode>-release.apk`
- `SHA256SUMS.txt`
- `build-record.json`，含 Git Commit、计划 Tag、版本、证书与 APK SHA-256、构建时间和工具链

以实际验收过的 APK 为准。按私有验收规程完成素材、许可、全新安装、离线功能、适用的测试包迁移及正式覆盖升级验证。通过后，将同一份 APK、构建记录、校验文件、验收证据和 Git 历史备份归档到维护者的长期发布档案。重新构建得到不同摘要时，将新文件作为新的候选处理。

采用独立公开快照时，从将公开并打 Tag 的干净源码提交构建候选。在私有发布档案中登记完整的私有源提交、公开快照提交和筛选清单摘要。构建记录中的 Commit 始终指向实际构建所用源码。

### 校验已有 APK

签名验证使用公开证书指纹，可在当前发布版本的源码副本中独立运行。

```powershell
.\gradlew.bat :app:verifyOfficialApk "-PofficialApk=C:\本机发布归档\YuanbaoLedger-0.1.0-vc1-release.apk" --no-configuration-cache
Get-FileHash -Algorithm SHA256 -LiteralPath 'C:\本机发布归档\YuanbaoLedger-0.1.0-vc1-release.apk'
```

校验值与该版本的 `SHA256SUMS.txt` 比较。公开 Tag 使用 `v<versionName>`，指向正式 APK 实际构建所用提交。创建提交、Tag、推送和发布须获得维护者对相应产物与范围的授权。

## 恢复签名环境

密钥库使用 PKCS12。备份为两份独立保管的加密归档，归档密码和密钥库密码分别存放于维护者的密码管理器。重新安装 Windows 或更换电脑时，安装已记录的 JDK、Android SDK 构建工具及 7-Zip，把任一备份恢复到加密磁盘上的私人目录。用密钥库密码读取证书 SHA-256，先对照已登记的公开指纹，再签署独立演练 APK，并用 `apksigner verify --verbose --print-certs --min-sdk-version 26` 核实。两份备份应逐份验证。恢复完成后由维护者处置临时密钥库副本。遇到密钥不可用或疑似泄露时暂停官方发布，先确认备份与影响再决定更新和迁移路径。

## GitHub Release 记录模板

- 版本名、内部版本号、Tag、对应公开源码的完整 Commit
- APK 文件名、APK SHA-256、签名证书 SHA-256、构建记录
- 主要变更与已知限制，引用 [CHANGELOG.md](CHANGELOG.md)
- 最低系统、首发安装与测试版迁移说明，明确 v2 能恢复和需另行记录的数据
- 实际测试设备、Android 版本及验收结果，链接已脱敏的证据
