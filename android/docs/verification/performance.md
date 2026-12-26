# 千条/千块性能验收：数据集、故障注入与外部测量方案（§12.1）

> 状态：§12.1 交付骨架（成员A 实现，成员B 验收）。本文件固定**四组性能数据集**、**故障注入 helper** 与
> **release-like 外部测量方案**，并给出逐次结果表模板与 I17 / L30 / R26 / T29 的证据落点。
> 平台范围：仅 Android 独立应用（Kotlin / Jetpack Compose / Room + KSP / OkHttp / Gradle / JUnit4）。
> 口径声明：**逐次记录、逐次判定；未运行 = 未验收；禁用平均值、估算或“最快一次”替代实测**。
> 进度：§12.2/§12.3/§12.4 已在 Pixel Tablet API36 debug 模拟器实跑（§10/§11/§12）；达标判定以各节明细为准
> （I17、R06、T29 达标；L30/R26 首屏与图片子项达标）。**滚动冻结真机硬件 GPU 复测（HUAWEI ART-AL00x / Android10 /
> API29 / 真实 GPU / 2026-12-26，§10.4.1/§11.4.1）**：L30 达标（p99 69–97ms ≤ 500ms）；R26 仍不达标（p99 1000–1050ms > 500ms，
> 较软件 GPU 3450ms 大幅改善，component-level 单次 26 帧小样本）。

---

## 1. 环境（B-02 基准设备实跑时逐项填写）

| 项 | 值 |
|---|---|
| 设备型号 | `Pixel Tablet`（AVD，emulator-5554） |
| Android 版本 / API | Android 16 / **API 36** |
| 屏幕分辨率 / 密度 / ABI | 1080x2340（override；物理 2560x1600）/ x86_64 |
| 构建类型 | **debug**（`assembleDebug` 产物，connected 安装；读数偏保守，非 release-like） |
| 构建哈希（APK sha256） | `ce0b99bbcb69fddb70ba415ae28886b3d3013148b447eaf59cea13766c2f0693`（app-debug.apk，30063218 bytes） |
| 网络条件 | 数据层/预览测量不依赖网络（离线等价） |
| 电量 / 温度 / 后台清理 | 无头模拟器；未做热降频/省电约束采集 |

> 说明：设备、系统、网络、构建哈希是判定达标的前提；缺任一字段的读数不作为验收证据。

---

## 2. 四组版本化性能数据集

四组均为纯 Kotlin（`sharedTest` 源集，无 Android 依赖），可被 JVM 单测与设备测试共享；全部为
`example.com` 占位数据，无真实账号、秘密或隐私；生成结果逐字段、逐字节可重复。

| 组 | 数据集 ID | 版本 | 计数 | 生成/落点 | 校验测试 | 矩阵 |
|---|---|---|---|---|---|---|
| 收笺 | `intake-batch-1000` | 1 | 1000 项 | [IntakeDataset.kt](../../app/src/sharedTest/java/com/dunodoge/flowpage/perf/IntakeDataset.kt) | [IntakeDatasetTest.kt](../../app/src/test/java/com/dunodoge/flowpage/perf/IntakeDatasetTest.kt) | I17 |
| 管理 | `library-management-1000` | 1 | 1000 活跃 + 40 回收站 + 20 文件夹 + 30 标签 + 每书签 2 标签 | [PerformanceDataset.kt](../../app/src/sharedTest/java/com/dunodoge/flowpage/perf/PerformanceDataset.kt) | [PerformanceDatasetTest.kt](../../app/src/test/java/com/dunodoge/flowpage/perf/PerformanceDatasetTest.kt) | L30 |
| 阅读 | `reader-blocks-1000` | 1 | 单篇 1000 块（950 文字 + 40 图片 + 10 视频） | [ReaderDataset.kt](../../app/src/sharedTest/java/com/dunodoge/flowpage/perf/ReaderDataset.kt) | [ReaderDatasetTest.kt](../../app/src/test/java/com/dunodoge/flowpage/perf/ReaderDatasetTest.kt) | R26 |
| 转移 | `transfer-bookmarks-1000` | 1 | 1000 书签 + 25 文件夹（5 根 + 20 子）+ 30 标签 + 每书签 2 标签 | [TransferDataset.kt](../../app/src/sharedTest/java/com/dunodoge/flowpage/perf/TransferDataset.kt) | [TransferDatasetTest.kt](../../app/src/test/java/com/dunodoge/flowpage/perf/TransferDatasetTest.kt) | T29 |

### 2.1 收笺 1000 项（I17）

- 组成：700 NEW（唯一规范化 URL）+ 200 EXISTING（150 命中已有书签、50 批内重复）+ 100 INVALID
  （50 无显式 http(s) 链接、50 危险 scheme）。NEW+EXISTING+INVALID = 1000，计数守恒（基础集不含 FAILED）。
- 覆盖：批量逐条预览、批内去重、与库内已有书签去重、无效项分项。
- 确定性：每项 `itemId = IN-{i}`，URL 与文本仅由行下标推导；`intakeItems()` 物化为冻结契约 `IntakeItem`。
- 校验：固定计数与守恒、重复生成一致、`itemId` 唯一、NEW URL 唯一且与库不交叉、重复/无效覆盖真实、
  有效项物化出非空 `NormalizedUrl`。

