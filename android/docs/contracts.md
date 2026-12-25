# 共享接口冻结基线（contract-baseline v1）

> 状态：P0 契约地基冻结（对应 [tasks.md 第 4.6 项](../../openspec/changes/android-app-foundation/tasks.md)）。
> 基线版本：**contract-baseline v1**；远端记录 **wire `schemaVersion = 1`**（`SyncEnvelope.CURRENT_SCHEMA_VERSION`）。
> 平台范围：仅 Android 独立应用（Kotlin / Jetpack Compose / Room / DataStore / OkHttp / Gradle）。
> 依赖方向：`core/contracts → core/model`；契约层为纯 Kotlin（仅依赖 Kotlin 协程 `Flow`/`StateFlow`，不依赖 Android UI/Paging）。

本文件是共享契约（`core/model` 与 `core/contracts`）的**唯一冻结基线清单**，供成员A（实现）、成员B（验收）及后续变更 `android-collection-reader` / `android-ai-companion` 共同引用。配套文档：[error-model.md](error-model.md)、[dependency-baseline.md](dependency-baseline.md)、[development-workflow.md](development-workflow.md)、[change-boundaries.md](change-boundaries.md)、[build.md](build.md)。

## 1. 基线与版本

| 项 | 值 |
|---|---|
| 契约基线版本 | contract-baseline v1 |
| wire schema 主版本 | `schemaVersion = 1`（当前支持主版本） |
| 状态枚举词法 | 英文大写 SNAKE_CASE（如 `AUTH_FAILED`、`CONDITION_CONFLICT`） |
| 冻结范围 | `core/model` 与 `core/contracts` 的全部公开类型/接口、其签名与后置条件、以及 `core/contracts/fake` 的生产语义 fake |

## 2. 冻结基线清单

### 2.1 `core/model` — 强类型标识与值对象

| 类型 | 形态 | 说明 / 约束 |
|---|---|---|
| `BookmarkId` `FolderId` `TagId` `ConnectionId` `OperationId` `WriterId` `ConflictId` `ETag` | `@JvmInline value class`（`String`） | 互不混用的强类型 ID；非空校验；`ETag` opaque 仅用于前置条件，不解析 |
| `VersionStamp` | `data class` `Comparable` | 不可变版本戳；全序 `modifiedAt → rev → writerId`；`modifiedAt/rev` 非负 |
| `NormalizedUrl` | `@JvmInline value class`（私有构造 + `requireValid`） | 规范化链接边界类型；仅接受绝对 http(s)、无首尾空白；唯一规范化入口 `LinkNormalizer`（后续实现） |
| `NameKey` | `object` | Folder/Tag nameKey 规范化唯一入口：trim + 空白折叠 + Unicode case fold 子集（`lowercase(Locale.ROOT)` + ß/连字/词尾 sigma） |
| `AppErrorCode` | `enum`（25 码封闭集） | 领域/快照/同步共用错误类别（见 [error-model.md](error-model.md)）；9.x 转移导入新增 `IMPORT_UNSUPPORTED`/`IMPORT_TOO_LARGE`/`IMPORT_EMPTY`/`IMPORT_STRUCTURE_INVALID`/`IMPORT_ITEM_INVALID` |
| `Retention` | `object` | 软删保留常量（`SOFT_DELETE_RETENTION_DAYS=30` 及毫秒） |

### 2.2 `core/model` — 领域实体

| 类型 | 形态 | 关键字段 / 说明 |
|---|---|---|
| `Bookmark` | `data class` | `id/url/title/folderId/rev/modifiedAt/writerId/deletedAt/purgeAfter`；`version` 派生 |
| `Folder` | `data class` | `id/parentId(null=根)/name/nameKey/rev/modifiedAt/writerId/deletedAt/purgeAfter`；`isRoot/isDeleted` |
| `Tag` | `data class` | `id/name/nameKey/rev/modifiedAt/writerId` |
| `BookmarkTag` | `data class` | `bookmarkId/tagId`（复合身份；wire 上内嵌于 Bookmark payload） |
| `ArticleSnapshotMeta` | `data class` | `bookmarkId/relativePath/formatVersion/contentHash/byteCount/localUpdatedAt/status/lastError` |
| `SnapshotStatus` | `enum` | `AVAILABLE/MISSING/CORRUPT` |
| `ReadingPosition` | `data class` | `bookmarkId/locatorType/locatorValue/updatedAt`；**LOCAL-ONLY，永不同步** |
| `LocatorType` | `enum` | 具体取值待阅读契约 |

### 2.3 `core/model` — 本机设置

