# 收藏阅读业务增量 schema（Android 独立应用 · v1 → v2）

> 状态：collection 变更 tasks 3.1–3.2 交付物（业务增量 schema 与迁移）。
> 平台范围：仅 Android 独立应用（Kotlin / Jetpack Compose / Room + KSP / DataStore / OkHttp / Gradle / JUnit4）。
> 事实源：实体/DAO/迁移在 `core/database`（`Entities.kt`、`CollectionEntities.kt`、`BookmarkDao.kt`、
> `BookmarkBodyIndexDao.kt`、`WipeJournalDao.kt`、`BodyIndexBackfill.kt`、`DatabaseMigrations.kt`）；
> schema 导出由 `FlowPageDatabase` 与 `app/build.gradle.kts`（KSP `room.schemaLocation`）共同决定。
> 配套：[database-migrations.md](database-migrations.md)、[contracts.md](contracts.md)、
> [decisions/b-02-b-04-b-05-b-06.md](decisions/b-02-b-04-b-05-b-06.md)、
> [collection design](../../openspec/changes/android-collection-reader/design.md)。

本文件只记录**本变更新增**的内容；底座 v1（14 表）的定义与写入语义见 `database-migrations.md` 和
`local-data-write.md`。本变更全程 **additive**：只加列、加表、加索引，不改既有列语义，不删表、不清库、
不启用 destructive fallback。

## 1. Schema 版本与迁移

| 项 | 值 |
|---|---|
| 当前 schema 版本 | **3**（`FLOWPAGE_DATABASE_VERSION`，`FlowPageDatabase.kt`） |
| 导出文件 | `app/schemas/com.dunodoge.flowpage.core.database.FlowPageDatabase/3.json`（随 v1 的 `1.json`、v2 的 `2.json` 一并提交） |
| 迁移 | `DatabaseMigrations.MIGRATION_1_2`、`MIGRATION_2_3`（登记在 `DatabaseMigrations.ALL`） |
| destructive fallback | 禁用（构建器只用 `.addMigrations(*DatabaseMigrations.ALL)`） |
| 迁移内副作用 | 只做 `ALTER TABLE ADD COLUMN` / `CREATE TABLE` / `CREATE INDEX`；**不发起网络调用、不读取快照文件**（design 4.2 / D25） |

> 注意：本文替代了 `database-migrations.md` 中「当前 schema 版本 = 1」的旧值；该旧文档的版本行待 DB owner
> 在下一次维护时同步更新为 3（本次任务仅改 `docs/collection-schema.md`）。

### v1 → v2 变更清单

1. `bookmarks` 追加 9 个业务增量列（见 §2.1）。
2. `reading_positions` 追加 4 个快照锚点列（见 §2.2）。
3. 新建 `bookmark_body_index` 表（正文文字块全文索引，见 §2.3）。
4. 新建 `wipe_journal` 表 + `index_wipe_journal_phase` 索引（可恢复全量清理日志，见 §2.4）。

### v2 → v3 变更清单（tasks 5.2 排序与分组）

1. `bookmarks` 追加 2 个排序/时间列（见 §2.1）：`createdAt`（首次收藏时间，`INTEGER NOT NULL DEFAULT 0`）、
   `domainSortKey`（域名排序键，`TEXT NOT NULL DEFAULT ''`）。二者均为 LOCAL-ONLY，不进远端 payload。
2. 迁移 `MIGRATION_2_3` 仅做 `ALTER TABLE ADD COLUMN`，并用纯 SQL `UPDATE bookmarks SET createdAt = modifiedAt`
   回填既有行的收藏时间（无快照读取、无网络，符合 D25），使「最新/最早」升级后立即正确；`domainSortKey`
   留 `''`，由前台幂等排序键回填补齐（与 v2 已预留的 `titleInitial`/`titleSortKey` 同一趟回填）。

所有新增非空列均带默认值（见各表），因此既有行升级后立即可用，无需回填即可读取；派生数据（正文索引、
标题/域名排序键）通过幂等前台回填补全（见 §4）。

## 2. 新增字段与表

### 2.1 `bookmarks` 业务增量列（LOCAL-ONLY，B-03 / B-04）

