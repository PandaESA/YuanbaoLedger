# CSV 快照读取对照

2026-11-20 用 Room v8 比较全量读取、单游标逐行读取和稳定键分页。三组共用现有 CSV 格式和临时文件发布流程。当时导出入口使用全量读取，正式接入结果见文末。

## 方法

- 使用 `LedgerFeature` 专用模拟器和独立 Room 数据库。每轮新建 1 万笔或 5 万笔的目标账本、29 笔日元的对照账本和一个空账本。目标账本跨 2025 和 2026 年，含同日期同创建时间的 1600 笔数据、收入与支出、超大金额、中文、引号、换行和长备注。每轮结束关闭并移除本轮数据库和缓存文件。
- 全量组走真实 Room DAO 和仓储，缓存写入前加载全部账单。游标组只查询五个导出字段，逐行写入。分页组每页最多 512 笔，用上一页末条的日期、创建时间和 ID 继续查询。三个方案均按日期降序、创建时间降序、ID 升序。
- 每种数据量独立做三轮，每组每轮预热后测四次，并轮换方案顺序。计时从读取开始到暂存文件同步并发布。每次在计时外将完整 CSV 的长度和 SHA-256 与按夹具原始记录独立排序的预期结果比较，同时检查空账本表头和其他账本隔离。
- 每 20 ms 采样托管堆和原生堆。表中的采样堆增量是同一时刻两者的峰值合计减去试验起始值。该值受 GC 影响，未单独覆盖游标共享内存或整机 PSS。耗时及内存均为 Debug 模拟器数据。每组 p95 使用最近秩法，12 个样本时等于最大值。
- 并发专项用 1 万笔账单，在首批记录进入 SQLite 游标窗口或首个分页完成后提交一次事务，包含插入、删除、两次跨排序边界修改和分类改名，再对比导出前、导出中和导出后完整文件。现行全量组直接观察 Room 查询返回的真实游标，保持原 SQL 和结果映射。两个候选还各跑一次未固定快照的对照。
- API 37 的候选通过平台只读事务固定 WAL 快照。API 28 的候选通过 `beginTransactionNonExclusive()` 固定快照，该事务持有写锁。两个实现均在同一后台线程完成查询和 CSV 逐行写入，在同步文件及重命名之前释放事务。[Android SQLiteDatabase 文档](https://developer.android.com/reference/android/database/sqlite/SQLiteDatabase#beginTransactionReadOnly()) · [SQLite 隔离文档](https://www.sqlite.org/isolation.html)

## API 37 性能结果

| 账单笔数 | 读取方式 | 耗时中位数 | 耗时 p95 | 采样堆增量中位数 | 最大采样堆增量 |
| ---: | --- | ---: | ---: | ---: | ---: |
| 10,000 | 全量 | 240.0 ms | 339.6 ms | 1.68 MiB | 3.33 MiB |
| 10,000 | 游标 | 151.1 ms | 205.4 ms | 1.39 MiB | 1.94 MiB |
| 10,000 | 分页 | 165.2 ms | 197.9 ms | 1.46 MiB | 2.30 MiB |
| 50,000 | 全量 | 1002.7 ms | 1051.2 ms | 3.67 MiB | 6.71 MiB |
| 50,000 | 游标 | 630.0 ms | 680.8 ms | 4.65 MiB | 6.57 MiB |
| 50,000 | 分页 | 632.8 ms | 728.5 ms | 3.22 MiB | 6.47 MiB |

72 个计时样本均通过完整文件校验。SQLite 3.50.6 为游标、首页和后续分页选择现有复合索引，后续分页还使用日期范围约束。三条计划均无临时排序树。[原始样本及计划](docs/csv-snapshot-comparison/api37/csv-read-performance.json)

优先接入稳定键分页。5 万笔的中位耗时比全量读取低 36.9%，与游标相差约 3 ms。分页将每次查询限制在 512 笔，实测采样堆增量中位数最低。游标的 5 万笔 p95 较低，内存表现随数据规模变化。接入时继续测量旧系统写入等待，以及大量交易集中在同一天时的分页耗时。

## 并发结果

- 在 Android 17 / API 37 上，现行全量读取在 5545 行后读入新的游标窗口，导出混合了事务前后的数据。无事务的游标和分页同样得到混合内容。固定 WAL 只读快照的游标和分页都在写入提交后继续导出，文件与提交前的 SHA-256 和长度一致。事务结束后重新导出得到提交后的文件，对照账本的导出哈希一致。[五个并发场景](docs/csv-snapshot-comparison/api37/csv-read-concurrency.json)
- 在 Android 9 / API 28 的 SQLite 3.22.0 上，三种无事务读取同样混合数据，固定事务后两个候选均保持原始快照。写线程在读事务结束后提交。测试刻意等待写线程至少 250 ms 以验证锁仍被持有，原始报告的写线程时长包含这段时间。[五个并发场景](docs/csv-snapshot-comparison/api28/csv-read-concurrency.json)

## 常规构建与回归

关闭性能开关后，Debug 和 Release 各 43 项单元测试及两个 Debug APK 构建通过。常规仪器回归运行 95 项，94 项首次通过，包括 CSV 导入、导出、系统选择器和恢复相关的 14 项。唯一失败是旧资产测试未找到信用卡分组，同一测试包在新建的 `CsvReadClean` 模拟器上单独复测通过。本轮保留原有资产测试代码。[完整回归](docs/csv-snapshot-comparison/api37/regression-tests.xml) · [单项复测](docs/csv-snapshot-comparison/api37/asset-regression-clean.txt)

交付 APK 与性能专项运行的应用 SHA-256 相同，并在新模拟器冷启动进入明细。生产和常规测试 APK 均排除了性能夹具。构建生成的 Room v8 schema 与仓库内版本逐字节一致。[验证清单](docs/csv-snapshot-comparison/validation.json) · [冷启动](docs/csv-snapshot-comparison/api37/cold-start.txt)

## 复现

使用项目固定的 AGP 8.6.1、Gradle 8.7、Kotlin 2.0.21 和 JDK 17。构建时显式启用性能夹具。

```powershell
.\gradlew.bat assembleDebug assembleDebugAndroidTest -PperformanceBaseline=true --offline --max-workers=1
python tools/run_csv_snapshot_comparison.py --serial emulator-5558 --expected-avd LedgerFeature --apk app/build/outputs/apk/debug/app-debug.apk --test-apk app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk --output docs/csv-snapshot-comparison/api37
```

在 API 28 测试设备上使用同一对 APK，并传入对应的设备序列号、AVD 名称、输出目录和 `--concurrency-only`。常规测试构建省略性能开关。

## 2026-11-21 设置页接入

「设置 → 数据导出」从数据库每次读取最多 512 笔账单，并直接写入原五列 CSV 暂存。一次导出在同一个后台线程固定一份数据库快照。后续页把剩余结果按同日期同创建时间、同日期更早创建时间、更早日期拆成三个互斥范围，由现有复合索引定位。Android 17 和 Android 9 的查询计划均显示 ID 范围定位，无临时排序。数据写完后释放读事务，再同步暂存并发布完整文件。

| 模拟器 | 同日同创建时间账单 | 全量中位耗时 | 正式分页中位耗时 |
| --- | ---: | ---: | ---: |
| Android 17 | 10,000 | 215.1 ms | 151.9 ms |
| Android 17 | 50,000 | 761.8 ms | 479.6 ms |
| Android 9 | 10,000 | 522.0 ms | 258.1 ms |
| Android 9 | 50,000 | 2004.2 ms | 1079.3 ms |

每个数据量和方案测五次，同组轮换执行先后。计时涵盖实际仓储读取、编码、同步及发布，完整文件哈希校验在计时外完成。40 个样本与独立预期一致。Android 9 测量期间主机另有 Android 17 仪器回归，不把两台模拟器的绝对时间作为设备间性能对比。[Android 17 样本](docs/csv-paged-export/api37-dense.json) · [Android 9 样本](docs/csv-paged-export/api28-dense.json)

Android 17 的 41 项专项覆盖设置页系统选择器重建、保存和取消、五列 CSV、v2 账本备份和还原、生成及写入中断。Android 9 的 2 项分页专项覆盖并发编辑及失败重试。两端都在第一和第二页交界时触发写入，核对完整输出的内容。Android 17 在暂停读取期间成功提交，Android 9 的写入等待读取结束后提交。Debug 与 Release 各 43 项单元测试通过。

另从真实设置页用空账本验证了三种后台进程回收。生成前和暂存写入后均清理本次缓存并提示重试。完整快照发布后，重启的进程继续选择文件并保存，目标文件的长度和 SHA-256 与回收前的快照一致。三种情况都核对了进程 ID 改变和缓存清理。[进程回收记录](docs/csv-paged-export/process-recovery.json) · [验证清单](docs/csv-paged-export/validation.json)