### 2.2 管理 1000 条（L30）

- 组成（固定）：1000 活跃书签 + 40 回收站书签、20 根文件夹、30 标签、每书签 2 条标签关联；
  全部 URL 为 `https://example.com/bm/{i}`。
- 确定性：ID / 版本戳 / 关联仅由行下标 + 固定基准时间推导，重复生成逐字段一致。
- 校验：固定计数、重复生成一致、ID/URL 唯一、关联完整（folderId 存在、每书签 2 个存在且互异的 tagId、
  活跃/回收站标记正确）、文件夹/标签全覆盖。

### 2.3 阅读 1000 块（R26）

- 组成：单篇结构化 `SnapshotDocument`，块序固定，块键 `blk-0000`…`blk-0999`；`blockKey` 唯一可按序校验。
- 媒体规则：每 25 块（余数 12）一个图片块、每 100 块（余数 50）一个视频块 → 固定 40 图片 + 10 视频，其余 950 文字。
- 无文字语义污染：`ArticleText.bodyOf` 不包含图片/视频地址字段。
- 校验：固定块数与分类计数、重复生成一致、块键唯一且顺序稳定、媒体块字段良构、正文非空且不含媒体 URL。

### 2.4 转移 1000 条（T29）

- 组成：5 根文件夹 × 每根 4 子文件夹 = 25 文件夹的三层锚定树；1000 书签全部落入叶子文件夹；
  30 标签、每书签 2 标签；`createdAt/read/starred/archived` 按行下标派生。
- 生成方式：直接复用生产导出器 `HtmlExportWriter` / `JsonExportWriter`（同一 `ExportDataSource`），
  产出**真实可导入**的 HTML 与 JSON，保证往返保真而非自造格式。
- 校验：固定计数、重复生成一致、ID/URL 唯一、层级完整（非根均有父、5 个根）、每书签 2 个存在且互异标签；
  HTML 经生产 `HtmlBookmarkParser` 还原 1000 书签 + 25 文件夹（含父子层级）；JSON 经 kotlinx.serialization
  还原 version=1、25 文件夹、30 标签、1000 书签且 folderId/tagIds 关系完整；渲染文本不含隐私字段。

---

## 3. 故障注入 helper（12.2–12.4 复用）

落点：[FaultInjection.kt](../../app/src/sharedTest/java/com/dunodoge/flowpage/perf/FaultInjection.kt)。

- 三类注入，均不破坏正常数据集（只在调用时包装或截断，不改 fixture 本身）：
  - `TRANSPORT_FAILURE`：`faultySource(delegate, TRANSPORT_FAILURE)` 在 `scanBookmarks` **委派前即抛错（无部分流）**；
    `failingSafTarget()` 让 SAF 目标写入返回 `AppResult.Failure`（`NETWORK_INTERRUPTED`）。
  - `TIMEOUT`：`faultySource(delegate, TIMEOUT, delayMs)` 先 `delay` 再委派，用于超时预算验证。
  - `PARSE_TRUNCATION`：`truncate(text, keepRatio)` 确定性截断已渲染的 HTML/JSON，模拟解析截断。
- 错误一律经封闭 `AppErrorCode` 集（`NETWORK_INTERRUPTED` / `TIMEOUT`）表达，不新增错误码。
- 复用点（**仅列本 helper 实际提供的注入面**）：T29 目标写入失败（`failingSafTarget`）、导出流传输失败/超时
  （`faultySource`）、HTML/JSON 解析截断（`truncate`）。I17 收笺单项失败、R26 图片加载失败等属 12.2/12.3 各自的
  测试编排，**本 helper 不提供、此处不声称**。

---

## 4. 测量方案（release-like + 逐次）

统一驱动脚本：[perf_release_measure.sh](../../scripts/perf_release_measure.sh)（参数化 `--serial` 设备、
`--runs` 次数、`--apk` 产物、`--out` 输出目录、`--perfetto`）；每次运行独立记录，不取平均。脚本在
Android SDK 自带 `adb` / `emulator` / `perfetto` 下可运行。另保留底座脚本
[perf_device_benchmark.sh](../../scripts/perf_device_benchmark.sh) 作为轻量冒烟。

| 场景 | 采集方式 | 阈值（矩阵） |
|---|---|---|
| 冷启动 | 逐次 `am force-stop` 后 `am start -W -S`，记录每次 `TotalTime`/`WaitTime`/`LaunchState` | 视场景；逐次判定 |
| 帧/卡顿 | `dumpsys gfxinfo <pkg> framestats` + `gfxinfo`（janky/percentile）；可选 Perfetto trace | 滚动冻结 ≤ 500ms |
| I17 收笺预览 | 设备计时：1000 项批量预览可滚动、可操作，进度真实；结果多项计数求和 | 每轮预览 ≤ 2s；新增+已存在+无效+失败=1000 |
| L30 列表首屏 | 设备计时：筛选/排序/搜索首屏 | 每次 ≤ 1s；滚动冻结 ≤ 500ms |
| R26 正文首屏 | 设备计时：1000 块首屏 + 滚动；网络计数仅真实可见图片产生请求 | 首屏 ≤ 1s；冻结 ≤ 500ms |
| T29 导入导出 | 设备计时：1000 条导入预览；HTML/JSON 导出；往返关系/回退计数守恒 | 预览 ≤ 3s；导出 ≤ 5s；计数守恒 |
| 数据层查询 | `PerformanceQueriesInstrumentedTest`（真实 Room/SQLite，`am instrument`，读 `PERF_QUERY`/`PERF_PLAN`） | 常用查询 ≤ 1000ms（数据层代理） |

