# 账单复合索引性能对照

对比 Room v6 的现行索引和两种复合索引方案。替换方案用 `(ledgerId, occurredAt DESC, createdAt DESC)` 替换 `index_transactions_ledgerId`。并存方案添加同一个复合索引，同时保留旧账本索引。三组均保留日期和类别的单列索引。复合索引以账本开头，后两列与账单列表的排序条件一致。[SQLite 查询规划文档](https://www.sqlite.org/queryplanner.html#searching_and_sorting_at_the_same_time)

## 迁移决策

选择**并存方案**进入 Room v6→v7 迁移验证。5 万笔全量读取约节省 638ms，按日笔数查询约节省 39ms。年度汇总续用旧账本索引，中位数为 39.6ms。替换方案在两个规模下的全部 24 对年度汇总样本均变慢，5 万笔时约从 43ms 升到 105ms。

并存方案的 5 万笔库增加 1.34 MiB，约为原主文件的 8.8%。200 笔改日期的事务中位数增加约 3.8ms，删除增加约 1.3ms。下一轮验证应覆盖 Room 升级完整性、相同排序键的账单行为、旧版 Android 的查询计划以及实际报告和导出路径。本轮实验 DDL 在独立 Room v6 夹具上执行，正式库仍为 v6。

## 实测

2026-11-19，`AndroidLedger_Visual_1114` / `emulator-5558`，SQLite 3.50.6，WAL 与 `synchronous=NORMAL`。两种规模各三份种子库，每份复制三组，共 684 个计时样本。每种规模每组有 12 个读取样本和 18 个写入样本。所有查询结果、写入和清理断言均通过。[原始样本、配对统计及查询计划](docs/transaction-index-comparison/results.json) · [仪器测试日志](docs/transaction-index-comparison/instrumentation.txt)

以下为中位数，单位 ms。写入每批 200 笔。

| 操作 | 1 万现行 | 1 万替换 | 1 万并存 | 5 万现行 | 5 万替换 | 5 万并存 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 全量明细 | 119.8 | 100.0 | 101.0 | 1666.4 | 1040.0 | 1028.7 |
| 单月明细 | 12.6 | 11.2 | 11.2 | 34.3 | 26.6 | 25.6 |
| 自然年明细 | 58.9 | 59.6 | 64.6 | 510.7 | 425.0 | 417.3 |
| 年度收支汇总 | 12.1 | 22.7 | 12.3 | 42.7 | 105.4 | 39.6 |
| 按日笔数 | 16.2 | 9.1 | 8.8 | 51.3 | 12.2 | 11.9 |
| 新增 | 16.3 | 16.9 | 18.7 | 16.2 | 14.9 | 15.3 |
| 改日期 | 17.7 | 20.1 | 18.4 | 18.8 | 22.8 | 22.6 |
| 删除 | 13.8 | 14.3 | 14.0 | 13.2 | 14.5 | 14.6 |

1 万笔的自然年读取在两种方案下均未显示同等收益，并存方案 12 对样本仅快 2 对。5 万笔并存方案的全量、自然年和按日笔数在 12 对样本中均更快。5 万笔并存方案的批量改日期在 18 对样本中均较慢。新增批次的变化随规模而异。

| 规模 | 方案 | 主文件增量 | 索引变更中位耗时 | 提交后的 WAL 中位大小 |
| --- | --- | ---: | ---: | ---: |
| 1 万 | 替换 | 160 KiB | 14.3ms | 290 KiB |
| 1 万 | 并存 | 276 KiB | 13.3ms | 294 KiB |
| 5 万 | 替换 | 796 KiB | 92.9ms | 1416 KiB |
| 5 万 | 并存 | 1376 KiB | 78.9ms | 1404 KiB |

两种复合索引方案在全量、单月和自然年明细查询中均消除了临时排序树。按日笔数查询可以直接从复合索引取得所需列。并存方案下，SQLite 仍为年度收支汇总选用旧账本索引，年度分组和排序继续使用临时树。这解释了为何同一个复合索引需要区分替换与并存两种方式来验证。[SQLite 查询计划文档](https://www.sqlite.org/eqp.html)

## 测量方法

- 专用 Android 17 / API 37 模拟器上的 Debug 仪器测试。每种规模生成三组独立的 Room v6 文件，目标账本含 1 万或 5 万笔，另有相当于目标账本 20% 的干扰账单。合成记录横跨 2025、2026 两个自然年，入库顺序与账单日期交错。
- 每组先提交种子数据并截断 WAL，再关闭数据库复制三份。替换和并存方案各在一个事务中调整索引，同时记录 DDL 耗时和提交后的 WAL 文件大小。
- 读取走生产 Room 仓储，包含查询、游标读取和 Kotlin 对象组装。三种方案各预热一次，之后轮换先后顺序，各测四次。统计全量、单月、自然年明细、年度收支汇总和按日笔数。
- 写入走生产 Room DAO，分别以一笔事务提交 200 次新增、改日期和删除。每组有一次预热和六次交替采样，每批结束清理新增行，以维持规模。写入耗时覆盖事务提交，以设备 SQLite WAL 同步策略为准。
- 记录 `EXPLAIN QUERY PLAN` 并校验全量、月度和年度读取的替换方案使用复合索引。逐次比较三种方案返回的完整结果和顺序，并用夹具验证范围、合计和账本隔离。写入后校验行数、外键和数据库完整性。
- 空间在写入批次之前采集。主文件大小含空闲页，`usedPageBytes` 按页数扣除 freelist。WAL 单独报告。临时排序树根据查询计划判断，未单独计时。夹具创建和清理在计时之外，全部使用随机命名的独立文件。
- 全部样本保留于 JSON。配对百分比按每轮同操作耗时的比值计算，再取中位数。测量覆盖预热后的单进程串行负载。试验使用唯一创建时间校验排序，真机 Release、并发写入和相同日期与创建时间的排序另需验证。

## 复验

使用仓库的固定验证工具链 AGP 8.6.1、Gradle 8.7、Kotlin 2.0.21、JDK 17，在专用 AVD 在线时运行：

```powershell
.\gradlew.bat test assembleDebug assembleDebugAndroidTest -PperformanceBaseline=true --max-workers=1 --console=plain
python tools/run_transaction_index_comparison.py --serial emulator-5558 --apk app/build/outputs/apk/debug/app-debug.apk --test-apk app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
```

测试类在开启 `performanceBaseline` 时加入测试 APK。主机脚本校验 AVD 名称，运行指定测试，将仪器测试日志和 JSON 保存至 `docs/transaction-index-comparison`。

关闭性能开关后，固定工具链构建 Debug APK 与测试 APK，并执行 Debug/Release 各 35 项单元测试、5 项账单修改和 Room 迁移专项，全部通过。生产 APK 的 SHA-256 与万笔基线一致。生产和普通测试 APK 的 DEX 均已核查。[验证记录](docs/transaction-index-comparison/validation.json) · [专项报告](docs/transaction-index-comparison/regression-tests.xml)