| 类型 | 形态 | 说明 |
|---|---|---|
| `LocalSettings` | `data class` | `display/sort/reading/connections`；**DataStore 唯一事实源、禁双写、不同步** |
| `DisplaySettings` | `data class` | `darkTheme: Boolean?=null`（null=跟随系统） |
| `SortSettings` / `SortOrder` | `data class` / `enum` | 排序偏好（`LATEST/EARLIEST/TITLE/DOMAIN`） |
| `ReadingSettings` | `data class` | `loadImages: Boolean=true` |
| `ConnectionSyncSettings` | `data class` | 逐连接 `metadataSyncAuthorized=false`、`snapshotSyncEnabled=false` |

### 2.4 `core/model` — 同步模型

| 类型 | 形态 | 说明 / 约束 |
|---|---|---|
| `SyncProvider` | `enum` | `JIANGUO_WEBDAV` |
| `SyncConnection` | `data class` | `id/provider/endpoint/account/credentialAlias/verifiedAt`；不含密码 |
| `SyncEntityType` | `enum` | `BOOKMARK/FOLDER/TAG/TOMBSTONE` |
| `RecordSyncState` | `enum` | `NEVER_SYNCED/IN_SYNC/PENDING/CONFLICT/UNSUPPORTED_SCHEMA/ERROR` |
| `SyncRecord` | `data class` | `(connectionId,entityType,entityId)` 身份；`lastSyncedVersion/etag/lastSyncedAt/state/lastError`；不含正文/URL/凭据 |
| `OutboxKind` / `OutboxStatus` | `enum` | `UPSERT/DELETE/TOMBSTONE`；`PENDING/IN_ROUND/CONFLICT/COMPLETED`（失败不标完成） |
| `Outbox` | `data class` | `operationId/connectionId/entityType/entityId/kind/targetVersion/baseVersion/enqueuedAt/status/lastError/completedAt`；无 payload 副本 |
| `Tombstone` | `data class` | `(entityType,entityId)` 全局唯一；`version/deletedAt`；防复活、清缓存不删 |
| `ConflictWinner` / `ConflictResolution` | `enum` | `LOCAL/REMOTE/TOMBSTONE`；`LWW` |
| `SyncConflict` | `data class` | 双方 rev/ETag/version、时间、裁决；无 payload/URL/凭据 |
| `SnapshotSyncRecord` | `data class` | `(connectionId,bookmarkId)` 唯一；`contentHash/etag/lastSyncedAt`；不含阅读位置 |
| `SyncResultKind` | `enum` | `SUCCESS/PARTIAL/PENDING/CONFLICT/AUTH_FAILED/RATE_LIMITED/SERVICE_ERROR/OFFLINE/CANCELLED/FAILED` |
| `SyncDiagnostic` | `data class` | 严格四字段：`result/durationMillis/errorCategory/requestCount`；本地、无上传 |
| `SyncEnvelope<T>` | `data class` | `schemaVersion/recordType/entityId/rev/modifiedAt/writerId/payload`；`CURRENT_SCHEMA_VERSION=1` |
| `RecordType` | `enum` | `BOOKMARK/FOLDER/TAG`（墓碑为独立形状） |
| `BookmarkPayload` | `data class` | 仅 B-04：`url/title/folderId/deletedAt/tagIds` |
| `FolderPayload` | `data class` | `name/parentId(null=根)/deletedAt` |
| `TagPayload` | `data class` | `name` |
| `OperationReceipt` | `data class` | 本地幂等收据；`retentionUntil` 待 B-11；不同步/不导出 |

### 2.5 `core/contracts` — 结果与错误

| 类型 | 形态 | 说明 |
|---|---|---|
| `AppResult<T>` | `sealed interface` `Success(value)` / `Failure(AppError)` | 统一可失败返回；不泄露原始异常 |
| `AppError` / `OperationKind` | `data class` / `enum` | 稳定 `code`+`operation`+`retryable`+`userMessage`（仅由 code 派生）；不包装异常/HTTP/URL/凭据 |

| `SyncCounts` | `data class` | `succeeded/pending/conflicts/failed/contentTransferRequests/errors`；`isFullSuccess` 仅全空成立 |
| `UiState<T>` | `sealed interface` `Loading/Empty/FilteredEmpty/Offline/Content<T>/Error` | 页面状态骨架；`ContentFreshness/Connectivity`；离线/可重试错误非阻塞 |
| `SaveBookmarkOutcome` | `sealed interface` `Created/Existing(folderPath)` | 保存结果的唯一规范（失败经 `AppResult.Failure`）；重复返回位置；失败保留输入（N-1 已删除平行 `SaveResult`） |

