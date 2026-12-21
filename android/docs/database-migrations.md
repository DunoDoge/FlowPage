# 数据库 schema 与迁移说明（Android 独立应用）

> 状态：W2 本地数据（tasks 6.1–6.2）交付物。
> 平台范围：仅 Android 独立应用（Kotlin / Room + KSP / DataStore / Gradle / JUnit4）。
> 事实源：schema 定义在 `core/database`（实体/DAO/映射器），版本与导出由 `FlowPageDatabase` 与 `app/build.gradle.kts` 共同决定。

本文记录本地 Room 数据库的 schema 版本、导出位置、迁移策略与校验方式，配套 [contracts.md](contracts.md) 与 [dependency-baseline.md](dependency-baseline.md)。

## 1. Schema 版本与导出位置

| 项 | 值 |
|---|---|
| 当前 schema 版本 | **2**（`FLOWPAGE_DATABASE_VERSION`，`FlowPageDatabase.kt`；collection 3.1 经 `MIGRATION_1_2` 增量到 v2） |
| 数据库文件 | `flowpage.db`（`FLOWPAGE_DATABASE_NAME`） |
| schema 导出目录 | **`app/schemas`**（KSP 参数 `room.schemaLocation`，见 `app/build.gradle.kts` 的 `ksp { arg(...) }`） |
| 导出文件形态 | `app/schemas/.../2.json`（历史 `1.json` 保留） |
| `exportSchema` | `true`（`@Database`） |
| destructive fallback | **禁用**（`Room.databaseBuilder(...).addMigrations(*DatabaseMigrations.ALL)`，从不调用 `fallbackToDestructiveMigration`） |
| androidTest 可读 schema | `androidTest` 源集通过 `assets.srcDir("$projectDir/schemas")` 挂载导出目录，供 `MigrationTestHelper` 读取 |

schema JSON 是版本化产物，属于受审材料：升级时必须一并提交新的 `N.json`。

## 2. 实体、索引与约束

所有实体映射冻结的 `core/model` 领域类型（映射器 `EntityMappers`），标识以不透明字符串存储，仅在映射边界重新包成强类型 ID。DAO 全部为 `internal`，不暴露给页面；页面只能经 `core/contracts` 仓库访问。

| 表 | 关键索引 / 约束 | 语义 |
|---|---|---|
| `bookmarks` | `url` 唯一；`folderId`、`(deletedAt, purgeAfter)`、`modifiedAt` 普通索引 | 规范化链接去重；至多一个文件夹（单列 `folderId`，null=根）；软删保留 `deletedAt/purgeAfter` 供回收站与到期清理 |
| `folders` | `(parentKey, nameKey)` 唯一；`parentKey`、`(deletedAt, purgeAfter)` 普通索引 | 单父树；根级用非空哨兵 `ROOT_PARENT_KEY` 参与唯一索引（SQL NULL 不冲突）；软删记录仍占用同名槽，彻底清理后才释放 |
| `tags` | `nameKey` 唯一 | 同名复用（`NameKey.of` 归一） |
| `bookmark_tags` | 复合主键 `(bookmarkId, tagId)`；`bookmarkId`、`tagId` 双向索引；两端外键 `ON DELETE CASCADE` | 软删书签保留关联；彻底删除时级联清理 |
| `article_snapshot_meta` | 主键 `bookmarkId`；外键引用 `bookmarks` 级联 | 每书签至多一条当前快照元数据（正文在私有文件） |
| `reading_positions` | 主键 `bookmarkId`；外键引用 `bookmarks` 级联 | 本机阅读位置，**永不同步** |
| `operation_receipts` | 主键 `operationId` | D24 写入幂等收据（结果最小 allowlist + 请求指纹），本地专属 |
| `outbox` | 复合主键 `(operationId, connectionId)`；`(connectionId,status,enqueuedAt)`、`(entityType,entityId)` 索引 | D10 同步意图；仅本地用户授权写入队，远端回写不回声 |
| `tombstones` | 复合主键 `(entityType, entityId)`；`deletedAt` 索引 | D14/D25 彻底删除墓碑，防复活，缓存清理不删 |
| `purge_journal` | 主键 `id`；`status` 索引 | 彻底删除的提交后补偿日志（PENDING/DONE） |