> 每个场景的“实测值”必须是该场景某一次运行的真实读数；汇总表逐行列出 run#，不写平均或估算。

---

## 5. 逐次结果表模板（实跑后逐行填写）

> 规则：**未运行 = 未验收**；一格一次运行；不得用平均值、估算、最快一次或“预期”替代“实测”。

| 场景 | run# | 阈值 | 实测 | 结果 | 证据 |
|---|---|---|---|---|---|
| I17 收笺 1000 项预览 | 1 | ≤ 2s | 60ms | ✅ 达标 | §10.1 |
| I17 收笺 1000 项预览 | 2 | ≤ 2s | 72ms | ✅ 达标 | §10.1 |
| I17 结果计数求和 | 1 | = 1000 | 1000（NEW750/EXIST150/INVALID100） | ✅ 守恒 | §10.1 |
| L30 列表筛选/排序/搜索首屏 | 1 | ≤ 1s | 133 / 108 / 110ms | ✅ 达标（数据层代理） | §10.2 |
| L30 列表滚动冻结 | 1 | ≤ 500ms | p99 4950ms | ❌ 未达标（软件 GPU） | §10.4 |
| R26 正文 1000 块首屏 | 1 | ≤ 1s | parse 250ms / body 4ms | ✅ 达标（数据层代理） | §11.1 |
| R26 正文滚动冻结 | 1 | ≤ 500ms | p99 3450ms | ❌ 未达标（软件 GPU） | §11.4 |
| R26 仅可见图片产生请求 | 1 | 计数 | 首屏 1/40（窗外 39 未请求；关图 0） | ✅ 达标（仓储级代理） | §11.3 |
| T29 1000 条导入预览 | 1 | ≤ 3s | html 507 / json 331ms（parse+build） | ✅ 达标 | §12.1 |
| T29 HTML 导出 | 1 | ≤ 5s | 32ms | ✅ 达标 | §12.2 |
| T29 JSON 导出 | 1 | ≤ 5s | 971ms | ✅ 达标 | §12.2 |

---

## 6. 证据索引

| 证据 | 路径 |
|---|---|
| 四组数据集 | [../../app/src/sharedTest/java/com/dunodoge/flowpage/perf/](../../app/src/sharedTest/java/com/dunodoge/flowpage/perf/) |
| 四组 JVM 校验测试 | [../../app/src/test/java/com/dunodoge/flowpage/perf/](../../app/src/test/java/com/dunodoge/flowpage/perf/) |
| 故障注入 helper | [FaultInjection.kt](../../app/src/sharedTest/java/com/dunodoge/flowpage/perf/FaultInjection.kt) |
| 外部测量脚本 | [perf_release_measure.sh](../../scripts/perf_release_measure.sh) |
| 轻量冒烟脚本 | [perf_device_benchmark.sh](../../scripts/perf_device_benchmark.sh) |
| 底座性能报告（口径参考） | [performance-acceptance.md](../performance-acceptance.md) |
| 逐次原始输出（实跑后） | `android/build/verify/perf/<timestamp>/`（`environment.txt` / `coldstart.csv` / `framestats.txt` / `query_logcat.txt` / `summary.md` / `*.perfetto-trace`） |

> `build/verify/` 为运行产物目录（不入库）；验收时把关键逐次数字与 trace 路径回填到 §5 与本表。

---

## 7. 矩阵映射（I17 / L30 / R26 / T29）

| ID | 阈值与守恒条件 | 数据集 | 测量 | 证据落点 | 状态 |
|---|---|---|---|---|---|
| I17 | 1000 项预览 ≤ 2s；新增+已存在+无效+失败 = 1000 | intake-batch-1000 | 设备计时 + 计数求和 | §10.1 逐次表 / `build/perf_logcat_final_main.txt` | **达标**（批量查重优化后 60/72/51ms ≤ 2s；守恒=1000，见 §10.1） |
| L30 | 1000 条筛选/排序/搜索首屏 ≤ 1s；滚动冻结 ≤ 500ms | library-management-1000 | 设备计时 + framestats | §10.2/§10.3/§10.4 表 | 首屏/分页**达标**（133/102/160、108/91/115、110/167/82ms；分页无重漏）；滚动冻结**真机硬件 GPU 复测达标**（HUAWEI ART-AL00x/API29 p99 69–97ms ≤ 500ms；软件 GPU 4950ms 为历史口径，§10.4.1） |
| R06 | 本地正文 1000 块首屏（数据层代理）≤ 1s | reader-blocks-1000 | 设备计时（parse+body） | §11.1 | **达标**（parse 204–301ms、body 3–12ms；数据层代理非像素首帧） |
| R26 | 全块可达 + 仅可见图片请求 + 滚动冻结 ≤500ms | reader-blocks-1000 | 设备计时 + 请求计数 + framestats | §11.2–§11.4 | 全块可达**达标**；可见图片请求**达标（仓储级代理；真实视口请求计数未采集，留待真机）**；滚动冻结**真机硬件 GPU 仍不达标**（HUAWEI ART-AL00x/API29 p99 1000–1050ms > 500ms；软件 GPU 3450ms 为历史口径，§11.4.1） |
| T29 | 1000 条导入预览 ≤ 3s；HTML/JSON 导出 ≤ 5s；关系与回退计数守恒 | transfer-bookmarks-1000 | 设备计时 + 往返 diff | §12.1–§12.5 | **达标**（导入 html312–507/json313–383ms（parse+build）≤3s；导出 html32–52/json600–971ms ≤5s；往返 diff=0+源保真；故障注入零写入/明确失败） |