### 2.6 `core/contracts` — 仓库接口（后置条件）

| 接口 | 后置条件（冻结） |
|---|---|
| `LibraryRepository` | 成功即本地事务已提交且所有 Flow 观察到同一事实；写入按 `operationId` 幂等重放返回首次结果；重复 URL 返回 `Existing(bookmarkId,folderPath)`；`createFolder` 同父 nameKey 冲突返回 `FOLDER_NAME_CONFLICT`；`softDeleteFolder` 成员书签上移根级(`folderId=null`) 不级联软删；`restoreBookmark` 无效归属落根级；失败仅 `AppResult.Failure(AppError)`；字段限 B-04 |
| `SettingsRepository` | `settings: Flow<LocalSettings>`；成功即已持久化（DataStore 单写者、无 Room 双写）；失败保留旧值；`snapshotSyncEnabled` 默认 false；`clearAll()` 事务性清空全部偏好回默认（全量清理 PREFERENCES 作用域） |
| `SnapshotStore` | write 临时→校验→原子重命名→提交元数据；快照失败不回滚书签元数据；缺失/损坏返回 `SNAPSHOT_MISSING/SNAPSHOT_CORRUPT` 且不删书签 |

支撑类型：`LibraryQuery`/`LibraryFilter`/`BookmarkSummary`/`FolderNode`/`TagCount`/`LibraryCounts`/`BookmarkDraft`/`BookmarkMetadataChange`/`CreateFolderCommand`/`RenameFolderCommand`/`MoveFolderCommand`、`SnapshotHandle`/`SnapshotWrite`/`SnapshotError`。

### 2.7 `core/contracts` — 同步与基础设施接口（后置条件）

| 接口 | 后置条件（冻结） |
|---|---|
| `SyncEngine` | `state: StateFlow<SyncUiState>`；并发 `requestSync` single-flight 合并（不并发第二轮，返回当前轮）；结果 `SyncRunResult.counts` 真实，pending/conflict/failed 不并入成功 |
| `SyncLocalStore` | `RemoteRecord` 携强类型 `payload`（`BookmarkPayload/FolderPayload/TagPayload` 按 entityType 封闭）；`applyRemote` 原子回写授权字段+SyncRecord+冲突+outbox 状态、连接隔离、远端来源不产生回声 outbox；`acknowledge` 仅当 `operationId` 与 `targetVersion` 同时匹配才完成；失败保留 |
| `WebDavClient` | 全部返回封闭 `TransportResult`；`update(If-Match)`/`create(If-None-Match)`；ETag opaque；响应体/URL/认证头不外泄 |
| `CredentialStore` | 秘密仅内存/密文；`toString` 脱敏；解密失败返回 `CREDENTIAL_UNAVAILABLE` 仅要求重新认证、不清本地数据；`clearAll()` 清全部密文（全量清理 CREDENTIALS 作用域，不依赖连接仍存在） |
| `DiagnosticsRepository` | 有界集合；仅 `SyncDiagnostic` 四字段；本地离线可读可清、无上传接口 |

支撑类型：`SyncUiState`/`SyncTrigger`/`SyncRunResult`/`SyncRoundSnapshot`/`RemoteRecord`/`RemoteEntityPayload`/`RemoteApplyOutcome`/`RemoteAck`/`PurgeOutcome`、`TransportResult`/`RemoteEntitySet`/`RemoteResourceStat`/`RemoteResourceRef`/`RemoteResourceContent`/`RemotePayload`/`RemoteWriteAck`/`RemoteDeleteAck`/`ConnectionVerification`、`CredentialMaterial`。

### 2.8 `core/contracts/fake` — 生产语义 fake

| Fake | 语义（可替换生产接口） |
|---|---|
| `FakeLibraryRepository` | 内存实现；写入后 revision 驱动 Flow 观察同一事实；`operationId` 幂等 receipts；`failNext` 可注入失败且不转成功 |
| `FakeSettingsRepository` | 单写者原子更新；`settings` 重发；失败保留旧值 |
| `FakeSnapshotStore` | write→open 往返；缺失/损坏降级不删元数据；`failNext` |
| `FakeSyncEngine` | 真实 single-flight（并发共享一轮）；状态机由结果派生；可注入 round |
| `FakeSyncLocalStore` | 连接隔离；精确 ack（operationId+targetVersion）；无回声 outbox；`failNext` |
| `FakeWebDavClient` | 返回封闭 `TransportResult`；可脚本化 listing/fetch、可注入失败 |
| `FakeCredentialStore` | 仅内存持有（不持久化明文）；可注入解密失败 |
| `FakeDiagnosticsRepository` | 有界；仅四字段；`failNext` |

