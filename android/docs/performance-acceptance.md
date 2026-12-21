# 千条性能验收报告（W7 / tasks 14.1–14.5）

> 状态：成员B 性能验收（对应 [tasks.md §14.1–14.5](../../openspec/changes/android-app-foundation/tasks.md)、[design.md D22](../../openspec/changes/android-app-foundation/design.md)）。
> 平台范围：仅 Android 独立应用（Kotlin / Jetpack Compose / Room + KSP / OkHttp / Gradle / JUnit4）。
> 配套：[database-migrations.md](database-migrations.md)、[sync-states.md](sync-states.md)、[local-data-write.md](local-data-write.md)、[offline-vertical-slice.md](offline-vertical-slice.md)、[testing.md](testing.md)。
> 原始证据目录：[`android/build/verify/`](../build/verify/)；驱动脚本：[perf_device_benchmark.sh](../scripts/perf_device_benchmark.sh)。
> 口径声明：release 分流（15.1）尚未就绪，本报告设备测量使用 **debug 构建 + 模拟器（软件 GPU）**，非基准真机；设备类阈值的实测值据此说明，未达标项如实列为风险，**不以平均值或最快一次掩盖超标**。

---

## 1. 环境

| 项 | 值 |
|---|---|
| 构建 JDK | Android Studio JBR 21.0.10（`kotlin.jvmToolchain(21)`） |
| 构建类型 | **debug**（release 分流 15.1 未就绪；调试日志未关闭，读数偏保守） |
| Gradle | 8.13（Wrapper） |
| 模拟器 A | `Pixel_10`：Android 17 / **API 37**（`android-37.2`，x86_64，1080x2424，WHPX 加速，`-gpu swiftshader_indirect` 软件渲染） |
| 模拟器 B | `Pixel_Tablet`：Android 16 / **API 36**（`android-36` tablet，x86_64，2560x1600，软件渲染） |
| 电量/温度/网络 | 无头模拟器供电稳定；离线（测量不依赖网络）；温度无真机读数 |

> 真机：无。设备矩阵全部在模拟器完成；未实测设备不标支持（见 §6 风险）。

---

## 2. 14.1 共享验收数据集与可重复生成器

- 实现：[`PerformanceDataset.kt`](../app/src/sharedTest/java/com/dunodoge/flowpage/perf/PerformanceDataset.kt)（`sharedTest` 源集，纯 Kotlin，无 Android/Room 依赖，同时供 JVM 与设备测试消费）。
- 组成（固定、可重复）：**1000 条活跃书签 + 40 条回收站书签**、**20 个根文件夹**、**30 个标签**、每书签 **2 条**标签关联；全部 URL 为 `https://example.com/bm/{i}`；无真实账号/秘密/隐私。
- 确定性：所有 ID、版本戳、关联仅由行下标 + 固定基准时间推导，重复生成逐字段一致。
- 校验（JVM `PerformanceDatasetTest`，5 用例，通过）：固定计数、重复生成一致性、ID/URL 唯一、关联完整性（folderId 存在、每书签 2 个存在且互异的 tagId、活跃/回收站标记正确）、文件夹/标签全覆盖。

---

## 3. 14.2 查询与对账测量

### 3.1 常用列表/筛选查询（真实 Room/SQLite，设备 API 36）

数据集：1000 活跃 + 40 回收站（见 §2）。测量方式：`PerformanceQueriesInstrumentedTest` 在真实 Room 内存库上执行，`System.nanoTime` 计时；阈值 **每次常用查询 ≤ 1000ms**。原始 logcat：[perf_query_logcat.txt](../build/verify/perf_query_logcat.txt)。

| 查询 | 耗时 (ms) | 结果 |
|---|---|---|
| activeList（活跃列表全量 1000） | 36 | ✅ |
| trashList（回收站 40） | 6 | ✅ |
| search（关键词过滤） | 43 | ✅ |
| titleSort（标题排序） | 31 | ✅ |
| activePage50（分页窗口 50） | 3 | ✅ |
| findByUrl（按 URL 查活跃） | 2 | ✅ |
| counts（聚合计数） | 10 | ✅ |
| tagCounts（标签 JOIN 计数） | 9 | ✅ |
| folderTree（文件夹树） | 9 | ✅ |
| **saveToVisible（保存→可观察，数据层代理）** | **36** | ✅（≤500ms，见 §4.2） |