> 说明：上述写入路径表（`operation_receipts`/`outbox`/`tombstones`/`purge_journal`）随 W3（tasks 7.1、7.4）并入**未发布的 v1** 重建，见 [local-data-write.md](local-data-write.md)。

根级哨兵 `parentKey` 与 `parentId` 的互转只发生在 `EntityMappers`（`ROOT_PARENT_KEY` ↔ `parentId = null`），不出现在领域层或远端契约。

## 3. 迁移策略

1. **显式 Migration**：所有已发布版本之间必须提供真实的 `androidx.room.migration.Migration`，登记在 `core/database/DatabaseMigrations.kt` 的 `ALL` 数组。
2. **禁止 destructive fallback**：数据库构建器不注册任何破坏性回退；版本不匹配时宁可失败也不清库。
3. **迁移内禁止远端调用**：迁移只允许操作本地 schema（建表/加列/重建索引/回填），不得发起网络请求、文件 IO 以外的外部副作用。网络/文件操作不占用数据库事务（design 4.2）。
4. **基线 v1 + 增量 v2**：v1 为基线（未发布前可直接重建）；collection 3.1 经 `MIGRATION_1_2` 纯 additive 升到 v2，`DatabaseMigrations.ALL` 含该迁移；不得虚构未发布的迁移。
5. **首个 schema 可重建校验**：以导出的 schema JSON 重建数据库并验证约束（见第 4 节）。

### 新增一个版本的步骤

1. 修改实体（只做已验证的本地 schema 变更）。
2. 递增 `FLOWPAGE_DATABASE_VERSION`。
3. 在 `DatabaseMigrations.ALL` 添加 `MIGRATION_N_N+1`；必要时携带代表性数据保留逻辑。
4. 构建生成 `app/schemas/.../N+1.json` 并提交。
5. 在 `DatabaseMigrationTest` 增加 `N → N+1` 用例（见第 4 节）。
6. 迁移只读本地 schema，禁止远端调用；不启用破坏性回退。

## 4. 迁移测试（MigrationTestHelper）

设备端套件（`app/src/androidTest/java/com/dunodoge/flowpage/core/database/DatabaseMigrationTest.kt`）使用 `androidx.room:room-testing` 的 `MigrationTestHelper`：

- `initialSchemaRebuildsAndEnforcesUrlUnique`：以导出的 v1 schema 重建数据库，插入重复规范化 URL 断言触发 `SQLiteConstraintException`（证明确实建出了唯一索引）。
- `exportedSchemaValidatesAtVersionOne`：`createDatabase(name, 1)` + `runMigrationsAndValidate(name, 1, true)` 校验 v1 导出 schema 与实体一致。
- v1→v2 迁移校验：`runMigrationsAndValidate(name, 2, true, MIGRATION_1_2)` 校验 collection 3.1 的 additive 迁移保留数据且导出 schema 与实体一致。

另有真实 SQLite 约束/DAO 套件 `FlowPageDatabaseInstrumentedTest`（唯一约束、软删占用唯一槽、`bookmark_tags` 双向索引与级联、根哨兵映射、回收站筛选）。

运行方式（`android/` 目录）：

```bash
./gradlew :app:assembleAndroidTest         # 编译 androidTest，验证测试代码可构建
./gradlew :app:connectedDebugAndroidTest   # 在真机/模拟器真实执行（用真实 Room/SQLite，不用 Robolectric 代替）
```

## 5. 与门禁的关系

JVM 门禁 `./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug` 覆盖 schema 编译、DAO 编译期 SQL 校验、映射器与规范化单元测试；Room/SQLite 与迁移的真实执行属设备层套件（`connectedDebugAndroidTest`），在基准设备运行。schema 导出与 MigrationTestHelper 资产同步由 `app/build.gradle.kts` 保证。