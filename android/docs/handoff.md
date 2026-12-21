# 底座 RC 交接包（android-app-foundation，tasks §16.4）

> 状态：任务 #30（成员B-验收RC）交付物，对应 [tasks.md §16.4](../../openspec/changes/android-app-foundation/tasks.md)。
> 平台范围：仅 Android 独立应用（Kotlin / Jetpack Compose / Room / DataStore / OkHttp / Gradle / JUnit4）。
> 受众：后续变更 `android-collection-reader`、`android-ai-companion` 及发布责任人。
> 配套：[contracts.md](contracts.md)、[rc-tracking.md](rc-tracking.md)、[release.md](release.md)、
> [rollback.md](rollback.md)、[change-boundaries.md](change-boundaries.md)、[database-migrations.md](database-migrations.md)、
> [dependency-baseline.md](dependency-baseline.md)、[testing.md](testing.md)。

本交接包冻结本底座 RC 的模型、接口、收据语义、数据库 schema/迁移、golden fixtures、构建产物哈希、已知限制、
回滚责任与发布合规证据索引；后续变更可直接消费，不需要反向修改底座契约（如需变更按 §1.3 流程）。

---

## 1. 冻结模型与接口（contract-baseline v1）

唯一冻结基线清单见 [contracts.md](contracts.md)（contract-baseline v1，wire `schemaVersion = 1`）。要点：

### 1.1 冻结范围

- **`core/model`**：强类型 ID（`BookmarkId`/`FolderId`/`TagId`/`ConnectionId`/`OperationId`/`WriterId`/`ConflictId`/`ETag`
  均为 `@JvmInline value class`）；`VersionStamp`（全序 `modifiedAt → rev → writerId`）；`NormalizedUrl`；`NameKey`；
  `AppErrorCode`（18 码封闭集，英文大写 SNAKE_CASE）；领域实体 `Bookmark/Folder/Tag/BookmarkTag/ArticleSnapshotMeta/
  ReadingPosition`；本机设置 `LocalSettings`；同步模型 `SyncConnection/SyncRecord/Outbox/Tombstone/SyncConflict/
  SnapshotSyncRecord/SyncEnvelope` 等。
- **`core/contracts`**：`AppResult`/`AppError`；`LibraryRepository`/`SettingsRepository`/`SnapshotStore`；
  `SyncEngine`/`SyncLocalStore`/`WebDavClient`/`CredentialStore`/`DiagnosticsRepository`，及其后置条件。
- **`core/contracts/fake`**：8 个生产语义 fake（`FakeLibraryRepository`/`FakeSettingsRepository`/`FakeSnapshotStore`/
  `FakeSyncEngine`/`FakeSyncLocalStore`/`FakeWebDavClient`/`FakeCredentialStore`/`FakeDiagnosticsRepository`），
  只编译进 `src/sharedTest`，**不进 release**（`verifyReleaseNoDebugArtifacts` 断言 APK 无 fake 类）。
- **依赖方向**：`app/feature → core/contracts → core/model`；契约层纯 Kotlin（仅协程 `Flow`/`StateFlow`，不依赖 Android UI/Paging）。

### 1.2 兼容性规则（同主版本）

- `schemaVersion = 1` 内**只允许新增可选字段**；未知可选字段忽略；必需字段不可缺失/不可借默认值掩盖；已有字段语义/类型不得变。
- 不兼容变更（删/改名/语义/类型/必需字段新增）→ **升主版本**；遇未知主版本**隔离保留**（不应用、不删除、不标完成）。
- ETag opaque 不解析；`VersionStamp` 全序不得更改（否则破坏 LWW）。

### 1.3 变更流程（MUST）

契约语义变更须**同一变更内同步更新**「消费方 + fake + 生产实现 + golden fixtures + 测试」；由成员A 起草/实现、成员B 评审
（见 [development-workflow.md](development-workflow.md) §6）。契约先于功能合入。

---

## 2. OperationReceipt 语义（D24）

- **定位**：独立于 outbox，为**所有本地写**提供跨进程幂等「原结果」，以 `operationId` 为主键。
- **字段**：`operationId`、`operationKind`、`requestFingerprint`（规范化命令单向指纹）、`resultSchemaVersion`、
  `resultKind`、`resultPayload`（按 `operationKind` 注册的封闭结果 DTO allowlist）、`completedAt`、`retentionUntil`。
- **不存**：原始正文、凭据、搜索查询、完整命令文本；只存最小结果 allowlist 与单向指纹。
- **事务语义**：同一事务内写领域数据 + 收据 +（可选）outbox；已有完成收据时直接返回首次结果（不重执领域写/不递增版本）；
  同 `operationId` 不同 `requestFingerprint` 返回 `OPERATION_ID_CONFLICT`，不覆盖旧收据。