| 列 | 类型 | 默认值 | 语义 |
|---|---|---|---|
| `summary` | TEXT NULL | `NULL` | 摘要（excerpt/summary），**存完整原值** |
| `note` | TEXT NULL | `NULL` | 备注（note/remark），**存完整原值** |
| `readState` | TEXT NOT NULL | `'UNREAD'` | 已读状态：`UNREAD` / `READ`（枚举 `ReadState`，存枚举名） |
| `starred` | INTEGER NOT NULL | `0` | 星标（Boolean） |
| `archived` | INTEGER NOT NULL | `0` | 归档（Boolean） |
| `titleInitial` | TEXT NOT NULL | `''` | 标题分组键首字母：`A`–`Z` 或 `#`（B-04） |
| `titleSortKey` | TEXT NOT NULL | `''` | 标题排序键（B-04 拼音规则，见 §4） |
| `deletionGroupId` | TEXT NULL | `NULL` | 删除组标识（同一次删除操作产生的一组回收项，D11） |
| `deletedDirectly` | INTEGER NOT NULL | `0` | 是否被直接删除（非随组回收，D11） |
| `createdAt` | INTEGER NOT NULL | `0` | 首次收藏时间（epoch ms，v3/task 5.2）；「最新/最早」排序键，编辑不改 |
| `domainSortKey` | TEXT NOT NULL | `''` | 域名排序键（ICU4J Any-Latn→Latin-ASCII、ROOT 小写，v3/task 5.2） |

既有 `bookmarks` 索引（`url` 唯一、`folderId`、`(deletedAt, purgeAfter)`、`modifiedAt`）**不变**。

### 2.2 `reading_positions` 快照锚点列（LOCAL-ONLY，D15）

原有 `bookmarkId`（PK）/`locatorType`/`locatorValue`/`updatedAt` 保留；追加：

| 列 | 类型 | 默认值 | 语义 |
|---|---|---|---|
| `snapshotHash` | TEXT NULL | `NULL` | 保存位置时对应快照的内容 hash |
| `blockKey` | TEXT NULL | `NULL` | 稳定文字块标识（同快照精确恢复） |
| `blockOrdinal` | INTEGER NOT NULL | `0` | 块序号（快照更新后按序回落） |
| `textOffset` | INTEGER NOT NULL | `0` | 块内字符偏移（码点安全，回落时钳制） |

恢复链路：同快照 → `blockKey` + `textOffset` 精确恢复；异快照 → `blockOrdinal` 找最近可读文字块；仍失败 →
文章起点并提示位置已调整。位置按 BookmarkId 隔离，**永不同步/导出/进 outbox**。

### 2.3 `bookmark_body_index`（LOCAL-ONLY，D09）

| 列 | 类型 | 说明 |
|---|---|---|
| `bookmarkId` | TEXT | 主键；外键 → `bookmarks.id`，`ON DELETE CASCADE` |
| `bodyText` | TEXT NOT NULL | **仅文字块**拼接正文（保留原始大小写，供片段生成） |
| `searchText` | TEXT NOT NULL | `Locale.ROOT` 小写投影（大小写不敏感子串搜索） |
| `snapshotHash` | TEXT NULL | 索引来源快照 hash（旧盖新守卫，见 §4） |
| `indexState` | TEXT NOT NULL | 索引态：`READY` / `STALE` / `FAILED`（枚举 `BodyIndexState`） |

媒体 URL、替代文本、封面、标题、时长、简介**均不入本表**——只连接文字类块（D09/D13）。彻底删除书签时索引
随外键级联清理。

### 2.4 `wipe_journal`（LOCAL-ONLY，D21 / B-07）

| 列 | 类型 | 说明 |
|---|---|---|
| `wipeId` | TEXT | 主键 |
| `phase` | TEXT NOT NULL | 阶段：`STARTED` / `IN_PROGRESS` / `COMPLETED` / `FAILED`（枚举 `WipePhase`） |
| `remainingScopes` | TEXT NOT NULL | 逗号分隔的剩余清理范围；仅 `COMPLETED` 时可空 |
| `lastError` | TEXT NULL | 最近错误类别（不含敏感内容） |
| `startedAt` | INTEGER NOT NULL | 开始时间（epoch ms） |
| `completedAt` | INTEGER NULL | 完成时间；未完成时为 `NULL` |

索引：`index_wipe_journal_phase`（按 `phase` 过滤未完成行）。全量清理先持久化本行、先断同步，未清空所有范围前
永远不得标 `COMPLETED`；进程重启发现未完成行继续收口。永不进入远端/导出/诊断。

