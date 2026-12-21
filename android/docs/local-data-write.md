# 本地数据写入与 Repository 说明（Android 独立应用）

> 状态：W3 统一写入与离线竖切基础（tasks 7.1–7.4）交付物。
> 平台范围：仅 Android 独立应用（Kotlin / Room / DataStore / Gradle / JUnit4）。
> 事实源：`core/database`（实体/DAO）、`core/library`（写入协调器与 Repository 实现）。契约 `core/model`、`core/contracts` 只消费、不改。

本文记录统一写入边界、operationId 幂等、Outbox/Tombstone/PurgeJournal、「软删→恢复→到期清理→彻底删除」语义，以及 schema 版本处理。配套 [database-migrations.md](database-migrations.md)、[contracts.md](contracts.md)。

## 1. Schema 版本与迁移处理

- 本地数据库 schema 仍为 **version 1**（`FLOWPAGE_DATABASE_VERSION`）。v1 尚未发布（无历史发行版本），故把写入路径所需表**直接纳入 v1 重建**，不虚构 0→1 或 1→2 迁移。
- 新增表（`core/database/WriteEntities.kt`）：
  - `operation_receipts`（PK `operationId`）——D24 幂等收据。
  - `outbox`（复合 PK `operationId, connectionId`；索引 `(connectionId,status,enqueuedAt)`、`(entityType,entityId)`）——D10 同步意图。
  - `tombstones`（复合 PK `entityType,entityId`；索引 `deletedAt`）——D14/D25 防复活。
  - `purge_journal`（PK `id`；索引 `status`）——彻底删除的提交后补偿日志。
- 仍保持**禁 destructive fallback**：`FlowPageDatabase.create()` 只 `addMigrations(*DatabaseMigrations.ALL)`。v1 无前序版本，`ALL` 为空。
- `MigrationTestHelper` 设备套件（`DatabaseMigrationTest`）继续以导出的 v1 schema 重建数据库并校验约束（含 URL 唯一），已覆盖新增表后的 v1 schema。
- schema JSON 仍导出到 `app/schemas`（KSP `room.schemaLocation`），供 MigrationTestHelper 读取。

> 若后续 v1 已对外发布再变更，必须改为升 v2 + 显式 `Migration` + `MigrationTestHelper` 逐版本用例，绝不回退 destructive 策略。

## 2. 统一写入协调器（D10 / D24）

`core/library/LibraryWriteCoordinator` 是所有本地变异的唯一事务边界。核心 `runIdempotent`：

1. 在**同一 Room 事务**内按 `operationId` 读取 `operation_receipts`：
   - 命中且 `operationKind + requestFingerprint` 一致 → 直接反序列化并返回**首次原结果**（不再写领域数据/版本/outbox）。
   - 命中但 kind/fingerprint 不一致 → `OPERATION_ID_CONFLICT`。
2. 未命中 → 执行领域写；失败抛 `WriteAbort` 使事务**整体回滚**（零半成品、不落收据）；成功则在同事务写：领域记录 + 关系 + 版本戳递增 + **首次结果收据** + （可选）outbox。
3. 收据在**无同步授权时也提交**（Outbox 可选）；收据 `resultKind + resultPayload` 为按操作注册的最小结果 allowlist（如 `CREATED`/`EXISTING`/`BOOKMARK`/`FOLDER`/`UNIT`），不保存正文/凭据/查询。
4. **网络/文件工作不进事务**：需要提交后处理时走 `afterCommit`（事务外、`runCatching` 包裹）。彻底删除的 journal 即在此标记完成，进程中断则保留 `PENDING` 由 `reconcilePurgeJournal()` 补偿。

写入来源 `WriteSource { LOCAL_USER, REMOTE_SYNC, RESTORE, PURGE }` 决定 outbox 策略：**仅 `LOCAL_USER`** 且存在已授权连接时入队 outbox；`REMOTE_SYNC` 回写**不产生回声 outbox**。授权连接由构造参数 `authorizedConnections: suspend () -> List<ConnectionId>` 提供（当前默认空，待 W4 同步配置接入）。

## 3. LibraryRepository 真实实现（7.2–7.4）

`core/library/RoomLibraryRepository` 实现 `core/contracts/LibraryRepository`，页面只依赖契约：

- 读（离线即生效，Room Flow 失效刷新）：
  - `observeBookmarks(LibraryQuery)`：按 `ALL/TRASH` 选择活跃/回收站流，搜索过滤（标题/URL 含匹配），按 `SortOrder`（最新/最早/标题/域名）排序。
  - `observeBookmark(id)`、`observeFolders()`（扁平深度优先树，迟到引用作根可见，见 `LibraryReadMapping.buildFolderTree`）、`observeTagCounts()`（JOIN 活跃书签计数）、`observeCounts()`（活跃/回收站/文件夹/标签计数）。
  - `findExistingBookmark(rawUrl)`：经 `LinkNormalizer` 归一后按 `url` 唯一索引查活跃书签，不写。
- 写：全部委托协调器，operationId 幂等。
  - 新增/查重：重复规范化 URL 返回 `SaveBookmarkOutcome.Existing(bookmarkId, folderPath)` 且不新增；新建返回 `Created`。
  - 授权编辑（标题）、移动文件夹归属、标签替换（`NameKey.of` 去重、复用同名标签）。
  - 文件夹：创建/改名/移动，同父 `nameKey` 唯一（含软删记录占用，冲突 `FOLDER_NAME_CONFLICT`）、递归防环（`FOLDER_CYCLE`）、迟到父引用容忍（保留 `parentKey` 暂存、树中以根展示、可查询）。
- 删除与生命周期（B-06 / 7.4）：
  - 书签/文件夹软删：置 `deletedAt` + `purgeAfter = now + 30 天`；**软删保留关联**。
  - 删文件夹：成员书签**上移根级**（`folderId=null`）**不级联软删**、成员仍可见。
  - 恢复：清删除标记；无效归属（文件夹缺失/已删）**落根级**，不丢数据。
  - 到期清理：`purgeExpired(now)` 清理 `purgeAfter <= now` 的软删行。
  - 彻底删除：同事务写独立 **Tombstone** + **PurgeJournal(PENDING)** + 删除实体（关联/快照元数据/位置经外键 CASCADE 清理），提交后 journal 标记 `DONE`；中断由 `reconcilePurgeJournal()` 补偿。墓碑长期保留，缓存清理不得触碰。

## 4. 测试

- JVM（`app/src/test`，纯逻辑）：`LibraryReadMappingTest`（树扁平/深度/迟到根 + 四种排序）；沿用 #17 的 `EntityMappersTest`/规范化 fixtures 测试。
- 设备集成（`app/src/androidTest`，真实 Room/SQLite）：`LibraryRepositoryInstrumentedTest` 覆盖新增→查重 Existing→幂等重放→同 ID 异命令冲突→失败零收据/零半成品→编辑/移动/标签→文件夹树/防环→删文件夹成员上移→恢复（有效保留/无效落根）→回收站筛选→彻底删除（Tombstone+Journal）→30 天到期清理→outbox 仅授权本地写且远端回写无回声 outbox。`DatabaseMigrationTest` 校验 v1 schema 重建。

> 说明：事务/幂等/删除恢复的真实 SQLite 行为只能由设备层 `androidTest` 运行验证（项目不使用 Robolectric 代替真实 Room）；JVM 层覆盖可确定性测的纯映射逻辑。

## 5. 门禁命令（`android/`）

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug :app:assembleAndroidTest
./gradlew :app:connectedDebugAndroidTest   # 有设备/模拟器时执行设备集成测试
```