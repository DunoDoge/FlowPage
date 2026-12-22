# 验证记录：collection 6.3 删除组 / 回收站 / 恢复

> 平台范围：仅 Android 独立应用。分支 `android/a/deletion-group`（基于 `android/foundation-integration` HEAD `5641061` 切出），**未合并回 integration**，待 Lead 评审/设备复验。

## 规格修订（先行）
- `openspec/changes/android-collection-reader/design.md` D11：显式标注 foundation **B-06「删文件夹→成员上移根级」由 D11 取代**；写入 deletionGroup 语义（删整子树 + 成员进回收站 30 天、整组/单条恢复、恢复保留标签/星标/归档/已读、回收期释放名槽、恢复同名冲突显式处理、彻底删除写墓碑、同步先传墓碑再删远端、PurgeJournal 崩溃安全）。依据 `android/docs/decisions/b-06-vs-d11-deletion-semantics.md`。
- `openspec/.../specs/android-library-management/spec.md`「文件夹删除与恢复保留子树关系」：补齐 B-06 作废声明与整组恢复/单条恢复/同名冲突/彻底删除墓碑四个场景。

## 提交
- `4b7e244` docs(openSpec): 6.3 删除组 D11 取代 B-06，写入子树回收/单条整组恢复/冲突/墓碑语义
- `8b8ffc6` feat(library): 删除组 schema v5——folders 增 deletionGroupId/deletedDirectly 与组索引
- `f3ac4da` feat(library): deletionGroup 删除子树/整组单条恢复/墓碑清理与 PurgeJournal（D11）
- `e31d4fd` test(library): 删除组纯规则/契约/真实Room设备用例与 v5 迁移/模式断言
- `97e88eb` fix(library): 删除组/恢复多实体 outbox 用每实体子键，防 (operationId,connectionId) 主键冲突

## 实现要点
- **schema v5（显式 Migration + 导出 schema 5.json + MigrationTestHelper）**：`folders` 新增 `deletionGroupId TEXT`、`deletedDirectly INTEGER NOT NULL DEFAULT 0`；两表各加 `deletionGroupId` 索引。`MIGRATION_4_5` 纯增量、无 destructive fallback；`FLOWPAGE_DATABASE_VERSION = 5`；`Folder`/`FolderEntity`/映射同步扩展（默认值保持构造兼容）。
- **删除整子树（L18）**：`LibraryWriteCoordinator.deleteFolderTree` 单事务收集活子树（`DeletionGroupRules.liveSubtree`，含环保护），把后代文件夹 + 成员书签打上同一 `deletionGroupId`、`purgeAfter = now + 30d`；成员保留 `folderId`（回收站内仍挂原文件夹，不再上移根级）；文件夹软删时把 `nameKey` 改写为回收态占位键以释放同父唯一名槽。返回 `DeletePreview`（组 id、子树、成员、计数）。`softDeleteFolder` 委托同一路径（B-06 → D11）。
- **单条/整组恢复（L18/L24）**：`restoreDeletionGroup(RestoreCommand)`；`bookmarkIds` 空=整组，否则单条/多选；单条时用 `DeletionGroupRules.necessaryAncestorIds` 只恢复可见所必需的同组回收态祖先，其余成员留回收站。恢复只清删除列（`restoreDeletionState`），不动标签/星标/归档/已读 → 天然保留。
- **同名冲突显式处理（L18）**：恢复前按「原名 + 生效父级」用 `DeletionGroupRules.liveSiblingConflict` 检查活同父重名；命中则返回 `RestoreConflict(FOLDER_NAME_CONFLICT)` 且**本次零变更**（`restoreFolder` 返回 `FOLDER_NAME_CONFLICT`），由调用方改名后重试或取消——绝不静默改归属到根级。父级失效（非冲突）时回落根级（继承 B-06 安全边界）。
- **彻底删除 / 清空回收站（L25）**：`purgeDeletionGroup(groupId)`、`emptyTrash()` 逐实体写 **tombstone + PurgeJournal(PENDING) + 删行**于同一事务，事务后 PurgeJournal 补偿快照文件并标 DONE（幂等，崩溃后 `reconcilePurgeJournal` 重放）。`purgeExpired` 保留按 30 天边界清理（墓碑 + 日志）。
- **同步先传墓碑再删远端**：沿用既有 `WebDavSyncRoundExecutor.tombstonePhase`（固定顺序：先墓碑、再下载/上传）；删除组不产生 echo outbox，墓碑是“不复活”唯一保障。
- **契约（最小必要）**：`RoomLibraryRepository` 暴露 `deleteFolderTree/restoreDeletionGroup/purgeDeletionGroup/emptyTrash`（concrete，和 5.x/6.1 一致只挂生产仓库，不改冻结基类）；`CollectionRepository` 增 `purgeDeletionGroup`/`emptyTrash` 两方法（additive），同步更新 `FakeCollectionRepository`。`OperationKind` 未新增枚举（复用 `PURGE_BOOKMARK` 品类），冻结枚举基线不变。

