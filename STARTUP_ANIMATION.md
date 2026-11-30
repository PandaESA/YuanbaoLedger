# 元宝开屏动画接入

启动入口为 `MainActivity`。系统前导背景使用与动画相同的 `#EEBF50`，避免先展示静态图标再让元宝消失重现；内容就绪后由本地 WebView 播放约 5.2 秒的动画，结束后以 220 ms 淡出进入已准备好的明细页。开屏隐藏状态栏，保留底部系统导航与手势；进入首页时恢复状态栏。避免调用隐藏全部系统栏的沉浸式模式，以免 Android 首次使用的全屏引导遮挡动画。

## 播放行为

- 新建启动 Activity 时播放一次。按 Home 后返回、从系统文件选择器或账号授权页返回，不会从头重播。
- 播放时退到后台会暂停；旋转或 Activity 重建后从保存的前台播放进度继续。完成标志和进度保存在 `SavedStateHandle`。
- 播放期间按系统返回键直接进入首页。开屏不加入网页导航历史。
- 图片/页面加载错误、WebView 初始化或渲染进程异常时回到首页。资源加载与播放分开计时：加载超过 12 秒回退；就绪后按剩余动画时间加 5 秒渲染宽限安排保护超时，后台期间取消超时任务，恢复时重新安排。
- 系统 WebView 的减少动态效果偏好启用时显示最终画面后进入首页。该偏好分支尚未进行专项设备设置验收。

## 开屏源码与打包

Gradle 的 `syncStartupAssets` 在 `preBuild` 时从 [`splash-preview/`](splash-preview) 读取 `index.html`、`styles.css`、`animation.js` 和 `assets/scene/` 中的八张 PNG，复制到构建目录，再打包至 APK 的 `assets/startup/`。

八张图层均使用 941 × 1672 画布。金色天空为不透明底图，太阳、左右山雾、花枝、落叶、元宝和托盘水面为透明图层，金币与托盘水面合为一层。`animation.js` 管理素材路径和时间线，并在播放时叠加接触阴影和高光。

App 入口为固定的本地 HTTPS 映射地址 `https://appassets.androidplatform.net/assets/startup/index.html?app=1`，通过 `WebViewAssetLoader` 读取 APK 资源。`app=1` 隐藏网页控制按钮和准备文字。图片解码完成后通知原生层，由 App 控制播放和暂停。

`YuanbaoNative` 只提供 `ready`、`started`、`finished` 和 `failed` 四个无参数事件；`window.YuanbaoStartup` 只提供从指定进度播放和暂停。原生进度从网页实际首帧开始计时，避免把首帧等待计入旋转后恢复的位置。这个开屏 WebView 仅用于本地动画，不读取账本、账号或数据库。禁止网络加载、任意网页导航、文件与 ContentProvider 访问、DOM 存储，仅放行固定本地资源路径；结束或 Activity 销毁时移除接口、取消回调并销毁 WebView。

元宝在 1.10 秒开始下落，整张托盘水面同步从下方升起，1.90 秒同时归位，接触阴影随托盘移动并在归位时达到完整强度。素材直接渐显移入，4.20–5.20 秒使用归位后的同一组图层定格。

## 新版验证（2026-11-26）

- 仓库固定的 AGP 8.6.1、Gradle 8.7、JDK 17 执行 `test assembleDebug assembleDebugAndroidTest` 成功，Debug 和 Release 各 43 项单元测试通过。
- Android 17 折叠屏模拟器（WebView 145.0.7632.218）上，`StartupUiTest` 五项全部通过。核对了八图层离线加载、冷启动正常结束及 WebView 释放、后台暂停与重建续播、返回键跳过、资源错误回退和资源白名单。实测入场和定格均显示完整竖幅。
- Chrome 离线核对确认 1.90 秒时元宝和托盘均已归位，三种离线预览在 5.20 秒的结束帧逐像素一致。Debug APK 中的三份网页源文件与八张 PNG 均和构建输入逐字节一致。

## 较旧 Android System WebView 验收（2026-11-26）

使用独立 Pixel 2 模拟器，分辨率 1080 × 1920，密度 420，软件图形渲染。系统为 Android 9（API 28，`PSR1.180720.122`，Google APIs x86_64 镜像修订版 11）。`dumpsys webviewupdate` 确认实际提供程序为 Android System WebView `com.google.android.webview` 69.0.3497.100（版本代码 349710065）。测试仅在该模拟器上停用镜像默认选用的 Chrome 提供程序，并关闭 Wi-Fi 与移动数据。验收时 `dumpsys connectivity` 显示 `Active default network: none`。

使用隔离源码副本，以 AGP 8.6.1、Gradle 8.7、JDK 17 执行 `test assembleDebug assembleDebugAndroidTest --offline --max-workers=1 --console=plain`。Debug 和 Release 各通过 43 项单元测试，两个 Debug APK 均构建成功。应用版本为 `0.1.0`（版本代码 `1`），应用 APK 的 SHA-256 为 `3a28b0c593cfccf34618d2dbac3c05cdddccd59e1d3f2ce8b889dde0028e5565`。APK 内的 HTML、CSS、JavaScript 与八张 PNG 均与源码逐字节一致。

| 场景 | 实测结果 |
| --- | --- |
| 离线冷启动 | 从新进程启动，素材在 4.01 秒就绪，约 5.23 秒后记录 `ANIMATION` 并进入明细。 |
| 系统返回键 | 播放期间发送 `KEYCODE_BACK`，记录 `SKIPPED`，明细可见。完成后再次前后台切换时没有重播。 |
| 切后台及恢复 | 播放期间按 Home 回到系统桌面，停留 6.5 秒时仍无完成事件。回到应用时进程号相同，约 3.91 秒后记录 `ANIMATION`。仪器测试另外核对了暂停时网页进度保持和 Activity 重建后续播。 |
| 资源加载失败 | 仪器测试请求白名单内实际缺失的场景 PNG，确认 `ERROR` 和 WebView 释放。另从 Debug APK 移除元宝 PNG，重签生成仅用于验收的测试包。离线冷启动记录 `FileNotFoundException` 和 `ERROR`，随后显示明细。 |

旧仪器用例通过直接导航到白名单之外的 `missing.html` 注入错误，在 WebView 69 上等待回退超时。调整用例后，由播放中的页面请求包内真实缺失的图片，覆盖和缺页测试相同的错误回退及释放，并保留独立的白名单拒绝断言。重新构建前后的应用 APK 哈希一致。

在该 AVD 上运行 `adb shell am instrument -w -e class com.yuanbao.ledger.StartupUiTest com.yuanbao.ledger.test/androidx.test.runner.AndroidJUnitRunner`，五项全部通过。测试同时检查了八张本地图片的引用和正常结束后释放 WebView。用同一对 APK 在独立的 Android 17 AVD（WebView 145.0.7632.218）复跑五项也全部通过。

另一次最低版本 Debug 验收在 Android 8.0（API 26）模拟器上核对了首次启动及结束进程后重开的离线开屏。正式签名候选及厂商真机的开屏待验收。开屏期间进程被系统回收后的恢复、减少动态效果和低端设备帧率待专项验收。

实现参考 [Android 本地网页内容文档](https://developer.android.com/develop/ui/views/layout/webapps/load-local-content) 和 [系统开屏文档](https://developer.android.com/develop/ui/views/launch/splash-screen)。