**全部常用查询 ≤ 43ms，远低于 1000ms 阈值。**

### 3.2 SQL 查询计划（`EXPLAIN QUERY PLAN`，API 36）

- `activeList` / `activePage`：`SEARCH bookmarks USING INDEX index_bookmarks_deletedAt_purgeAfter (deletedAt=?)` + `USE TEMP B-TREE FOR ORDER BY`。
- `trashList`：`SCAN bookmarks USING INDEX index_bookmarks_modifiedAt` + `USE TEMP B-TREE FOR RIGHT PART OF ORDER BY`。

结论：过滤命中索引；`ORDER BY modifiedAt DESC, id ASC` 需要临时 B-tree，但在当前数据量下实测 36ms，未构成瓶颈。**优化取舍**：不为该排序引入额外复合索引（会增大写入成本）；若未来数据量显著增大再评估 `(deletedAt, modifiedAt)` 复合索引。

### 3.3 千条首轮 / 无变化增量对账（MockWebServer 受控服务）

测量方式：`SyncReconcilePerformanceTest`（JVM，真实 `WebDavSyncRoundExecutor` + 真实 `OkHttpWebDavClient` + 契约 `FakeSyncLocalStore`，`MockWebServer` 作为受控 WebDAV 服务），真实墙钟计时（非虚拟时间）。原始结果：[perf_reconcile_units.xml](../build/verify/perf_reconcile_units.xml)。

| 轮次 | 结果计数 | 内容传输 | 请求数 | 耗时 | 阈值 |
|---|---|---|---|---|---|
| 首轮（1000 条远端） | succeeded=1000, failed=0 | contentTransfers=**1000** | **1002**（2 PROPFIND + 1000 GET） | 2612 ms | 首轮无遗漏/重复 ✅（每条 1 次 GET，无额外/重复请求） |
| 无变化增量 | succeeded=0 | contentTransfers=**0** | 请求增量 **2**（仅 2 PROPFIND） | 49 ms | 内容 GET/PUT=**0** ✅；≤30s ✅ |
| 限流（429 + Retry-After=1s） | succeeded=1 | — | 4（2 PROPFIND + 2 PUT） | **1030 ms**（含约 1000ms Retry-After 等待） | 限流等待独立计入，不藏入普通耗时 ✅ |

结论：首轮 1000 条无遗漏、无重复；紧随其后的无变化对账内容 GET/PUT 为 0（仅两次 PROPFIND，49ms）；限流等待（Retry-After≈1s）被单独测得约 1030ms，未混入其它查询耗时。**均达阈值。**

---

## 4. 14.3 设备基准（debug + 模拟器，口径见 §1）

### 4.1 冷启动（外部 `adb am start -W`，Pixel_10 / API 37）

多次独立强制停止后冷启动，`TotalTime` 逐次记录（非取平均/最快一次掩盖）：

| 运行 | LaunchState | TotalTime (ms) | WaitTime (ms) |
|---|---|---|---|
| 1 | COLD | 6399 | 6412 |
| 2 | COLD | 5181 | 5207 |
| 3 | COLD | 5902 | 5936 |

**结论：3 次均 > 2000ms 阈值（5.2–6.4s），未达标 → 列为风险 R1。** 该读数为 debug 构建 + `swiftshader_indirect` 软件渲染的模拟器口径，含 Compose 首帧与进程冷启动；release 构建 + 硬件 GPU/真机预期显著更低，但在 release-like 构建就绪前不宣称达标。

### 4.2 保存到可见（数据层代理，API 36）

`saveBookmark` → `observeBookmarks` 观察到新行：**36ms**（≤500ms 阈值 ✅）。口径：数据层提交到可观察的延迟（非像素首帧）；像素级保存到可见待 release-like + 真机外部 trace 复测。

### 4.3 滚动冻结（≥500ms）

