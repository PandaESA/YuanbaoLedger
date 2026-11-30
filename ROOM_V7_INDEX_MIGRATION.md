# Room v6 → v7 账单索引迁移

v7 新增 `(ledgerId ASC, occurredAt DESC, createdAt DESC)` 复合索引，保留原有三个单列索引。升级执行一条 `CREATE INDEX`，生成的 v7 schema 与 v6 相比仅新增该索引并更新版本和校验标识。迁移验收通过应用的数据库构建入口打开夹具。构建入口保留 v1 至 v7 的升级路径。

全量和日期范围查询均按日期降序、创建时间降序、账单 ID 升序排列。ID 升序明确了原 v6 账本索引扫描中观察到的并列顺序，让同一批账单在明细和 CSV 中保持稳定顺序。复合索引 DDL 与新装 Room 声明一致，省略显式 ID 索引列。两个目标 SQLite 版本的查询计划均能满足完整排序。

## 数据与兼容性

`TransactionIndexMigrationTest` 从导出的 v6 schema 创建有数据的库。三项测试分别校验七张业务表及自增序列、迁移库与新装库的索引定义、应用构建入口升级、同日期同时间排序、跨年汇总、账本隔离、外键约束和级联删除。所用数据库均为独立命名的测试文件。[Room 迁移测试文档](https://developer.android.com/training/data-storage/room/migrating-db-versions#test-migrations)

| 环境 | SQLite | 迁移专项 | 全量和日期范围 | 年度汇总 |
| --- | --- | --- | --- | --- |
| Android 17，API 37 | 3.50.6 | 3 项通过 | 复合索引，无临时排序树 | 原账本索引 |
| Android 9，API 28 | 3.22.0 | 3 项通过 | 复合索引，无临时排序树 | 原账本索引 |

年度汇总继续使用临时分组及排序。Android 9 使用本轮单建的模拟器，兼容性范围为迁移、数据完整性和查询计划。实际旧系统计划与仪器日志可查。[API 28 日志](docs/room-v7-index-migration/api28-migration.txt) · [API 28 查询计划](docs/room-v7-index-migration/api28-query-plans.txt) · [API 37 查询计划](docs/room-v7-index-migration/api37-query-plans.txt)

## 索引复测

Android 17 模拟器使用同一版 v7 DAO，在两种规模下测量旧索引配置、替换和并存方案，共 684 个计时样本。下表为旧配置与 v7 采用的并存配置，单位 ms，均为中位数。时间包含 Room 读取及数据映射。[原始样本、配对统计与计划](docs/room-v7-index-migration/index-results.json)

| 操作 | 1 万旧配置 | 1 万并存 | 5 万旧配置 | 5 万并存 |
| --- | ---: | ---: | ---: | ---: |
| 全量明细 | 138.0 | 118.8 | 1941.1 | 1348.3 |
| 单月明细 | 13.5 | 11.7 | 41.9 | 33.3 |
| 自然年明细 | 65.7 | 66.4 | 612.2 | 496.6 |
| 年度收支汇总 | 12.3 | 12.8 | 46.9 | 48.5 |
| 按日笔数 | 16.9 | 9.1 | 51.3 | 12.8 |
| 改日期，200 笔同一事务 | 19.0 | 20.9 | 20.7 | 26.8 |

5 万笔的全量与自然年明细在全部 12 对样本中都更快。并存配置在 5 万笔夹具增加 1368 KiB 主库占用，建索引的事务中位耗时 108ms。年度汇总继续使用原账本索引，1 万笔的自然年明细变化很小。绝对时间来自 Debug 模拟器，配对测量的比较限于本轮环境。

## 报告与 CSV 路径

在 v7 APK 上复跑原万笔基线流程三轮，共 618 个计时样本。年、月报告、图表、万笔明细尾部和 PNG 生成的现有断言通过。CSV 通过应用 ViewModel 生成真实私有快照，逐笔验证日期、类别、收支、金额、多行备注及账本隔离。三轮均恢复原业务行和账本选择。[原始测量](docs/room-v7-index-migration/ledger-results.json) · [汇总](docs/room-v7-index-migration/ledger-summary.json)

| 路径，单位 ms | v6 1 万跨年 | v7 1 万跨年 | v6 5 万跨年 | v7 5 万跨年 |
| --- | ---: | ---: | ---: | ---: |
| 全量读取 | 125.0 | 128.2 | 1521.1 | 1132.5 |
| 报告两年读取 | 104.7 | 117.4 | 901.7 | 848.9 |
| 年度报告入口 | 947.3 | 1021.6 | 696.8 | 963.3 |
| 单月报告入口 | 301.6 | 374.0 | 510.4 | 519.0 |
| 年图表 | 245.5 | 246.0 | 1009.0 | 750.3 |
| CSV 快照生成 | 218.4 | 234.2 | 1892.8 | 1516.5 |

这些中位数来自 v6、v7 两批独立运行，界面阶段还包含 Compose 调度和测试同步。5 万笔 CSV 快照的 p95 从 2054.4ms 降至 1704.0ms，年度报告入口的跨轮观测反而偏高。索引带来的读取收益以同轮配对为准，年度报告入口需要单独复测。CSV 时段止于私有快照就绪，系统文件选择器与目标文件写入由常规仪器回归覆盖。[v6 基线](docs/large-ledger-performance/summary.json)

## 复验

使用固定 AGP 8.6.1、Gradle 8.7、Kotlin 2.0.21 和 JDK 17。普通构建和回归使用 `gradlew.bat test assembleDebug assembleDebugAndroidTest connectedDebugAndroidTest --max-workers=1 --console=plain`。通过 `-Pandroid.testInstrumentationRunnerArguments.class=com.yuanbao.ledger.TransactionIndexMigrationTest` 可单独运行迁移专项。

性能夹具加入测试 APK 时使用 `-PperformanceBaseline=true`。运行 `tools/run_transaction_index_comparison.py` 和 `tools/run_ledger_performance.py`，将 `--output` 指向新的结果目录。索引夹具在隔离的 v7 库上构造三组索引配置，共享 v7 DAO 排序，并通过同一迁移函数应用索引 DDL。早先的 v6 对照由提交 `<private-development-baseline-11>` 复现。报告和 CSV 夹具使用实际应用路径及临时合成账本，检查原业务行与选择恢复。

最终构建关闭性能开关，Debug/Release 各 35 项单元测试、API 37 全部 80 项仪器测试均通过。交付包位于 `artifacts/AndroidLedger-debug.apk`，SHA-256 为 `c7e0fcb32c1555d28715cd0ba5103a6e8c6dec3dedcab8da754ae0d253ed429a`，与性能验收时一致。重装后冷启动进入明细首页。[验证清单](docs/room-v7-index-migration/validation.json) · [完整回归](docs/room-v7-index-migration/regression-tests.xml)