## 3. 变更流程（MUST）

1. **同步修改四处**：任何契约语义变更 MUST 在同一变更内同步更新 **消费方（UI/调用方）+ fake + 生产实现 + golden fixtures + 测试**；缺一不合入。
2. **双人评审**：契约变更由成员A 起草/实现、成员B 评审并签字；涉及规格语义的先评审规格修订（见 [development-workflow.md](development-workflow.md) §6）。
3. **契约先于功能**：接口/契约基线的改动必须先于依赖它的功能合入。
4. **禁止替代形状**：禁止以字符串键值包替代参数对象；接口演进优先「只添加新方法与可选结果」。

### 3.1 版本化与兼容性规则

- **同主版本（schemaVersion=1）内**：只允许**新增可选字段**；未知可选字段忽略；**必需字段不可缺失、不可借默认值掩盖**；已有字段语义与类型不得更改。
- **不兼容变更**：字段删除/重命名/语义变化/类型变化/必需字段新增等一律**升主版本**（`schemaVersion` +1）；遇到未知主版本时**隔离保留**（不应用、不删除、不标完成）。
- **ETag / 版本戳**：ETag opaque 不解析；`VersionStamp` 全序（`modifiedAt → rev → writerId`）不得更改，否则破坏 LWW 一致性。

### 3.2 变更记录（contract-baseline v1 内修正，R14）

本次为复核 #13 的修订，**不改变主版本**（仍 v1、wire schemaVersion=1），仅修正语义实现并清理平行 DTO：

- B-1：`softDeleteFolder` 成员书签上移根级(`folderId=null`)、不级联软删；`restoreBookmark` 无效归属落根级——契约后置 + fake 实现 + 用例。
- B-2：`RemoteRecord` 增加强类型 `RemoteEntityPayload`（Bookmark/Folder/Tag），`applyRemote` 回写授权字段——契约 + fake + 用例。
- B-3：`createFolder` 同父 `nameKey` 冲突返回 `FOLDER_NAME_CONFLICT`——fake + 用例。
- N-1：删除平行 `SaveResult`，`saveBookmark` 唯一结果为 `AppResult<SaveBookmarkOutcome>`。
- N-2/N-3：nameKey 统一为 `NameKey.of`（`lowercase(Locale.ROOT)` + ß/连字/词尾 sigma 折叠），fixtures 增补 `Straße`、`ﬁle`、`ﬀ` 边界用例。
- **W6-R14-1（任务 #26，用户已批准的最小扩展）**：`TransportResult` 增加 `responseHeaders: Map<String,String>`（默认 `emptyMap`，既有构造/用法源兼容）；**仅暴露白名单响应头**（`retry-after`/`etag`/`last-modified`/`content-type`/`content-length`），由 `core/network/ResponseHeaders.exposed` 过滤。`OkHttpWebDavClient` 从 OkHttp 响应头填充、`FakeWebDavClient` 支持注入失败响应头；`WebDavSyncRoundExecutor.RetryPolicy` 据此精确读取 `Retry-After`（≤5s 按值等待、>5s 早停）。**不暴露/不记录**正文、URL、账号、认证头、Cookie。仍为 contract-baseline v1（主版本不变）；需成员B 复核签字（见[development-workflow.md](development-workflow.md) §6）。

## 4. 兼容性契约测试（现状 + 最小补充）

现有 JVM 契约测试（消费方-实现方一致性）：

| 测试文件 | 覆盖 |
|---|---|
| `core/model/CoreModelTest.kt` | 强类型 ID 相等/类型区分/空白拒绝；VersionStamp 全序与 tie-break；NormalizedUrl 合法性；领域派生值；30 天保留常量 |
| `core/model/NameKeyTest.kt` | nameKey trim/空白折叠 + Unicode case fold（ß→ss、连字、Locale.ROOT 确定性） |
| `core/contracts/ErrorModelTest.kt` | AppResult、全错误码 retryable、userMessage 无泄露、错误→UI 状态、SyncCounts 部分完成/负值 |
| `core/contracts/LibraryRepositoryContractTest.kt` | Flow 观察同一事实、operationId 幂等、Existing 返回位置、失败注入、counts、FOLDER_CYCLE、softDeleteFolder 成员上移根级、restoreBookmark 无效归属落根级、createFolder 同父冲突 |
| `core/contracts/SettingsRepositoryContractTest.kt` | 持久化重发、snapshot 默认关、失败保留旧值 |
| `core/contracts/SnapshotStoreContractTest.kt` | write→open、缺失/损坏降级不删、write 失败、remove 清理 |
| `core/contracts/SyncEngineContractTest.kt` | single-flight 合并、counts 真实、AUTH_FAILED 状态 |
| `core/contracts/SyncLocalStoreContractTest.kt` | 精确 ack、无回声 outbox、连接隔离、失败注入、applyRemote 回写授权字段(url/title/tagIds/name) |
| `core/contracts/CredentialStoreContractTest.kt` | 秘密脱敏、内存往返、缺失/解密失败→CREDENTIAL_UNAVAILABLE、清理 |
| `core/contracts/DiagnosticsRepositoryContractTest.kt` | 四字段、容量有界、清空、失败上抛 |
| `core/testing/GoldenFixturesTest.kt`、`WebDavXmlFixturesTest.kt` | 版本化 fixture 结构/期望/白名单/XML 解析 |

