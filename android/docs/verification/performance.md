# 千条/千块性能验收：数据集、故障注入与外部测量方案（§12.1）

> 状态：§12.1 交付骨架（成员A 实现，成员B 验收）。本文件固定**四组性能数据集**、**故障注入 helper** 与
> **release-like 外部测量方案**，并给出逐次结果表模板与 I17 / L30 / R26 / T29 的证据落点。
> 平台范围：仅 Android 独立应用（Kotlin / Jetpack Compose / Room + KSP / OkHttp / Gradle / JUnit4）。
> 口径声明：**逐次记录、逐次判定；未运行 = 未验收；禁用平均值、估算或“最快一次”替代实测**。
> 在 12.2–12.4 于 B-02 基准设备实跑并把逐次数字填入 §5 之前，本文件所有设备性能行如实为“未运行”，不声明达标。

---

## 1. 环境（B-02 基准设备实跑时逐项填写）

| 项 | 值 |
|---|---|
| 设备型号 | 未运行（待填：B-02 基准设备型号，如 `Pixel 8`） |
| Android 版本 / API | 未运行（如 `Android 15 / API 35`） |
| 屏幕分辨率 / 密度 / ABI | 未运行（如 `1080x2400 / 420dpi / arm64-v8a`） |
| 构建类型 | release-like（`./gradlew :app:assembleRelease`）；若退化为 debug 必须显式注明读数偏保守 |
| 构建哈希（APK sha256） | 未运行（由 `perf_release_measure.sh` 写入 `environment.txt` 后回填） |
| 网络条件 | 未运行（离线 / 受控本地服务 / 飞行模式；按场景填写） |
| 电量 / 温度 / 后台清理 | 未运行（实跑前记录，避免省电与热降频干扰） |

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
| I17 收笺 1000 项预览 | 1 | ≤ 2s | 未运行 | 未验收 | — |
| I17 收笺 1000 项预览 | 2 | ≤ 2s | 未运行 | 未验收 | — |
| I17 结果计数求和 | 1 | = 1000 | 未运行 | 未验收 | — |
| L30 列表筛选/排序/搜索首屏 | 1 | ≤ 1s | 未运行 | 未验收 | — |
| L30 列表滚动冻结 | 1 | ≤ 500ms | 未运行 | 未验收 | — |
| R26 正文 1000 块首屏 | 1 | ≤ 1s | 未运行 | 未验收 | — |
| R26 正文滚动冻结 | 1 | ≤ 500ms | 未运行 | 未验收 | — |
| R26 仅可见图片产生请求 | 1 | 计数 | 未运行 | 未验收 | — |
| T29 1000 条导入预览 | 1 | ≤ 3s | 未运行 | 未验收 | — |
| T29 HTML 导出 | 1 | ≤ 5s | 未运行 | 未验收 | — |
| T29 JSON 导出 | 1 | ≤ 5s | 未运行 | 未验收 | — |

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
| I17 | 1000 项预览 ≤ 2s；新增+已存在+无效+失败 = 1000 | intake-batch-1000 | 设备计时 + 计数求和 | §5 I17 行 / 12.2 收笺预览设备套件日志（INTAKE-PERF） | 未验收 |
| L30 | 1000 条筛选/排序/搜索首屏 ≤ 1s；滚动冻结 ≤ 500ms | library-management-1000 | 设备计时 + framestats | §5 L30 行 / `framestats.txt` | 未验收 |
| R26 | 1000 文字块及混合媒体首屏 ≤ 1s；冻结 ≤ 500ms | reader-blocks-1000 | 设备计时 + 网络计数 | §5 R26 行 / `*.perfetto-trace` | 未验收 |
| T29 | 1000 条导入预览 ≤ 3s；HTML/JSON 导出 ≤ 5s；关系与回退计数守恒 | transfer-bookmarks-1000 | 设备计时 + 往返 diff | §5 T29 行 / `transfer_perf_note.txt` | 未验收 |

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
- **未运行项**：§1 环境、§5 全部设备性能行、§7 全部矩阵行当前均为“未运行 → 未验收”，待 12.2–12.4 于
  B-02 基准设备实跑后逐行回填；**不以平均值或估算替代**。
- **平台中立**：本文与全部实现仅涉及 Android 技术栈。