## 门禁真实结果（逐命令）
| 命令 | 结果 |
|---|---|
| `./gradlew :app:testDebugUnitTest` | **BUILD SUCCESSFUL**；**487 tests / 0 failures / 0 errors / 0 skipped**（较 6.2 的 474 新增 13：`DeletionGroupRulesTest` 7 + `DeletionGroupContractTest` 6） |
| `./gradlew :app:lintDebug` | **0 errors / 18 warnings**（与基线一致） |
| `./gradlew :app:assembleDebug` | **BUILD SUCCESSFUL** |
| `./gradlew :app:assembleAndroidTest` | **BUILD SUCCESSFUL**（设备/迁移套件编译通过） |
| 合并门禁 `testDebugUnitTest lintDebug assembleDebug assembleAndroidTest` | **BUILD SUCCESSFUL in 1m58s** |

## 能力矩阵
| ID | 证据 |
|---|---|
| L18 文件夹子树和成员一起回收；单条/整组恢复；祖先链、冲突显式处理 | `DeletionGroupRulesTest`（子树/必要祖先/冲突/freed nameKey）、`DeletionGroupContractTest`（整组回收/单条恢复/冲突零变更/状态保留）、`DeletionGroupInstrumentedTest`（真实 Room：组回收、单条恢复、冲突、状态保留）、`LibraryRepositoryInstrumentedTest.deleteFolderTreeRecyclesSubtreeAndMembersIntoOneGroup` |
| L24 回收站 30 天恢复文件夹/标签/星标/归档/已读；到期前不物理删除；关系仍有效才恢复 | `DeletionGroupInstrumentedTest.expiredDeletionGroupIsPurgedWithTombstones`（边界前 0、边界后清理）、`restorePreservesTagsStarArchiveAndReadState`、`deleteFolderTreeGroupsSubtreeMembersWith30DayRetention` |
| L25 彻底删除/清空回收站明确不可恢复和数量；确认走墓碑/PurgeJournal | `DeletionGroupInstrumentedTest.purgeDeletionGroupWritesTombstonesAndCompletedJournal` / `emptyTrashPurgesEveryTrashedRow` / `interruptedPurgeJournalIsReconciledOnRestart`、`DeletionGroupContractTest.purgeDeletionGroup.../emptyTrash...` |

## 设备复验
- 本机 `adb devices` 无已连接设备/模拟器，未在本地执行 `connectedDebugAndroidTest`；设备套件（`DeletionGroupInstrumentedTest` + 迁移/模式 + 既有库套件）已随 `assembleAndroidTest` 编译通过，**真机/模拟器执行待 Lead 复验**（不伪造设备结果）。

## 契约/schema 影响面
- 版本：4 → 5（`MIGRATION_4_5`：folders 两列 + 两表组索引；无 destructive）。
- 模型：`Folder`/`FolderEntity` 增 2 字段（默认值，源兼容）；`Bookmark`/`BookmarkEntity` 早已有同名 2 列（v2），本次仅补组索引。
- 契约：`CollectionRepository` +2 方法（additive）；`OperationKind`/`AppErrorCode` 未变。
- fixtures：`DeletionGroupRulesTest`/`DeletionGroupContractTest` 内联确定性数据；迁移用 `helper.createDatabase(…,4)` 真实旧库升级断言。
## 修复记录（真机 34/35 → 35/35）
- 现象：真机 `LibraryRepositoryInstrumentedTest.deleteFolderTreeRecyclesSubtreeAndMembersIntoOneGroup` 失败——成员 `bookmark.deletedAt`/`folderId` 正确但 `deletionGroupId` 读回 `null`（preview 为 `id-6`）。
- 根因：**不是写路径未落库**。`BookmarkDao.updateDeletionState` 的同一 UPDATE 已写 `deletionGroupId`（`deletedAt` 同位列正确即证明写生效）；缺陷在实体↔模型映射 `BookmarkEntity.toModel()` / `Bookmark.toEntity()` 漏映射 `deletionGroupId` / `deletedDirectly`（`FolderEntity` 有映射、`BookmarkEntity` 缺），故经 `observeBookmark(...).toModel()` 读出恒为 `null`。
- 修复：补 `BookmarkEntity.toModel()`/`Bookmark.toEntity()` 两字段映射；新增 JVM 回归 `EntityMappersTest.bookmarkRoundTripPreservesDeletionGroupMetadata`。
- 提交：`564a3cc` fix(library): 补 Bookmark 的 deletionGroupId/deletedDirectly 映射。
- 门禁：`testDebugUnitTest` **488 tests / 0 failures**、`lintDebug` 0 error/18 warning、`assembleDebug`/`assembleAndroidTest` BUILD SUCCESSFUL；迁移历史（1/2/3/4）未改，仅追加 `MIGRATION_4_5`，`5.json` 已导出，`DatabaseMigrationTest` 覆盖 v1→v5 与 4→5。
- 设备：本机无连接设备，35 用例真机执行待 Lead 复验。