## 3. 字段白名单：未批准字段不进入远端 payload

远端 `BookmarkPayload`（`core/model/SyncEnvelope.kt`）为冻结的 B-04 白名单，**本变更不修改其任何字段或线格式**：

```
BookmarkPayload = { url, title, folderId, deletedAt, tagIds }
```

本变更新增的**全部**字段（`summary`/`note`/`readState`/`starred`/`archived`/`titleInitial`/`titleSortKey`/
`deletionGroupId`/`deletedDirectly`、`ReadingPosition` 锚点列、`BookmarkBodyIndex`、`WipeJournal`）都是**本机专属**：

- 不进入 `BookmarkPayload`、`SyncEnvelope`、outbox、导出文件或诊断报告。
- 由 `app/src/test/.../core/database/RemotePayloadWhitelistTest.kt` 以反射断言 `BookmarkPayload` 的字段集合精确等于
  上述 5 项、且新增字段名**不出现**在远端 DTO 上；同时锁定 `FolderPayload`/`TagPayload` 不变。
- 业务状态（读/星/归档）按 B-04 为本地事实源，不参与双向对账。

### 3.1 本机列不会被基础写入/远端回写覆盖

`BookmarkDao` 由 `interface` 改为 `abstract class`：公开的 `update(entity)` 只写「基础/授权列」
（`url/title/folderId/rev/modifiedAt/writerId/deletedAt/purgeAfter`），**不触碰**本变更的业务列。原因：

- 基础编辑（改标题、移动、软删/恢复）与远端 `applyRemote` 都以完整实体调用 `update(...)`；若用整行
  `@Update` 会把本机业务列重置为默认值——远端记录不含这些字段，一次对账就会丢失本机已读/星标/归档/摘要。
  定向更新保证本机专属状态永不被基础写入或远端回写清空。
- 业务列写入（已读/星标/归档/摘要/备注/排序键等）由后续集合写入用例经**专用分部 `@Query` UPDATE** 完成（tasks
  5.x / 6.x），不复用整行 `update`。
- 由 `CollectionSchemaInstrumentedTest.foundationUpdatePreservesLocalBusinessColumns` 在真实 SQLite 验证。

## 4. 派生数据回填（幂等、不阻塞首屏）

`BodyIndexBackfill`（`core/database/BodyIndexBackfill.kt`）实现正文索引的前台增量回填（design D09 / task 3.2）：

- **候选**：`BookmarkBodyIndexDao.findAllBackfillCandidates` 关联 `bookmarks × article_snapshot_meta × bookmark_body_index`，
  仅取「快照 `AVAILABLE` 且（索引缺失 / `snapshotHash` 落后）」的活跃书签——因此重复跑不会重复索引。
- **分批事务**：按 `batchSize`（默认 100）分块；`bodyText` 的读取/解析在**事务之外**完成（文件/解析不占事务），
  每批的 hash 守卫 + 写入在一个 Room 事务内完成。
- **旧盖新守卫**：写入前在该事务内重读 `article_snapshot_meta.contentHash`，与候选 `snapshotHash` 不一致即记 `STALE`
  跳过，绝不把旧正文写进新快照的索引行。
- **幂等 + 故障可重试**：成功行不再成为候选；单条 `provider` 抛错或返回空记 `FAILED`，仍留作候选供下次重试；
  不删除书签、快照或既有命中。
- **不阻塞首屏**：`schedule(scope)` 以后台 `launch` 触发单趟回填，调用方在首帧后从后台作用域发起；元数据列表与
  元数据搜索在回填期间即可用。
- 覆盖：`CollectionSchemaInstrumentedTest` 的幂等重建、故障注入重试、快照中途变更守卫用例（真实 SQLite）。

标题排序键 `titleInitial`/`titleSortKey` 的**派生**（B-04：`Transliterator Any-Latn → Latin-ASCII`、`locale ROOT`
小写、空标题回落域名/URL、数字符号归 `#`）在基础批次中留默认值 `''`，由 tasks 5.2（依赖 B-08 批准的 ICU4J，task 3.7）
在写入/标题变更/前台回填时计算——**本任务不实现拼音派生**，只冻结列与语义。

## 5. 三类本地数据不入远端 payload