> 详细全文见 [design.md §2.2/§2.3/§2.4/§2.5](../../../openspec/changes/android-collection-reader/design.md)
> 与 [tasks.md §12.1–§12.4](../../../openspec/changes/android-collection-reader/tasks.md)。

---

## 8. 复现步骤

1. 数据集自检（JVM，随标准 Debug 门禁）：
   `./gradlew :app:testDebugUnitTest`（覆盖 `IntakeDatasetTest` / `PerformanceDatasetTest` /
   `ReaderDatasetTest` / `TransferDatasetTest`）。
2. 构建 release-like 产物：`./gradlew :app:assembleRelease`（或退化 `assembleDebug` 并注明）。
3. 设备逐次测量：`scripts/perf_release_measure.sh --serial <id> --runs 5 --apk <apk> [--perfetto]`，
   把 `coldstart.csv` 每次读数逐行填入 §5，`framestats.txt` 用于滚动冻结判定。
4. 数据层查询：安装测试 APK 后，脚本内 `am instrument` 触发 `PerformanceQueriesInstrumentedTest`，
   从 `query_logcat.txt` 读取 `PERF_QUERY`/`PERF_PLAN`。
5. 转移导入导出（T29）：在 §12.4 的转移性能套件实跑后，把逐次数字写入 `transfer_perf_note.txt` 并回填 §5。

---

## 9. 已运行 / 未运行与限制

- **本次交付（§12.1）范围**：四组版本化数据集 + 故障注入 helper + 外部测量脚本 + 本验收骨架。
- **进度**：§12.2 已实跑（§10）——I17 **达标**、L30 首屏/分页达标、L30 滚动冻结**真机硬件 GPU 复测达标**（p99 69–97ms，§10.4.1）；
  §12.3 已实跑（§11）——R06 首屏（数据层代理）**达标**、R26 全块可达与可见图片请求子项达标（图片为仓储级代理）、
  R26 滚动冻结**真机硬件 GPU 仍不达标**（p99 1000–1050ms > 500ms，较软件 GPU 3450ms 大幅改善；component-level 26 帧小样本，§11.4.1）；
  §12.4 已实跑（§12）——T29 **达标**（导入/导出/往返/故障注入）。**未运行=未验收；禁用平均值/估算**。
- **平台中立**：本文与全部实现仅涉及 Android 技术栈。
---

## 10. §12.2 千条收笺/管理性能实测（本次真机 connected 运行）

> 环境：`Pixel Tablet`（emulator-5554）/ Android 16 / API 36 / **debug** / app-debug.apk sha256
> `ce0b99bbcb69fddb70ba415ae28886b3d3013148b447eaf59cea13766c2f0693` / 屏幕 override 1080x2340，
> 详见 §1。测量载体：真实 Room/SQLite（内存库）上的设备测试
> `com.dunodoge.flowpage.perf.IntakeLibraryPerfInstrumentedTest`，逐次 `System.nanoTime`，不取平均；
> 连接命令 `./gradlew :app:connectedDebugAndroidTest
> -Pandroid.testInstrumentationRunnerArguments.class=com.dunodoge.flowpage.perf.IntakeLibraryPerfInstrumentedTest`。

### 10.1 I17 收笺 1000 项预览（阈值 ≤2s/次；守恒 NEW+EXISTING+INVALID=1000）

| run# | 实测(ms) | 阈值(ms) | NEW | EXISTING | INVALID | FAILED | 合计 | 结果 |
|---|---|---|---|---|---|---|---|---|
| warmup（不计入达标） | 51 | — | 750 | 150 | 100 | 0 | 1000 | 预热，仅供透明 |
| 1 | 60 | ≤2000 | 750 | 150 | 100 | 0 | 1000 | ✅ 达标 |
| 2 | 72 | ≤2000 | 750 | 150 | 100 | 0 | 1000 | ✅ 达标 |
| 3 | 51 | ≤2000 | 750 | 150 | 100 | 0 | 1000 | ✅ 达标 |

