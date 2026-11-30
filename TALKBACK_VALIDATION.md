# TalkBack 读屏验收

在专用 Android 17（API 37）模拟器上启用镜像自带的 Google TalkBack `17.0.0.889642762`。验收使用 1080 × 2400 竖屏、420 dpi 和人民币合成账本。用单指右滑、左滑、触摸探索及双击操作，记录 TalkBack 的实际焦点和「Display speech output」字幕。系统界面为英文，应用标签为中文。

## 2026-11-27 验收结果

| 流程 | 实测结果 |
| --- | --- |
| 焦点顺序和记账 | 首页右滑依次到达「账单、预算、资产管家、账本」。金额键按键盘顺序移动，日期和保存按钮有明确名称。双击数字键输入并保存 ¥45.67 餐饮支出，随后读到带负号的账单金额。 |
| 账本切换和收支 | TalkBack 读出账本名、人民币币种以及选中状态。双击另一账本后焦点回到「切换账本」。读出原合成账本的工资 `+¥56.78` 和餐饮 `−¥12.34`，Room 数据核对了金额和所属账本。 |
| 图表读数 | 打开周趋势后逐日右滑，读到 11 月 23 日 ¥0.00、11 月 27 日支出 ¥12.34。切换到收入后读到 11 月 27 日 ¥56.78 和工资分类占比 100.0%。关闭逐日数据后焦点回到对应趋势图。 |
| 设置与主题 | 右滑依次读出「记账类别、默认记账类型、个性装扮」。原橙色读为已选中，Baby Pink 读为未选中。选择 Baby Pink 后读为已选中的单选按钮。完成后焦点回到「个性装扮」，退出设置后回到「设置」入口。 |

基线 `<private-development-baseline-12>` 上，金额框虽显示数字，TalkBack 只读「记账金额」。修复后朗读当前金额，并将底栏主「记账」控件读作单个按钮。原趋势图逐点取值依赖长按位置，新增了可由 TalkBack 双击打开的日期与精确金额列表。手指长按和滑动仍显示原有读数提示。

固定 AGP 8.6.1、Gradle 8.7 和 JDK 17 下，应用和仪器测试 Debug APK 构建成功。Debug 和 Release 各通过 44 项单元测试，另通过 5 项 Android 回归，覆盖整数币种和两位小数、趋势数据的无障碍点击、原有长按滑动，以及主题选择和重开保持。

「图表」「我的」等部分底栏标签仍会重复读出，明细和分类排行仍会附带内部编号。这些文字已记录在字幕中。此次核对了送往朗读的文本、控件角色和实际焦点，真机表现和语音发音留待设备可用时验证。[TalkBack 字幕、焦点和 APK 校验和](docs/talkback-validation/validation.json)

## 复现

在专用 Google Play 系统镜像模拟器上安装应用与仪器测试 Debug APK。启用系统的 TalkBack，并在 TalkBack 设置中打开 **Display speech output**。单指右滑移动到下一项，左滑移动到上一项，双击激活当前焦点。[Google TalkBack 导航指南](https://support.google.com/accessibility/android/answer/6006598)

在一个终端启动观察器。它只在显式传入 `talkbackProbe` 时运行，监听应用的无障碍焦点和 TalkBack 字幕。使用 `FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES` 保持真正的 TalkBack 服务运行。

```powershell
adb -s emulator-5594 shell am instrument -w -r -e talkbackProbe true -e class com.yuanbao.ledger.TalkBackObserverTest com.yuanbao.ledger.test/androidx.test.runner.AndroidJUnitRunner
```

看到 `LedgerTalkBack: ready` 后打开应用。另一个终端可读取 `adb -s emulator-5594 logcat -s LedgerTalkBack:I`。用于验收的触摸由模拟器官方控制台发送，观察器不代替 TalkBack 移动焦点或触发控件。[模拟器控制台硬件事件](https://developer.android.com/studio/run/emulator-console#fakehw)
