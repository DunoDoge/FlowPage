# 验证记录：reader 7.2 — ReaderRepository、每篇 ReadingPosition 防抖保存与位置回落链

> 平台范围：仅 Android 独立应用。开发分支 `android/a/reader-repo`（自 `android/foundation-integration` HEAD `6f0c669` 切出），已 FF 合并入 `android/foundation-integration`。矩阵：**R05、R08、R09、R10、R11**。无新 schema（3.2 已加锚点列，本任务补 mapper 往返）、无 ReaderScreen UI（7.4/7.6）。
>
> 说明：成员A 会话在实现完成后停滞（last-activity 20+ 分钟无产出），按交接策略由 Lead 接手收敛（复核代码、修复成员B 评审的 Major/Minor、补测试、跑门禁、写本记录）。

## 提交（`android/a/reader-repo`）
- `ad689c1` fix(reader): 补全 ReadingPosition 锚点往返映射并新增带锚点本地保存
- `54d756e` feat(reader): 新增 SnapshotWireWriter 结构化快照写入（7.1 遗留前置）
- `3b8aaf3` feat(reader): 新增 ReadingPositionResolver blockKey→ordinal→start 回落链（R09）
- `914d8bd` feat(reader): 新增 ReaderRepository 与每篇防抖保存并接线 DI（R05/R08）
- `a33e8cf` test(reader): 补 7.2 结构化写入/位置回落/仓库/防抖单测与 Room 往返设备用例
- `1593795` docs(reader): 快照解析器 KDoc 反映结构化写入路径（评审 m1）

## 实现要点（矩阵证据）
- **R08 全锚点本机往返**：`EntityMappers.ReadingPositionEntity.toModel()/toEntity()` 补齐 `snapshotHash/blockKey/blockOrdinal/textOffset` 双向映射（此前 3.2 加了列但 mapper 丢弃，位置永远无法精确恢复）；`ReadingPositionRepository.savePosition(ReadingPosition)` 以 `toEntity()` 全字段 upsert，`isUsable` 判定「blockKey 非空 或 locatorValue 非空白」——带锚点但 locatorValue 为空的行不再被误判为空。位置按 `BookmarkId`（Room 主键）隔离。
- **R08 每篇防抖**：`core/reader/ReadingPositionRecorder` per-bookmark 取消旧 `Job`、`delay(debounce)` 后只落最终值，`flush()` 立即落挂起最新位置（onStop/退出用）。单测证明「多次 record 只落一次 + flush 立即」。
- **R09 回落链**：`core/reader/ReadingPositionResolver.resolve(position, document): ResolvedPosition`（Exact/Fallback/Start + `adjusted` 提示信号）。规则：无位置→Start(非adjusted)；仅文字块参与（媒体块不作锚点）；**先按 blockKey 找锚点**——同快照命中→Exact(clamp)，命中但异快照→Fallback(同 blockKey, clamp, CONTENT_CHANGED)；blockKey 缺失/命中媒体块→按 blockOrdinal 在文字块列表 clamp（越界取最后文字块）→Fallback；无文字块→Start(adjusted=有位置)。这是评审 Major M1 修复后的形态（原文异文直接跳 ordinal，不符 D15「快照更新后优先同 blockKey」）。
- **R05 对象消失 + generation 取消旧内容**：`core/reader/DefaultReaderRepository.observeReader` = `combine(bookmark 存在性, 快照 meta 状态).flatMapLatest{ 每次递增 per-bookmark generation 后 resolve }`；书签 null/软删→`Gone`；meta ABSENT/MISSING→`NoSnapshot(OPEN_ORIGINAL)`；CORRUPT→`Unavailable(CORRUPT)`；AVAILABLE→open+parse：成功→`Content(document, rawStoredPosition)`，缺失→`NoSnapshot`，损坏→`Unavailable(CORRUPT)`，未来版本→`Unavailable(UNSUPPORTED_SCHEMA)`。`flatMapLatest` 保证旧解析被取消不覆盖新状态；单测 `obsoleteParseDoesNotSurfaceAfterNewerState` 证明挂起中的旧 AVAILABLE 解析在上游切到 CORRUPT 后被取消、绝不冒发 Content。
- **R10 位置不入同步**：`DefaultReaderRepository.savePosition` 仅委派本地 `PositionWriter`，仓库无 outbox/网络依赖；设备用例 `savingPositionWritesNoOutboxAndNoRemotePayload` 断言保存后 outbox 行数为 0。
- **R11 本地优先 / 零远端快照请求**：仓库构造无任何远端端口，`retrySnapshot` 仅本地 re-open+re-parse（远端获取/ExtractionProvider 属 7.3），**不自行开启快照同步**、不改变远端版本；本地已有快照优先。
- **7.1 遗留前置（结构化快照写入）**：`core/reader/SnapshotWireWriter.write(bookmarkId, title, plainText)` 生成 `FLOWPAGE-SNAPSHOT` wire（format 头 + schemaVersion + 稳定 snapshotId=`snap:SHA-256(正文)` + bookmarkId + title + 按空行切分的 paragraph 块 `p1..pN`，复用 `SnapshotCodec.FORMAT_MARKER` 作单源）。`DefaultCaptureUseCase.captureArticle` 改用它写 content（`bodyText` 仍传 `plainText` 供正文索引），保留空正文/URL identity/标题替换守卫。设备用例证明写出的快照能被 `FileSnapshotParser` 读回为保序 `paragraph` 块；JVM 单测证明 `SnapshotCodec.parse` 可解析回等价段落。
- **DI 接线**：`LocalDataModule.create` 装配 `FileSnapshotParser(filesDir)`（rootDir 必须==filesDir，与 `RoomSnapshotStore` 相对路径 `snapshots/<id>.txt` 同根）+ `DefaultReaderRepository`（Room `BookmarkDao`/`ArticleSnapshotMetaDao` 经窄适配器、`ReadingPositionRepository`）；暴露 `readerRepository`，`AppContainer` 再暴露给 UI。core/reader 无 DAO 泄漏。

