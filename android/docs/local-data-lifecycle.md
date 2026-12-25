# 本地数据生命周期（快照 / 阅读位置 / 缓存 / 彻底删除）（Android 独立应用）

> 状态：W4 快照、位置与清理（tasks 8.1–8.4）交付物。
> 平台范围：仅 Android 独立应用（Kotlin / Room / DataStore / Gradle / JUnit4）。
> 事实源：`core/files`（私有文件快照）、`core/library`（阅读位置、生命周期维护、装配）、`feature/settings`（设置与快照状态 UI）。契约 `core/model`、`core/contracts` 只消费、不改。

本文记录正文快照的私有文件读写/对账、每书签本机阅读位置、缓存清理保护边界、彻底删除的补偿，以及 8.4 故障矩阵的可重复证据。配合 [database-migrations.md](database-migrations.md)、[local-data-write.md](local-data-write.md)。

## 1. 正文快照（core/files，D09 / 8.1）

`RoomSnapshotStore` 实现 `core/contracts.SnapshotStore`，文件布局：
`<filesDir>/snapshots/<bookmarkId>.txt`，临时文件 `<filesDir>/snapshots/<id>.tmp-<uuid>`。数据库 `article_snapshot_meta` 只存元数据（相对路径、格式版本、contentHash、字节数、状态、错误类别）。本任务未新增表，schema 仍为 **v1**（仅新增 DAO 查询）。

写入顺序（不做伪原子声明）：
1. 同目录临时文件写入 → `flush` + `fd.sync()`；
2. 完整性校验：回读并与输入逐字节比较（长度 + SHA-256）；
3. 原子重命名覆盖目标文件；
4. 提交元数据行（`status=AVAILABLE`）。
任一步失败只返回失败并清理临时文件，**不触碰书签元数据**（写路径只操作快照表与文件）。

读取 `open`：按 `article_snapshot_meta.status` 分派；`AVAILABLE` 时再核对文件存在性 + 字节数 + SHA-256：
- 文件缺失 → 降级 `SNAPSHOT_MISSING`（并把状态置 MISSING）；
- 内容不符 → 降级 `SNAPSHOT_CORRUPT`（并把状态置 CORRUPT）；
- 均**只标记可重新获取，绝不删除书签**。

对账：`reconcileOrphans()` / `removeOrphanFiles()` 删除「无对应已提交元数据行」的快照文件与残留 `*.tmp-*` 临时文件；有元数据的文件一律保留。

## 2. 每书签阅读位置（core/library，8.2）

`ReadingPositionRepository` 读写 `reading_positions`（每书签一条，LOCAL-ONLY，永不进入同步/导出/诊断）：
- `save(bookmarkId, locatorType, locatorValue)`；`observe`/`get`。
- 空/无效 `locatorValue` 的 `get` 返回 null，调用方回落到文章可读起点。

彻底删除书签时，`reading_positions` 行随外键 `ON DELETE CASCADE` 删除，无残留。

## 3. 缓存清理保护边界（8.2）

`LocalDataMaintenance.clearCache()` 按 allowlist 清理可重建缓存与临时文件，并返回移除数量。现行 §11.3 起只清理 `cacheDir/reader_images` 下的可重建阅读图片、`cacheDir` 直属的 `flowpage-export-*` 导出临时文件，以及快照目录内文件名含 `.tmp-` 或以 `.tmp` 结尾的临时文件；正式快照 `<id>.txt`（含无元数据的孤儿 `.txt`）一律保留，孤儿正式快照清理由 `reconcileOrphans()` 负责。明确保留收藏、标签与关系、快照正文与元数据、阅读位置、设备设置、outbox 与墓碑不变：

| 数据类别 | 清缓存后 |
|---|---|
| 收藏（bookmarks/folders/tags/relations） | 保留 |
| 设备设置（Preferences DataStore） | 保留（维护逻辑完全不触碰 DataStore） |
| 已提交正文快照（文件 + 元数据） | 保留 |
| 阅读位置（reading_positions） | 保留 |
| 墓碑（tombstones） | 保留 |

## 4. 彻底删除与补偿（8.2 / 7.4 协同）