| 本地数据 | 载体 | 远端边界 |
|---|---|---|
| 正文索引 | `bookmark_body_index` | 永不上传/下载/合并/导出（正文快照同步仍只由底座逐连接 opt-in 控制正文文件本身，与此索引无关） |
| 阅读位置 | `reading_positions`（含快照锚点列） | 永不上传/下载/合并/导出/被远端覆盖 |
| 清理日志 | `wipe_journal` | 仅本机持久化，不进诊断/导出 |

## 6. 迁移与回滚保护测试

真实设备（`MigrationTestHelper`，Pixel_10 AVD 实跑通过 11 项）：

- `DatabaseMigrationTest.migratesVersion1ToVersion2PreservingFoundationData`：v1 库预置书签/文件夹/标签/关联/阅读位置/
  outbox 行，执行 `MIGRATION_1_2` 并按 `2.json` 校验；断言既有行原样保留、outbox/关联行数不变、新列取默认值、
  `reading_positions` 锚点列默认、`bookmark_body_index` 空表就绪。
- `DatabaseMigrationTest.exportedSchemaValidatesAtVersionTwo`：`createDatabase(1)` → `runMigrationsAndValidate(2)`。
- `DatabaseMigrationTest.exportedSchemaValidatesAtVersionOne` / `initialSchemaRebuildsAndEnforcesUrlUnique`：v1 基线保持。
- `CollectionSchemaInstrumentedTest`（7 项）：基础更新保留业务列、正文索引级联、回填幂等/重建/故障重试/hash 守卫、
  阅读锚点持久化、wipe journal 未完成过滤。

回滚口径（design D25）：schema 已升级时不回退旧应用读新库；回滚只关闭问题功能入口并保留新 schema/数据，再以前向修复
（更高 versionCode）恢复；不删表、不清库、不撤销远端记录。

## 7. 受影响规格先行修订要点（不改 openspec 正文，供后续范围变更/评审）

本变更只在 `android/` 落实 schema，**不修改** openspec 规格正文；以下为下游实现前需先行修订的规格/设计要点：

1. **`android-library-management`（本地库）**
   - 增补 `Bookmark` 业务增量字段（`summary`/`note`/`readState`/`starred`/`archived`/`titleInitial`/`titleSortKey`/
     `deletionGroupId`/`deletedDirectly`）为**本地事实源**，明确不进入同步 payload（对齐 B-04）。
   - 「长标题备注保持可核验」显式声明：显示截断只影响列表呈现，搜索/排序/保存使用完整原值（本 schema 以完整列承载）。
2. **`android-webdav-sync`（同步）**
   - 「阅读位置不参与同步」扩展为本机专属数据类别均不同步，显式包含 `BookmarkBodyIndex`、`ReadingPosition` 锚点、
     `WipeJournal`。
   - 明确「远端 `applyRemote` 只回写授权字段，不得重置本机业务列」——与 §3.1 的 `BookmarkDao` 定向更新一致。
3. **`android-reader`（阅读）**
   - 「阅读位置仅在本机恢复」补充锚点结构（`snapshotHash`/`blockKey`/`blockOrdinal`/`textOffset`）与回落链。
4. **删除组语义张力（需 B-06 复核）**：foundation 已批准 **B-06**「删除文件夹不级联软删书签、成员上移根级」；而
   collection design **D11** 描述「删除文件夹时子树与成员并入同一删除组」。本 schema 仅提供 `deletionGroupId`/
   `deletedDirectly` 两列承载删除组元数据，**不改变** B-06 的成员上移行为；6.3 落地前须先澄清两套语义的取舍并
   修订受影响规格，避免同一删除操作出现两套恢复语义。

## 8. 已知限制与后续

- ~~`createdAt`、`domainSortKey`~~：已在 **v3（tasks 5.2）** 落地（见 §2.1 与 v2→v3 变更清单）；`metadataState`、
  `snapshotState` 仍不在当前 schema，由 4.5（抓取状态）等后续任务落地。
- 标题/域名排序键派生已由 tasks 5.2 实现（B-08 批准的 ICU4J，写时计算 + 前台幂等回填）；v2 列默认 `''`，
  升级到 v3 后由回填补齐。
- `database-migrations.md` 的「当前 schema 版本 = 1」旧行待 DB owner 同步为 3（本次不改该文档）。
- 平台中立：本文与实现仅涉及 Android 独立应用技术栈，无其它平台术语。