## 门禁真实结果
| 命令 | 结果 |
|---|---|
| `:app:testDebugUnitTest` | **565 tests / 0 failures / 0 errors / 0 skipped**（基线 533，+32；新增类：ReadingPositionResolverTest 11、SnapshotWireWriterTest 5、DefaultReaderRepositoryTest 12、ReadingPositionRecorderTest 3；DefaultCaptureUseCaseTest 15 含结构化写入断言） |
| `:app:lintDebug` | **0 errors / 18 warnings**（与基线一致，无新增 error） |
| `:app:assembleDebug` / `:app:assembleAndroidTest` | **BUILD SUCCESSFUL** |
| 定向 `connectedDebugAndroidTest`（`ReadingPositionRoundTripInstrumentedTest`，Pixel_Tablet API36） | **4 tests / 0 failures / 0 errors**（结构化快照往返、两篇全锚点独立、Content→Gone、R10 零 outbox） |
| 冷启动 | `com.dunodoge.flowpage/.app.MainActivity` topResumed，无崩溃；截图 `android/build/verify/reader-7.2/home.png` |

## 评审记录（成员B 两轴 Standards+Spec）
首轮结论 **NEEDS_CHANGES：0 Blocker / 1 Major / 6 Minor**，处置如下：
- **M1（Major，R09/D15）已修**：`ReadingPositionResolver` 改为无条件先按 blockKey 找锚点，命中但异快照→`Fallback(同 blockKey, clamp)`，未命中再 ordinal；补单测 `changedSnapshotPrefersSurvivingBlockKeyOverOrdinal`（ordinal 指向 p1、blockKey 指向 p3，断言命中 p3）。
- **m1（Minor）已修**：`SnapshotParser` KDoc 原称 capture 写 plainText，更新为经 `SnapshotWireWriter` 结构化写入（`1593795`）。
- **m2–m6 记录为已知/设计取舍**（见遗留）。

## 已知限制 / 遗留
- **m2** `ReaderState.Loading` 数据层不发射：仓库首帧即产出 Gone/NoSnapshot/Unavailable/Content；`Loading` 由后续 ReaderScreen（7.4/7.6）按加载态使用。
- **m3** `generations`（每读过的 bookmark 一个 `AtomicLong`）常驻不回收：占用极小，后续可加 LRU/清理。
- **m4** `ReadingPositionRecorder` 已实现并单测，但尚未被 UI 接线（滚动停止/onStop 保存接入属 7.4/7.6）。
- **m5** 快照 wire 的 `title` 取 `article.title`（文档标题），书签 DB 的 title 经 fallback 过滤替换——两者语义不同（文档标题 vs 书签标题），非缺陷，注释已说明。
- **m6** `SnapshotMetaStatus`（reader 窄端口）与 `SnapshotStatus`（Room 领域）语义相近，为分层解耦所需，由 Room 适配映射，非重复。
- 远端快照获取 = 7.3（ExtractionProvider）；ReaderScreen 块渲染 = 7.4；阅读设置/位置恢复 UI = 7.6；图片/视频 = §8。本任务未接入任何 UI 入口，不显示占位。