最小补充（本任务新增）：`core/contracts/ContractBaselineTest.kt` —— 断言 wire `CURRENT_SCHEMA_VERSION == 1`、8 个 fake 均为对应接口实例（消费方-实现方可替换性）、`AppErrorCode` 与 `OperationKind` 封闭集与冻结一致（防止语义漂移）。

## 5. 文档自检

本文在合入前完成两项自检并记录结果（由成员B 主持复核）：全量 Markdown 内链检查（相对链接目标存在、无死链）；禁用词 grep（仅描述 Android 独立应用，不含其它移动平台框架/构建工具/包格式/运行时组件名称）。

## 6. 待确认

- `OperationReceipt.retentionUntil` 与清理策略待 B-11。
- 线格式的 JSON/XML 具体字段名与 fixture 版本随 `core/testing` fixtures 固化；`@Serializable` 注解与契约层序列化实现留 contracts 序列化任务（不改变本基线类型语义）。
- 若后续需变更上述任何类型/接口/后置条件，按第 3 节流程升版或升主版本。
## 7. 变更记录：collection 3.3–3.4 业务契约（additive，contract-baseline v1 内）

> 状态：`android-collection-reader` tasks 3.3–3.4 契约冻结。**仍为 contract-baseline v1，wire `schemaVersion = 1` 不变。**
> 全部改动是 **additive**：只新增类型 / 新增枚举值 / 加带默认值的字段，保留既有字段语义；不改既有字段语义、不删类型、不升主版本。
> 实现文件：`core/model/{Identity,DomainModels}.kt`、`core/contracts/{LibraryContracts,IntakeContracts,CollectionContracts}.kt`、`core/contracts/fake/*`（sharedTest）、`src/test/resources/fixtures/json/{intake_urls_v1,library_query_v1}.json`。契约测试：`core/contracts/{IntakeContractsTest,CaptureContractsTest,CollectionQueryBatchTest}.kt`。

### 7.1 `core/model` 增量

- `Identity.kt` 新增强类型 ID（LOCAL-ONLY，永不上 wire/导出/诊断）：`DraftId`、`IntakeItemId`、`BatchId`、`DeletionGroupId`。
- `DomainModels.kt` 新增封闭枚举 `ReadState { UNREAD, READ }`；`Bookmark` 追加带默认值字段：`summary: String?=null`、`note: String?=null`、`readState: ReadState=UNREAD`、`starred: Boolean=false`、`archived: Boolean=false`、`titleInitial: String=""`、`titleSortKey: String=""`、`deletionGroupId: String?=null`、`deletedDirectly: Boolean=false`（对齐 `collection-schema.md` §2.1 的 9 个业务列；均 LOCAL-ONLY，不进入 `BookmarkPayload`/outbox/导出/诊断）。
  - 源兼容：所有既有构造点（`EntityMappers`、测试）用命名参数或前 9 位位置参数，不传新字段即取默认值。**已知限制**：生产 `EntityMappers.toModel/toEntity` 暂未映射这些业务列，留待 5.x/6.x 业务写入任务（不改本契约类型语义）。

### 7.2 `core/contracts` 增量