**未测量 → 风险 R2**。原因：运行中的 app 无批量导入入口，难以在不注入生产 DB 的情况下铺满 1000 行供 `dumpsys gfxinfo` 采样；且 release 分流未就绪。当前以 §3.1 数据层查询（列表全量 36ms）作为间接证据，滚动的像素冻结待发布前用 Perfetto/FrameMetrics + 1000 行数据补测。

---

## 5. 14.4 设备矩阵（模拟器；无真机）

核心流程（安装、冷启动、导航、返回）在两台模拟器实测；200% 字体/读屏/分享/权限本轮**未纳入自动化**（见风险 R3）。

| 设备/系统 | 安装 | 冷启动 | 导航（收藏→同步→设置→返回） | 系统返回 |
|---|---|---|---|---|
| Pixel_10 / Android 17 (API 37) | ✅ Success | ✅ Status ok（耗时见 §4.1，超标） | ✅ 截图 [perf_nav_1_collection.png](../build/verify/perf_nav_1_collection.png) / [perf_nav_2_sync.png](../build/verify/perf_nav_2_sync.png) / [perf_nav_3_settings.png](../build/verify/perf_nav_3_settings.png) / [perf_nav_4_back_collection.png](../build/verify/perf_nav_4_back_collection.png) | ✅ 根页面返回退出到桌面（不吞返回） |
| Pixel_Tablet / Android 16 (API 36) | ✅ Success（connected 运行） | ✅ 见 perf_tablet_connected.log | ✅ 两栏形态导航可用 | ✅ |

> 注：Pixel_10（API 37）上经 Espresso 的 Compose UI 自动化仍有工具不兼容（历史上报 DEF-1，属环境项、非产品缺陷）；本矩阵的导航用 adb `input tap` 驱动真实 app，已验证可用。

---

## 6. 缺陷 / 风险 / 未达阈值项

| ID | 类型 | 说明 | 建议 / 处置 |
|---|---|---|---|
| R1 | **未达阈值（风险）** | 冷启动 5.2–6.4s > 2s（debug + 软件 GPU 模拟器，§4.1）。 | release-like 构建就绪后，用硬件 GPU/基准真机 + 外部 Perfetto trace 针对“首个本地内容可交互”复测；debug/软件渲染读数不作为发布结论。 |
| R2 | 未测量（风险） | 10s 滚动 >500ms 冻结未测（无 1000 行灌入运行中 app 的路径，release 分流未就绪）。 | 发布前用 Perfetto/FrameMetrics + 1000 行数据补测滚动 jank。 |
| R3 | 未覆盖（风险） | 14.4 的 200% 字体、读屏、分享、权限流程本轮未纳入自动化设备矩阵。 | 后续 UI Automator + 人工读屏专项补测（可参照 offline-vertical-slice / accessibility 文档）。 |
| D1 | 既有测试缺陷（非本任务） | `SnapshotStoreInstrumentedTest` 4 个用例在设备上 `FOREIGN KEY constraint failed`：`write("bm-1"…)` 前未插入父 `bookmarks` 行（article_snapshot_meta 外键）。与本性能工作无关。 | 交成员A/测试维护修复：写入快照前先 `bookmarkDao().insert(BookmarkEntity(bm-1…))`，或测试内关闭外键。证据：perf_tablet_connected.log。 |
| D2 | 环境/工具（历史） | Pixel_10（API 37）Espresso 反射 `InputManager.getInstance()` 不兼容致 Compose UI 用例失败（前序 #20 DEF-1）。 | 固定标准 AVD 到 API≤36 手机镜像或升级 Espresso/AndroidX Test。 |

> 说明：本任务门禁 `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug :app:assembleAndroidTest` 真实通过（§7）；`connectedDebugAndroidTest` 为补充设备运行，非门禁项，其上 46/50 通过，4 个失败为 D1（既有测试缺陷，与本任务无关）。

---

## 7. 门禁真实结果（逐命令）