结论：**I17 达标（优化后每轮 51–72ms ≤ 2s）**。语义/守恒完全不变：每轮 NEW 750（=700 新 + 50 批内待合并，
预览阶段尚未入库故仍计 NEW，与优化前逐项注入判定一致）、EXISTING 150（库内已存在）、INVALID 100，合计=1000。
优化：`IntakePreviewUseCase` 由“逐项 `locateBookmark`（≈900 次独立查询，每次含 OkHttp 归一化）”改为一次
`LibraryRepository.locateBookmarks(urls)`（`WHERE url IN (...)` 分批查询 + 一次文件夹预取；入参为已归一化
`NormalizedUrl`，不再重解析）。从优化前 3058/3584/3306ms 降至 60/72/51ms。JVM `IntakePreviewUseCaseTest`（5 用例）
回归通过，位置/批内去重/只读语义不变。**失败路径语义（有意收紧）**：旧实现逐项查询，单项失败被静默当作 NEW；
现批量查询失败则整体返回 `Failure`（happy path 不变），避免因读失败少报重复——这是刻意的更安全行为。

### 10.2 L30 管理 1000 条首屏（阈值 ≤1s/次；**数据层代理 `observeBookmarks().first()`，非像素首帧**）

| 场景 | run1(ms) | run2(ms) | run3(ms) | 阈值(ms) | 结果 |
|---|---|---|---|---|---|
| activeList（全量 1000 行） | 133 | 102 | 160 | ≤1000 | ✅ 达标 |
| titleSort（标题排序 1000） | 108 | 91 | 115 | ≤1000 | ✅ 达标 |
| search "Bookmark 05"（100 命中） | 110 | 167 | 82 | ≤1000 | ✅ 达标 |

> 口径：上表为**数据层代理**（真实 Room 上的 `observeBookmarks(query).first()`，即查询+投影耗时），**非像素首帧**
> （不含 Compose measure/layout/draw）。像素首帧不在本子项范围。

### 10.3 L30 连续分页 / 保存去重 / SQL 计划

- 连续分页：keyset 20 页 × 50 = 1000 行，`dup=false gap=false`，分页序列==全量有序快照 → ✅ 无重漏。
- 保存 operationId 去重：首次 Created（rows 1000→1001，rev=1）；同 operationId 重放 `replayNoWrite=true`
  （不再加行、rev 不变）；不同 operationId 同 URL `urlDedup=true`（返回 Existing，不再加行）→ ✅。
- SQL 计划（EXPLAIN QUERY PLAN）：
  - activeList / activePage：`SEARCH bookmarks USING INDEX index_bookmarks_deletedAt_purgeAfter (deletedAt=?)`
    + `USE TEMP B-TREE FOR ORDER BY`
  - trashList：`SCAN bookmarks USING INDEX index_bookmarks_modifiedAt` + `USE TEMP B-TREE FOR RIGHT PART OF ORDER BY`
  - keysetLatest：`SEARCH bookmarks USING INDEX index_bookmarks_deletedAt_purgeAfter (deletedAt=?)` + `USE TEMP B-TREE FOR ORDER BY`

### 10.4 滚动冻结 ≤500ms（L30 子项）——**未达标（debug + 软件 GPU 口径）**

真实运行 app + 注入 1000 行 + UiAutomator 滑动 + `dumpsys gfxinfo`（设备测试 `LibraryScrollPerfInstrumentedTest`：
经 `FlowPageApplication.container` 向真实持久库写入 `PerformanceDataset` 1000 行，启动 `MainActivity`，UiAutomator
上滑 8 次，先 `dumpsys gfxinfo <pkg> reset` 再滑动、最后 `dumpsys gfxinfo <pkg>` 汇总）：

| 指标 | 读数 |
|---|---|
| Total frames rendered | 93（确为 1000 行列表，非空库；已知行 `B-0000` 已断言可见） |
| Janky frames | 88（94.62%） |
| 50th / 90th / 95th / 99th percentile | 150 / 200 / 300 / **4950 ms** |
| GPU 90/95/99th percentile | 4950 / 4950 / 4950 ms（swiftshader 软件 GPU） |
| verdict（p99 ≤ 500ms） | **FAIL** |

结论：**L30 滚动冻结在 debug + swiftshader 软件渲染模拟器上未达标**（p90=200ms 尚可、p99=4950ms，GPU 分位 4950ms
表明是软件 GPU 停顿而非 UI 逻辑；已用真实 1000 行列表采集，非空库、非估算）。该读数为软件渲染口径，非硬件验收
信号（同底座 R1），达标判定需硬件 GPU / release 真机复测。原始 logcat：`build/perf_scroll_final.txt`。

> 口径补充：本节为**单次采集（run=1）**，未取平均、未做多次复测（多次复测成本高，留待硬件真机补）。
> 该测试会 **`clearAllTables()` 清空并重灌 app 真实持久库**，仅限**干净 debug 构建 + 专用测试模拟器/设备**运行；
> 代码已加防护（非 debuggable 构建直接断言失败），严禁用于日常使用中的设备。

### 10.4.1 真机硬件 GPU 复测（L30 滚动冻结，替换软件 GPU 读数）