- `LibraryFilter` 扩为封闭智能视图集合：`ALL / UNREAD / STARRED / ARCHIVED / TRASH`（`ALL`/`TRASH` 语义不变；默认活跃视图排除归档与回收站）。
- `LibraryQuery` 追加字段 `folderId: FolderId?=null`、`tagId: TagId?=null`、`queryGeneration: Long=0`；派生只读属性 `smartView`（= `filter`，design 4.2 命名）与 `searchText`（= `search`），及 `hasActiveConditions`。`filter/search/sort` 语义不变。
- `BookmarkSummary` 追加业务只读字段 `readState/starred/archived/summary/titleInitial`（带默认值），供智能视图与状态渲染。
- 新增 `IntakeContracts.kt`（design 3.3 / D03–D06）：`IntakeSource`（MANUAL/BATCH/SHARE/PASTE/EXTERNAL/DRAG 封闭六来源）、`IntakeDraftStatus`、`IntakeValidation`、`IntakeItemOutcome`（NEW/EXISTING/INVALID/FAILED）、`IntakeItem`、`IntakeDraft`、`PrepareIntakeRequest`、`IntakeProgress`、`IntakeOperationIds.forItem(batchId,itemId)`（稳定 operationId 纯函数）、`IntakeUseCases`、`DraftStore`、`LinkCandidate`、`LinkExtractor`、`CaptureKind`、`CaptureRejection`、`CaptureOutcome`（Captured/Pending/Unsupported/Failed/Rejected）、`CaptureUseCase`、`ExtractionCapability`、`ExtractionRequest`、`ExtractedArticle`、`ExtractionProvider`。
- 新增 `CollectionContracts.kt`（design 3.4 / D07–D11）：`SortCursor`、`BatchAction`、`BatchBookmarkCommand`（`selectedIds: Set<BookmarkId>` 只存 ID）、`BatchItemStatus`（NEW/EXISTING/INVALID/FAILED/SKIPPED/APPLIED）、`BatchItemResult`、`BatchOperationReport`（`conserves(inputCount)` 守恒 + 分类计数）、`DeletePreview`、`RestoreCommand`、`RestoreConflict`/`RestoreConflictKind`、`RestoreOutcome`、`TagMergeOutcome`、`TagFilterMigration`、`LibraryQueryReducer.onTagMerged`、`CollectionRepository`（继承 `LibraryRepository`，仅业务扩展，委托同一写入协调器）。

### 7.3 生产语义 fake（`core/contracts/fake/`，sharedTest；替换接口实现）

- 扩展 `FakeLibraryRepository`：业务列映射进 `BookmarkSummary`；新增 `outboxWrites`（写计数，供“确认前零 outbox”断言）与测试辅助 `seedBookmark`/`seedTagAssociation`/`applyGuardedTitle`（D06 版本守卫）/`mutateBookmark`/`snapshot*`/`mutateFolder`/`renameTagEntity`/`mergeTagEntities`/`deleteTagEntity`。
- 新增：`FakeDraftStore`、`FakeLinkExtractor`、`FakeIntakeUseCases`、`FakeCaptureUseCase`、`FakeExtractionProvider`、`FakeCollectionRepository`（委托单个 `FakeLibraryRepository`，体现“同一写入协调器”）。

### 7.4 fixtures

- `json/intake_urls_v1.json`：显式 scheme 提取边界（无 scheme/`javascript:` 拒绝、内容参数保留、CJK 相邻截断、尾标点）+ 规范化期望。
- `json/library_query_v1.json`：数据集 + 智能视图/文件夹/标签/关键词/排序查询 → 期望 id 序列。
- `manifest.json` 增补两条对应条目。

### 7.5 与 design 3.3/3.4 的显式偏差与理由

1. **`LinkExtractor`（而非新 `LinkNormalizer` 接口）**：foundation 已有唯一规范化入口 `core/text/LinkNormalizer`（object，仅 normalize）。为避免平行规范化入口，收笺“只识别显式 http(s)”的扫描另立 `LinkExtractor`，规范化仍委托 foundation `LinkNormalizer`。
2. **`CollectionRepository.observeLibrary` 返回 `Flow<List<BookmarkSummary>>`（非 `PagingData`）**：保持 §1 冻结的 `core/contracts` 纯 Kotlin、无 Paging 依赖边界；keyset `PagingSource` 在 feature 层消费（task 5.4）。
3. **不新增 `AppErrorCode` / `OperationKind` 枚举值**：保持 foundation 封闭集与 `ContractBaselineTest` 不变；收笺输入校验用独立 `IntakeValidation`，capture/merge 复用既有码（`LOCAL_WRITE_FAILED`/`CONDITION_CONFLICT`/`SNAPSHOT_MISSING`/`REPLACE_TAGS` 等）。
4. **`BatchItemStatus` 统一六态**：收笺侧用 NEW/EXISTING/INVALID/FAILED（D05），管理侧用 APPLIED/SKIPPED/FAILED（D10），同一 `BatchOperationReport` 以 per-item 结果表达两类“部分成功守恒”。

### 7.6 双人复核

本次为共享契约（`core/model`、`core/contracts`、fixtures、fake）变更，按第 3 节流程由成员A 起草/实现、**待成员B 后审签字**。兼容性由 `IntakeContractsTest`/`CaptureContractsTest`/`CollectionQueryBatchTest`（消费方+实现方）与既有 `ContractBaselineTest` 共同守护。
## 8. 变更记录：collection 3.5–3.6 阅读与转移契约（additive，contract-baseline v1 内）