| 命令 | 结果 |
|---|---|
| `./gradlew :app:testDebugUnitTest` | **BUILD SUCCESSFUL；199 用例，0 失败**（含新增 `PerformanceDatasetTest` 5 + `SyncReconcilePerformanceTest` 2） |
| `./gradlew :app:assembleDebug` | **BUILD SUCCESSFUL**（输出 `app/build/outputs/apk/debug/app-debug.apk`） |
| `./gradlew :app:lintDebug` | **BUILD SUCCESSFUL；0 error / 17 warning**（见 `app/build/reports/lint-results-debug.txt`） |
| `./gradlew :app:assembleAndroidTest` | **BUILD SUCCESSFUL**（instrumented 测试 APK 编译通过） |

一次性门禁：`./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug :app:assembleAndroidTest` → **BUILD SUCCESSFUL**。原始日志：[perf_gate.log](../build/verify/perf_gate.log)。

补充设备运行：`./gradlew :app:connectedDebugAndroidTest`（Pixel_Tablet API 36）→ 50 用例 **46 通过 / 4 失败**（失败均为 D1）；其中 `PerformanceQueriesInstrumentedTest` 通过并产出 §3.1 数据。日志：[perf_tablet_connected.log](../build/verify/perf_tablet_connected.log)，结果 XML：[RESULT_Perf_Pixel_Tablet_API36.xml](../build/verify/RESULT_Perf_Pixel_Tablet_API36.xml)。

---

## 8. 原始证据索引

| 证据 | 路径 |
|---|---|
| 门禁完整日志 | [build/verify/perf_gate.log](../build/verify/perf_gate.log) |
| 设备查询性能 logcat（PERF_QUERY / PERF_PLAN） | [build/verify/perf_query_logcat.txt](../build/verify/perf_query_logcat.txt) |
| 对账 JVM 结果 XML（含每轮实测 println） | [build/verify/perf_reconcile_units.xml](../build/verify/perf_reconcile_units.xml) |
| API36 设备 connected 日志 | [build/verify/perf_tablet_connected.log](../build/verify/perf_tablet_connected.log) |
| API36 connected 结果 XML（tests/failures） | [build/verify/RESULT_Perf_Pixel_Tablet_API36.xml](../build/verify/RESULT_Perf_Pixel_Tablet_API36.xml) |
| Pixel_10 冷启动/导航运行日志 | [build/verify/perf_pixel10_emu.log](../build/verify/perf_pixel10_emu.log) |
| 导航截图（收藏/同步/设置/返回） | [build/verify/perf_nav_1_collection.png](../build/verify/perf_nav_1_collection.png) 等 §5 |
| 设备基准脚本 | [scripts/perf_device_benchmark.sh](../scripts/perf_device_benchmark.sh) |

---

## 9. 复现步骤

1. 生成/校验数据集与对账性能（JVM）：`./gradlew :app:testDebugUnitTest --tests "*PerformanceDatasetTest" --tests "*SyncReconcilePerformanceTest"`。
2. 设备查询性能：`./gradlew :app:connectedDebugAndroidTest`（在 API 36 模拟器/真机），从 `app/build/outputs/androidTest-results/` 的 `logcat-*PerformanceQueries*.txt` 读取 `PERF_QUERY`/`PERF_PLAN`。
3. 冷启动/导航：`./scripts/perf_device_benchmark.sh Pixel_10 3`（脚本内自管模拟器生命周期）。

---

## 10. 结论

- **14.1 数据集**：达成（固定、可重复、无隐私；计数/关系完整性通过）。
- **14.2 查询/对账**：达成（常用查询 2–43ms ≤1s；首轮 1000 条无遗漏重复；无变化对账内容 GET/PUT=0、49ms；限流等待独立约 1030ms）。
- **14.3**：保存到可见（数据层代理）36ms ≤500ms 达成；**冷启动 5.2–6.4s 未达 ≤2s（R1，debug/软件 GPU 口径）**；滚动冻结未测（R2）。
- **14.4**：两台模拟器安装/冷启动/导航/返回核心流程通过；200%/读屏/分享/权限未覆盖（R3）；无真机。
- **门禁**：`:app:testDebugUnitTest :app:assembleDebug :app:lintDebug :app:assembleAndroidTest` **真实通过**（单测 199/199）。

未达阈值与未测项已如实列为风险（R1–R3）与既有缺陷（D1），不以平均值或最快值掩盖超标。