> 设备：**HUAWEI ART-AL00x**（真机，真实硬件 GPU）/ Android **10** / **API 29** / debug 构建（`app-debug.apk`，
> 与设备套件一致，仅用于 gfxinfo 采集；release 端到端冒烟见 [release-smoke.md](release-smoke.md)）/ 采集时间 2026-12-26。
> 载体：`LibraryScrollPerfInstrumentedTest`（经 `FlowPageApplication.container` 向真实持久库写入 `PerformanceDataset`
> 1000 行 → 启动真实 `MainActivity` → UiAutomator 上滑 8 次 → `dumpsys gfxinfo <pkg>`），独立运行 3 次（各次 run=1），
> 不取平均。命令：`adb shell am instrument -w -r -e class com.dunodoge.flowpage.perf.LibraryScrollPerfInstrumentedTest
> com.dunodoge.flowpage.test/androidx.test.runner.AndroidJUnitRunner`（已 `pm install` app-debug + androidTest）。

| run# | Total frames | Janky frames | 50th | 90th | 95th | 99th | verdict（p99 ≤ 500ms） |
|---|---|---|---|---|---|---|---|
| 1 | 188 | 67（35.64%） | 13ms | 28ms | 34ms | **89ms** | ✅ PASS |
| 2 | 193 | 64（33.16%） | 11ms | 36ms | 44ms | **69ms** | ✅ PASS |
| 3 | 199 | 56（28.14%） | 11ms | 26ms | 34ms | **97ms** | ✅ PASS |

结论：**L30 滚动冻结在真机硬件 GPU 上达标**（p90 26–36ms、p99 69–97ms，均 ≤ 500ms；真实 1000 行列表、已知行 `B-0000`
可见、真实渲染 188–199 帧）。与软件 GPU 历史读数（p99 4950ms）相比为数量级改善，证实该历史未达标是 swiftshader 软件渲染停顿而非 UI 逻辑。
原始 logcat：`build/perf_scroll_hw.txt`、`build/b1_multi.txt`（PERF_SCROLL）。

### 10.5 connected 结果

- 主类 `connectedDebugAndroidTest`（class=`IntakeLibraryPerfInstrumentedTest`）→ Pixel_Tablet(AVD)-16
  **5 用例：5 通过 / 0 失败**（I17 预览、管理首屏、连续分页、保存去重、SQL 计划）。
- 滚动类 `connectedDebugAndroidTest`（class=`LibraryScrollPerfInstrumentedTest`）→ **1 用例：1 通过**
  （已知行 `B-0000` 可见、真实渲染 93 帧、采集有效；阈值 verdict=FAIL 已记入 §10.4）。
- 原始 logcat：`build/perf_logcat_final_main.txt`、`build/perf_scroll_final.txt`。

### 10.6 Debug 门禁真实结果

`./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleAndroidTest` → **BUILD SUCCESSFUL**；
单测 779 / 0 失败 / 0 错误 / 0 跳过（读 `app/build/test-results/testDebugUnitTest/*.xml`）；lint **0 errors, 18 warnings**。

### 10.7 I17/L30 证据落点

- 设备测试：`app/src/androidTest/java/com/dunodoge/flowpage/perf/IntakeLibraryPerfInstrumentedTest.kt`（I17/L30
  首屏/分页/保存/计划）、`LibraryScrollPerfInstrumentedTest.kt`（滚动冻结）
- 逐次 logcat：`build/perf_logcat_final_main.txt`（PERF_I17 / PERF_L30 / PERF_PLAN）、`build/perf_scroll_final.txt`（PERF_SCROLL）
- connected 结果 XML：`app/build/outputs/androidTest-results/connected/debug/`
---

## 11. §12.3 千块长文性能实测（本次真机 connected 运行）

> 环境同 §1：`Pixel Tablet`（emulator-5554）/ Android 16 / API 36 / **debug** / app-debug.apk sha256
> `ce0b99…0693`；数据层与 Compose 渲染仅本地，不依赖网络。
> 数据：`ReaderDataset` 单篇 1000 块（950 文字 + 40 图片 + 10 视频）。

### 11.1 R06 本地正文首屏（数据层代理，非像素首帧；阈值 ≤1s/次）

设备测试 `ReaderBlocksPerfInstrumentedTest.readerFirstScreenUnder1s`：`ReaderDataset` → 真实
`FLOWPAGE-SNAPSHOT` wire → 生产 `FileSnapshotParser` 解析 → 构建**全量 1000 块正文 + 首屏切片**（**数据层代理**，非像素首帧）。

| run# | parse(ms) | 正文/首屏构建(ms) | 块数 | 阈值(ms) | 结果 |
|---|---|---|---|---|---|
| warmup | 246 | 12 | 1000 | — | 预热 |
| 1 | 250 | 4 | 1000 | ≤1000 | ✅ 达标 |
| 2 | 204 | 3 | 1000 | ≤1000 | ✅ 达标 |
| 3 | 301 | 7 | 1000 | ≤1000 | ✅ 达标 |

结论：解析 204–301ms、正文构建 3–12ms，均 ≤1s → **R06 达标（数据层代理，非像素首帧；像素首帧未在此子项测量）**。
（口径：`parseMs`=解析整篇 1000 块；`bodyMs`=**全量 1000 块正文构建 + 首屏切片**耗时，非单块。）

### 11.2 R26 全块可达（block 999）