> 状态：`android-collection-reader` tasks 3.5–3.6 契约冻结。**仍为 contract-baseline v1，wire `schemaVersion = 1` 不变。**
> 全部改动 **additive**：新增类型 / 带默认值字段；既有字段语义不变、不删类型、不升主版本。
> 实现文件：`core/model/{Identity,DomainModels,SnapshotDocument}.kt`、`core/contracts/{ReaderContracts,TransferContracts}.kt`、`core/contracts/fake/*`（sharedTest）、`src/test/resources/fixtures/json/{snapshot_v1,import_preview_v1,export_manifest_v1,share_lines_v1}.json`。契约测试：`core/contracts/{ReaderContractsTest,TransferContractsTest}.kt`。

### 8.1 `core/model` 增量

- `Identity.kt` 新增 LOCAL-ONLY 强类型 ID：`SnapshotId`、`ImageId`、`VideoId`、`PreviewId`、`ManifestId`。
- `DomainModels.kt`：`ReadingPosition` 追加带默认值锚点字段 `snapshotHash: String?=null`、`blockKey: String?=null`、`blockOrdinal: Int=0`、`textOffset: Int=0`（既有 `locatorType/locatorValue/updatedAt` 语义不变；**位置永不同步/导出/进 outbox**）。
- 新增 `SnapshotDocument.kt`：`SnapshotDocument`（必填 `schemaVersion`/`snapshotId`/`contentHash`，构造即完整快照，`CURRENT_SCHEMA_VERSION=1`）；sealed `ArticleBlock`（Heading/Paragraph/ListBlock/Quote/Image/Video/Unknown，`blockKey` 稳定）；`TextContent`/`TextLink`（`validLinks()` 过滤越界区间、保留文字）/`ImageContent`/`VideoContent`；`object ArticleText`（`of/isMedia/bodyOf`，媒体块返回 null，未知块取 `fallbackText`，用于证明媒体字段不进入字符数/摘要/复制/索引）。

### 8.2 `core/contracts` 增量