- **进程恢复**：经 `SavedStateHandle` 的 `operationId` 找回收据返回原结果。
- **不同步/不导出/不进诊断**；清缓存**不删**收据；全量清空本机用户数据时删除全部收据。
- **保留期（B-11 未关闭）**：`retentionUntil` 当前恒写 `null`、**无自动清理任务**（符合「确认前不自动删除完成收据」的
  安全默认态）。保留时长、前台分批清理额度、草稿/未完成 outbox 保护、结果 DTO 兼容范围待 B-11 决策后补实现（见 [rc-tracking.md](rc-tracking.md) §7/§8 G7）。

---

## 3. Room schema 与迁移

- **schema 版本**：**v1**，`exportSchema` 开启；导出文件
  [app/schemas/com.dunodoge.flowpage.core.database.FlowPageDatabase/1.json](../app/schemas/com.dunodoge.flowpage.core.database.FlowPageDatabase/1.json)。
- **表（14 张）**：`bookmarks`、`folders`、`tags`、`bookmark_tags`、`article_snapshot_meta`、`reading_positions`、
  `outbox`、`sync_records`、`sync_conflicts`、`sync_connections`、`snapshot_sync_records`、`tombstones`、
  `operation_receipts`、`purge_journal`。
- **迁移策略**（[database-migrations.md](database-migrations.md)）：Room 禁裸 SQL/禁 destructive fallback；任何 schema 变化必须
  **显式 Migration + 导出新 schema + `MigrationTestHelper` 覆盖**；`versionCode` 前向递增。既有迁移/约束由
  `DatabaseMigrationTest`、`FlowPageDatabaseInstrumentedTest` 设备侧覆盖。
- **关键约束**：`bookmarks.url` 唯一；`folders(parentKey,nameKey)` 唯一（覆盖回收站软删，purge 后释放）；`tags.nameKey` 唯一；
  `tombstones(entityType,entityId)` 全局唯一；外键：`article_snapshot_meta`→`bookmarks`、`bookmark_tags` 双向级联等。

---

## 4. Golden fixtures（版本 1）

- 清单：[app/src/test/resources/fixtures/manifest.json](../app/src/test/resources/fixtures/manifest.json)，`fixtureVersion = "1"`。
- 内容：正常 Bookmark/Folder/Tag 信封；未知可选字段（忽略）；未来主版本 v2（隔离）；缺失/类型错/空 id/负 rev（拒绝）；
  墓碑；412 冲突（LWW）；快照 hash 稳定边界；URL 规范化；nameKey（trim+折叠+casefold，含 `Straße`/连字）；multistatus XML
  （正常/命名空间前缀/损坏/非法 ETag 等）。全部为 `example.com` 占位，**不含真实账号/凭据/正文/隐私**。
- 消费测试：`GoldenFixturesTest`、`WebDavXmlFixturesTest`、`SyncWireCodecTest`、`WebDavSyncRoundExecutorTest`。

---

## 5. 构建产物与哈希（本次 RC）

| 项 | 值 |
|---|---|
| applicationId | `com.dunodoge.flowpage` |
| versionCode / versionName | `1` / `1.0.0` |
| compileSdk / targetSdk / minSdk | 36 / 36 / 26 |
| 签名 APK | `app/build/outputs/apk/release/app-release.apk`（1,900,352 B）SHA-256 `909b9407dc77497d61577fed57cb30a00377d8d77778d932ab42c4b671f5689a` |
| AAB | `app/build/outputs/bundle/release/app-release.aab`（4,400,033 B）SHA-256 `fe17c0ead04ad6c43c12304e8628a96064553c9a86b49f3f36e956fc33e9d3a2` |
| 签名证书 DN | `CN=FlowPage Local Release, OU=FlowPage, O=Dunodoge, L=Local, ST=Local, C=CN`（非 Debug） |

> 哈希随每次构建/依赖变更而变；渠道产物与验收产物哈希须一致（发布签名人核对）。

---

## 6. 已知限制

| ID | 限制 | 说明 |
|---|---|---|
| R1 | 冷启动未达 ≤2s | debug + 软件 GPU 模拟器实测 5.2–6.4s；发布前 release-like + 基准真机复测 |
| R2 | 滚动冻结未测 | 缺 1000 行灌入运行 app 路径；发布前 Perfetto/FrameMetrics 补测 |
| R3 | 无障碍专项未全覆盖 | 200% 字体/读屏/分享/权限全流程未纳入自动化设备矩阵 |
| DEF-1 | Pixel_10 API37 Espresso 不兼容 | `InputManager.getInstance` 反射失败；固定 AVD API≤36 或升级 Espresso |
| G1 | 同步引擎缺 MKCOL 建集合 | 坚果云根 PUT 404、子集合缺失致首同步失败（成员A 修） |
| G2 | 坚果云 PUT 无 ETag 头 | `create()` ack etag 为 null，下一轮可能 412（成员A 补 GET 学 ETag） |
| G3 | 坚果云 DELETE 未强制 If-Match | 条件删除防丢更新失效（成员A 评估修） |
| G4 | 真实限流未触发 | 429/Retry-After 由受控 MockWebServer 覆盖 |
| G5 | 快照上传数据路径未接入 | 开关/文案就绪，传输推迟至 collection 快照能力 |
| G6 | 双模拟器真服务未同跑 | 生产传输层 + 两副本已跑通；设备真服务用例 `Assume` 门控未推凭据 |
| G7 | B-11 未关闭 | OperationReceipt 保留期/清理/DTO 兼容未落定（安全默认不清理） |