`LibraryWriteCoordinator.purgeBookmark`（本任务注入 `SnapshotStore`）在同一事务写 Tombstone + PurgeJournal(PENDING) + 删除书签（关联/快照元数据/位置经外键级联清理）；**提交后**在事务外删除快照文件，成功再标记 journal `DONE`。
- 若在「事务提交」与「删文件」之间进程中断，journal 保留 `PENDING`；`LocalDataMaintenance.reconcilePurgeJournal()` 在下次前台/启动补偿：删除残留文件 → 标记 `DONE`。
- `purgeExpired(now)` 同理对到期软删行批量彻底删除并清理文件。
- 墓碑长期保留，缓存清理/维护路径不删墓碑。

## 5. 设置与快照状态 UI（feature/settings，8.3）

`SettingsRoute/ViewModel/Screen`：
- 显示/排序/阅读设置经 `SettingsRepository` 单写者持久化（沿用既有实现）。
- 新增「快照问题」分区：列出状态为 MISSING/CORRUPT 的书签（标题/URL + 「缺失/损坏」），提供「重新检查快照」入口（`recheckSnapshot` 重新打开快照并刷新状态；实际正文重抓属后续阅读/网络能力，本次不扩展）。
- 缓存清理已迁至「本地数据管理（清缓存 / 清空全部）」数据控制页（§11.7，单一入口），清缓存仅删 allowlist 可重建图片与临时文件、保留用户数据（见第 3 节）。
- `FeatureDependencies.localData` 可选：为 null（纯 UI/内存测试）时隐藏快照/维护入口。

## 6. 故障矩阵（8.4）

| 故障 | 期望行为 | 覆盖测试 |
|---|---|---|
| 快照文件损坏 | `open` 返回 `SNAPSHOT_CORRUPT` 并把状态降级 CORRUPT，不删书签 | `SnapshotStoreInstrumentedTest.corruptedFileIsSNAPSHOT_CORRUPTAndDowngradesStatus` |
| 快照文件缺失 | `open` 返回 `SNAPSHOT_MISSING` 并标记 MISSING | `SnapshotStoreInstrumentedTest.missingSnapshotIsSNAPSHOT_MISSING` |
| 文件孤儿（无元数据） | `reconcileOrphans` 删除孤儿与 `*.tmp-*`，保留有元数据的文件 | `SnapshotStoreInstrumentedTest.reconcileRemovesOrphansKeepsReferenced` |
| 数据库缺引用（书签在、快照缺失） | 快照缺失只标记可重新获取，书签仍可见；写快照不改书签 | `SnapshotStoreInstrumentedTest.writeDoesNotTouchBookmarkMetadata` / `.missingSnapshotIsSNAPSHOT_MISSING` |
| 缓存清理 | 只删 allowlist 可重建图片与临时文件，保留收藏/关系/快照正文/设置/位置/outbox/墓碑 | `LocalDataMaintenanceInstrumentedTest.clearCacheRemovesOnlyMediaAndTempPreservingUserData` |
| 彻底删除 | 删除书签+元数据+位置+快照文件，写墓碑与 journal(DONE) | `LocalDataMaintenanceInstrumentedTest.purgeDeletesSnapshotFilePositionAndMetaWithJournalDone` |
| 中断后补偿 | journal(PENDING) 经 `reconcilePurgeJournal` 删残留文件并置 DONE | `LocalDataMaintenanceInstrumentedTest.purgeJournalCompensationCleansLeftoverFile` |
| 阅读位置 | 有效位置持久化可读；无效/空白回可读起点 | `LocalDataMaintenanceInstrumentedTest.readingPositionPersistsAndInvalidFallsBack` |
| 哈希稳定 | 同内容同哈希、异内容异哈希 | `Sha256Test`（JVM） |
| 设置 UI | 快照问题列表 + 重新检查快照 + 清缓存确认可达 | `SettingsScreenTest`（Compose） |

## 7. 门禁命令（`android/`）

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug :app:assembleAndroidTest
./gradlew :app:connectedDebugAndroidTest   # 有设备/模拟器时执行设备故障矩阵
```