- `ReaderContracts.kt`（design 3.4 / D13–D17）：`SnapshotUnavailableReason`(MISSING/CORRUPT/UNSUPPORTED_SCHEMA)、`ReaderAction`、sealed `ReaderState`(Loading/Content/NoSnapshot/Unavailable/Gone，均携带 `bookmarkId`+`generation`；`NoSnapshot` 携带真实可用 [ReaderAction] 集合)、`ReaderRepository`、`SnapshotParser`、`MediaErrorKind`、`ReaderImageRequest`、sealed `ReaderImageState`(Loading/Cached/Hidden/Unavailable)、`ImageRepository`、`ExternalOpenMode`、sealed `ExternalContentTarget`(HttpLink/OriginalPage/PlayPage/Embedded/CustomScheme/**NoVerifiedAction**)、sealed `ExternalOpenOutcome`(Opened/Cancelled/Unsupported/Failed)、`ExternalContentNavigator`、`object ExternalTargetPolicy.isActionable`（`NoVerifiedAction` 无动作 = N）。
- `TransferContracts.kt`（design 3.4 / D18–D21）：`TransferFileFormat`(HTML/JSON) + `TransferFileFormatVersion.CURRENT_JSON_VERSION=1`；`ImportRequest`、`ImportRejection`、`ImportItemStatus`(NEW/MERGED/EXISTING/SKIPPED/INVALID/FAILED)、`ImportItemResult`、`ImportMergePolicy`+`ImportMetadataField`、`ImportFolderReferenceIssue`+kind、`ImportPreview`（含 `sourceFingerprint` 供确认重读、计数守恒）、`ImportProgress`；`ExportRequest`、`ExportManifest`（`expectedVersions`/`rangeGeneration`/`rootFallbackCount`）、sealed `ExportOutcome`(Written/Cancelled/Failed/RangeChanged)、`SafTarget`；sealed `SharePreview`(Single/Batch)、`ShareRequest`、`ShareOutcome`、`object ShareText`(compose/singleTitle)；`DiagnosticReport`；`WipeScope`、`DataWipePreview`、`DataWipeConfirmation`、sealed `DataWipeOutcome`(Completed/Incomplete)、`LocalDataWiper`；`TransferUseCases`；`object ImportPreviewInvariants`/`ExportManifestInvariants`（纯计数守恒）。

### 8.3 生产语义 fake（`core/contracts/fake/`，sharedTest；替换接口实现）

- `FakeSnapshotParser`（可脚本化，失败即不可读、绝不返回部分文档）、`FakeReaderRepository`（按 bookmark 播种 `ReaderState`、本地记录位置、可脚本 retry）、`FakeImageRepository`（状态播种 + 单图 retry）、`FakeExternalContentNavigator`（记录目标；`NoVerifiedAction` 恒返回 `Unsupported`）、`FakeSafTarget`（内存写入、可注入失败）、`FakeTransferUseCases`（默认失败不伪造成功；writeExport 仅在目标写成功后报 Written）、`FakeLocalDataWiper`（全部 scope 清空才 Completed，否则 Incomplete 残留）。

### 8.4 fixtures

- `snapshot_v1`（有序文字/列表/引用 + 图片/视频 + 未知块；期望 `textBody`/`textBlockCount`/`mediaBlockCount`/`validLinkCount`/`blockOrder`）。
- `import_preview_v1`（计数守恒 + 忽略语义标记 + 悬空引用按 skip 安全处理）、`export_manifest_v1`（根级回退披露 + expectedVersions）、`share_lines_v1`（空标题回退 + 批量单行聚合）。manifest.json 增补四条。

### 8.5 关键决策与理由

1. **不新增 `AppErrorCode` / `OperationKind` 值**：阅读/媒体/转移的错误与结果改用契约内封闭类型表达（`SnapshotUnavailableReason` / `MediaErrorKind` / `ExternalOpenOutcome` / `ImportRejection` / `ImportItemStatus` / `ExportOutcome` / `DataWipeOutcome`），仅通用失败复用既有 `AppErrorCode`。**foundation 封闭集与 `ContractBaselineTest` 保持不变**。**例外（经架构 Owner 批准，2026-12-23）**：9.x 转移导入的分类需要独立错误码以区分空态 / 超限 / 不支持的版本 / 坏结构，`AppErrorCode` 新增 `IMPORT_UNSUPPORTED` / `IMPORT_TOO_LARGE` / `IMPORT_EMPTY` / `IMPORT_STRUCTURE_INVALID` / `IMPORT_ITEM_INVALID` 五码，并由 `ContractBaselineTest` 同步期望集；其余封闭集保持不变。
2. **`SnapshotDocument` 置于 `core/model`**：与既有 `ArticleSnapshotMeta` 同层（纯 Kotlin，无 Android 依赖）；完整性在类型构造上强制（`contentHash` 非空、`schemaVersion>0`），不完整/截断不产出本类型（走 `ReaderState.Unavailable`）。
3. **未验证外部目标无动作（N）**：`ExternalContentTarget.NoVerifiedAction` + `ExternalTargetPolicy.isActionable=false` 在类型层表达；导航器对其恒返回 `Unsupported`。
4. **文件 DTO 与远端 wire DTO 分离**：Transfer 模型不引用 `SyncEnvelope`/`BookmarkPayload`/`FolderPayload`/`TagPayload`（`TransferContractsTest.fileDtosAreSeparateFromRemoteWireDtos` 反射断言）。
5. **preview/manifest 确认重读事实**：`ImportPreview.sourceFingerprint`、`ExportManifest.expectedVersions/rangeGeneration` 为确认重读锚点；`ExportOutcome.RangeChanged` 表达范围漂移需重新预览。
6. **HTML/JSON 默认安全分支**：悬空导入 folderId 进 `folderReferenceIssues` 且条目记 SKIPPED，绝不写坏外键或默认落根、不建占位 Folder；`ignoredSemanticMarkerCount` 披露被忽略的 toolbar/unfiled 标记（不回写、不生成标签/类别）。
7. **诊断白名单**：`DiagnosticReport.records: List<SyncDiagnostic>` 仅四字段（result/durationMillis/errorCategory/requestCount），envelope 只加 formatVersion/appVersion/exportedAt（`TransferContractsTest.diagnosticReportKeepsOnlyWhitelistedFields` 反射断言）。
8. **WipeJournal 残留语义**：`WipeScope` 封闭 9 范围；`DataWipeOutcome.Incomplete` 列出剩余 scope（对应 `wipe_journal.remainingScopes`），仅全部清空才 `Completed`；远端默认不删、先断同步（语义由后续实现与 11.x 落实）。

### 8.6 双人复核

本次为共享契约（`core/model`、`core/contracts`、fixtures、fake）变更，按第 3 节流程由成员A 起草/实现、**待成员B 后审签字**。兼容性由 `ReaderContractsTest`/`TransferContractsTest`（消费方+实现方）与既有 `ContractBaselineTest` 共同守护。