- 数据层（`allBlocksReachable`）：解析后 `blocks.size=1000`、键序 `blk-0000`…`blk-0999`、`blocks[999].blockKey=blk-0999` 可读；正文 18479 字符。
- UI 层（真实 `ReaderBlock` 渲染，**组件级 `createComposeRule`**，`ReaderScrollPerfInstrumentedTest`）：滚动到末块后 `onNodeWithText("Quote 0999").assertIsDisplayed()` 通过（`displayed=true`），且 gfxinfo 真实帧数 **27 > 0** → 1000 块全部可达（真实帧证据）。

### 11.3 R26 仅真实可见图片产生请求（**仓储级按需加载代理**）

`ReaderBlocksPerfInstrumentedTest.onlyVisibleImagesRequested`：生产 `CoilImageRepository` + 记录型 `ReaderImageLoader` +
`FakeSettingsRepository`，验证仓储级按需加载（仅订阅请求时加载、不预取、开关关闭 0 加载、无重复 URL）。**注意：此处的
“可见集”是测试驱动的视口窗口（块 [0,20) 再 [20,40)），属仓储级代理，并非真实 LazyColumn 视口。**

| 阶段 | 图片块总数 | 当前可见(已请求) | 窗外未请求 |
|---|---|---|---|
| 首屏（块[0,20)） | 40 | 1 | 39 |
| 滚入第 2 视口 | 40 | 2（仅新增 1） | 38 |
| 关闭「阅读时加载图片」 | 40 | 0（Hidden） | 40 |

结论：**仓储级按需加载代理达标**（仓储不预取 + 关闭开关 0 加载 + 无重复 URL）。**真实 Reader LazyColumn 视口请求计数
未采集**：在 `createComposeRule` 内以可见性驱动请求计数的测试因连续 image/settings flow + 可见性重排无法达到 Compose
idle（`ComposeNotIdleException`）而不可行，故留待真机 instrumented/硬件 harness 补测；本文件**不声称**“真实视口
never off-viewport”。

### 11.4 R26 滚动冻结 ≤500ms —— **未达标（debug + swiftshader 软件 GPU）**

真实 `ReaderBlock` LazyColumn + 真实 fling 滑动 + `dumpsys gfxinfo`（`ReaderScrollPerfInstrumentedTest`，单次 run=1）：

| 指标 | 读数 |
|---|---|
| Total frames rendered | 27 |
| Janky frames | 27（100.00%） |
| 50th / 90th / 95th / 99th percentile | 500 / 2350 / 2450 / **3450 ms** |
| GPU 90/95/99th | 4950 / 4950 / 4950 ms（swiftshader） |
| verdict（p99 ≤ 500ms） | **FAIL** |

结论：滚动冻结在 debug + 软件 GPU 模拟器上 **未达标**（p90=2350ms、p99=3450ms、GPU 分位 4950ms 表明软件渲染停顿）；
真实 1000 块渲染采集、非空库、非估算；需硬件 GPU / release 真机复测。原始 logcat：`build/perf_reader_scroll2.txt`。

> 口径：本节为**组件级**（`createComposeRule` 托管真实 `ReaderBlock` 的 LazyColumn，非完整 app ReaderScreen）且
> **单次 run=1**，未取平均、未多次复测。

### 11.4.1 真机硬件 GPU 复测（R26 滚动冻结，替换软件 GPU 读数）

> 环境同上节（HUAWEI ART-AL00x / Android10 / API29 / 真实 GPU / 2026-12-26）。载体 `ReaderScrollPerfInstrumentedTest`
> （**component-level** `createComposeRule` 托管真实 `ReaderBlock` LazyColumn，**单次 run=1**，8 次 `swipeUp`）。
> 命令：`-e class com.dunodoge.flowpage.perf.ReaderScrollPerfInstrumentedTest`，独立运行 4 次（各次 run=1）。

| run# | Total frames | Janky frames | 50th | 90th | 95th | 99th | verdict（p99 ≤ 500ms） |
|---|---|---|---|---|---|---|---|
| 1 | 26 | 16（61.54%） | 150ms | 550ms | 800ms | **1000ms** | ❌ FAIL |
| 2 | 26 | 16（61.54%） | 150ms | 600ms | 850ms | **1000ms** | ❌ FAIL |
| 3 | 26 | 17（65.38%） | 150ms | 600ms | 850ms | **1050ms** | ❌ FAIL |
| 4 | 26 | 16（61.54%） | 150ms | 600ms | 850ms | **1000ms** | ❌ FAIL |

结论：**R26 滚动冻结在真机硬件 GPU 上仍不达标**（p90 550–600ms、p99 1000–1050ms > 500ms），但较软件 GPU 历史读数
（p95 2450ms / p99 3450ms）大幅改善（约 2.4–3.5×）。口径局限：component-level（非完整 app ReaderScreen）、**每次仅 26 帧**
（8 次 `swipeUp` 每次约 3 帧）的小样本，p50=150ms 表明首次组合新块的组合/布局开销是主要成本，非 GPU 停顿。是否需进一步优化
（预组合/块缓存/更平滑的滚动落地）为后续性能项；本文件如实记录 FAIL，不声称达标。原始 logcat：`build/perf_r26_hw.txt`、`build/b1_multi.txt`（PERF_R26）。