> 详情与责任见 [rc-tracking.md](rc-tracking.md) §8；性能口径见 [performance-acceptance.md](performance-acceptance.md)。

---

## 7. 回滚责任

- 遵循 [rollback.md](rollback.md)：**只前向修复**（发布更高 `versionCode`），不降级、不删远端数据、不卸载重装规避。
- **签名密钥与发布放行**：项目 Owner（B-03/B-09）；**数据库迁移**：显式 Migration + 导出新 schema + `MigrationTestHelper`，
  禁 destructive fallback；**同步远端**：修复/回滚绝不删除或重置用户 WebDAV 数据、墓碑、冲突记录。
- 触发即先在分发渠道停止受影响版本分发，再前向修复并重跑全部门禁 + 基准设备冒烟。

---

## 8. 发布合规证据索引

| 证据 | 位置 |
|---|---|
| 发布身份/分流/签名/门禁/产物/许可/备份/支持边界 | [release.md](release.md) §1–§12 |
| 许可 allowlist 与 150 依赖合规 | `verifyDependencyLicenses` PASS（[release.md](release.md) §7） |
| 签名校验（非 Debug） | `verifyReleaseSigning` PASS（[release.md](release.md) §5） |
| 敏感诊断 + 备份禁用 | `verifyNoSensitiveDiagnostics` PASS（[release.md](release.md) §8） |
| release 无 fake | `verifyReleaseNoDebugArtifacts` PASS（[release.md](release.md) §2） |
| 依赖基线/锁定/校验元数据 | [dependency-baseline.md](dependency-baseline.md) §4 |
| 隐私说明 | [privacy.md](privacy.md) |
| 凭据边界 | [credential-boundary.md](credential-boundary.md) |
| RC 追踪矩阵 | [rc-tracking.md](rc-tracking.md) |

---

## 9. 后续变更复用须知（跨变更交接）

1. **直接复用、勿改底座契约**：`core/model`/`core/contracts`/错误模型/DB schema/golden fixtures 为共享冻结件；需要变更时走
   §1.3 流程（四处同步 + 双人评审 + 先规格后契约）。
2. **UI 写入口**：一律经 `LibraryRepository`（或在其末尾 `notify`）；直接调 DAO 不刷新 UI。同步写入口经引擎/`SyncLocalStore`。
3. **同步**：远端记录以 `SyncEnvelope{ schemaVersion, recordType, entityId, rev, modifiedAt, writerId, payload }` 表达；
   `BookmarkTag` 随 Bookmark payload 内嵌 `tagId` 列表；本机专属（`LocalSettings`/`ReadingPosition`/`SyncDiagnostic`/
   `CredentialMaterial`/本地路径）永不出端。
4. **快照**：正文块结构不在本底座定义，由 `android-collection-reader` 阅读契约定义；快照同步传输随后续能力接入（G5）。
5. **测试基座**：JVM 用 `src/test` + `src/sharedTest` fake；设备用 `src/androidTest`（真实 Room/迁移/Compose UI/Keystore/同步）。

---

## 10. 签字（待）

| 角色 | 责任 | 签字人 |
|---|---|---|
| 主实现 A / 质量验收 B | 契约冻结实现/验收 | 成员A / 成员B |
| 隐私说明与发布放行 | B-09 | 项目 Owner |
| 签名密钥保管 | B-03 | 项目 Owner |

> 本交接包以真实门禁与设备/真实服务证据为准（见 [rc-tracking.md](rc-tracking.md) §2/§3）；未通过能力不标支持，缺口如实列 §6。

---

## 11. 文档自检

- **全量 Markdown 内链检查**：本文件相对链接目标均确认存在（`contracts.md`、`rc-tracking.md`、`release.md`、`rollback.md`、
  `change-boundaries.md`、`database-migrations.md`、`dependency-baseline.md`、`testing.md`、`development-workflow.md`、
  `performance-acceptance.md`、`privacy.md`、`credential-boundary.md`、`../app/schemas/.../1.json`、
  `../app/src/test/resources/fixtures/manifest.json`、`../../openspec/changes/android-app-foundation/tasks.md`），无死链。
- **禁用词 grep**：正文仅描述 Android 独立应用，不含其它移动平台的框架、构建工具、包格式或运行时组件名称；扫描零命中。