### 11.5 门禁 / connected 真实结果

- Debug 门禁 `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleAndroidTest` → **BUILD SUCCESSFUL**；单测 779/0/0/0；lint **0 errors, 18 warnings**。
- connected：`ReaderBlocksPerfInstrumentedTest` **4/4 通过**；`ReaderScrollPerfInstrumentedTest` **1/1 通过**（采集有效，滚动 verdict=FAIL 记入 §11.4）。
- 原始 logcat：`build/perf_reader_data.txt`（PERF_R06/PERF_R26）、`build/perf_reader_scroll2.txt`（PERF_R26）。
---

## 12. §12.4 千条导入导出/往返性能实测（本次真机 connected 运行，矩阵 T29）

> 环境同 §1：`Pixel Tablet`（emulator-5554）/ Android 16 / API 36 / **debug** / app-debug.apk sha256
> `ce0b99…0693`；纯本地解析/导出，不依赖网络。
> 数据：`TransferDataset` 1000 书签 + 25 文件夹（5 根 + 20 子）+ 30 标签 + 每书签 2 标签；HTML/JSON 由生产导出器渲染。
> 设备测试 `com.dunodoge.flowpage.perf.TransferPerfInstrumentedTest`（真实 `HtmlBookmarkParser` / `JsonBookmarkParser` /
> `ImportPreviewBuilder` / `HtmlExportWriter` / `JsonExportWriter`），逐次 `System.nanoTime`，不取平均。

### 12.1 T29 导入预览（解析 + 预览构建，计时含 `ImportPreviewBuilder.build`，阈值 ≤3s/次）

计时区间为 **`parse` + `ImportPreviewBuilder.build` 之和**（真实预览含分类构建，非仅解析）。

| run# | HTML(ms) | JSON(ms) | 阈值(ms) | 结果 |
|---|---|---|---|---|
| 1 | 507 | 331 | ≤3000 | ✅ 达标 |
| 2 | 411 | 383 | ≤3000 | ✅ 达标 |
| 3 | 312 | 313 | ≤3000 | ✅ 达标 |

计数一致：HTML bookmarks=1000 / folders=25；JSON bookmarks=1000 / folders=25 / tags=30；`ImportPreview`
total=1000 / new=1000 / folderCount=25（JSON tagCount=30）→ **导入预览（解析+构建）达标**。

### 12.2 T29 导出（HTML/JSON，阈值 ≤5s/次）

| run# | HTML(ms) | JSON(ms) | 阈值(ms) | 结果 |
|---|---|---|---|---|
| 1 | 32 | 971 | ≤5000 | ✅ 达标 |
| 2 | 52 | 600 | ≤5000 | ✅ 达标 |
| 3 | 35 | 679 | ≤5000 | ✅ 达标 |

HTML 输出 89380 字节 → **导出达标**。

### 12.3 T29 全关系往返一致（稳定性 diff=0 + 源保真直接对照）

- **稳定性**：dataset → JSON → 解析(p1) → 再导出 → 再解析(p2)：bookmarks **1000→1000**、folders **25→25**、
  tags **30**；p1↔p2 的 URL 集合 / 文件夹父子层级 / 每书签标签关联全等、无重复 URL → **稳定 diff=0**。
- **对源保真（直接对照，不止 p1↔p2 稳定）**：p1 的文件夹层级直接等于 `TransferDataset.folderSpecs()`
  （id→parentId）；p1 每书签标签关联直接等于 `bookmarkSpecs().url ↔ linkSpecs()→tagSpecs().name` 集合；
  p2 显式断言 bookmarks=1000 / folders=25 / tags=30；HTML 同样 URL 集合与层级往返一致。叠加 §12.1 JVM
  `TransferDatasetTest`（生成器保真）联合保证 → **往返一致达标**。

### 12.4 T29 内存/文件故障注入（不静默截断）

- JSON 截断（`FaultInjection.truncate(json, 0.4)`）→ `JsonBookmarkParser` 返回 `Rejected(STRUCTURE_INVALID)`
  （**零部分导入**，不静默截断）。
- 垃圾 JSON → `Rejected`。
- `FaultInjection.failingSafTarget().write(...)` → `AppResult.Failure`（**无提交写入**；SAF 原子目标不落盘）。
- `FaultInjection.faultySource(TransferDataset, TRANSPORT_FAILURE)` 导出 → 显式抛错（**无静默成功/部分导出**）。

→ **故障时零写入或明确失败，不静默截断**。备注：HTML 解析基于 Jsoup 宽松，严格截断拒绝以 JSON 严格路径取证；
HTML 截断的部分解析属解析器已知宽松特性，导入提交按解析结果（不在此声称 HTML 严格拒绝截断）。

### 12.5 门禁 / connected 真实结果

- Debug 门禁 `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleAndroidTest` → **BUILD SUCCESSFUL**；单测 779/0/0/0；lint **0 errors, 18 warnings**。
- connected：`TransferPerfInstrumentedTest` **4/4 通过**（导入预览 / 导出 / 往返 / 故障注入）。
- 原始 logcat：`build/perf_transfer_t13.txt`（PERF_T29）。