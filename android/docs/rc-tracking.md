# RC 追踪验收矩阵（android-app-foundation，tasks §16.3）

> 状态：任务 #30（成员B-验收RC）交付物，对应 [tasks.md §16.3](../../openspec/changes/android-app-foundation/tasks.md)。
> 平台范围：仅 Android 独立应用（Kotlin / Jetpack Compose / Room / DataStore / OkHttp / Gradle / JUnit4）。
> 配套：[contracts.md](contracts.md)、[release.md](release.md)、[sync-setup.md](sync-setup.md)、
> [offline-vertical-slice.md](offline-vertical-slice.md)、[performance-acceptance.md](performance-acceptance.md)、
> [error-model.md](error-model.md)、[handoff.md](handoff.md)。
> 门禁证据：本文件所有门禁命令均在 `android/` 下真实执行，结果见 §2；真实坚果云服务见 §3。

本矩阵把三份规格（[android-app-shell](../../openspec/changes/android-app-foundation/specs/android-app-shell/spec.md)、
[android-local-library](../../openspec/changes/android-app-foundation/specs/android-local-library/spec.md)、
[android-webdav-sync](../../openspec/changes/android-app-foundation/specs/android-webdav-sync/spec.md)）的
**全部 Requirement / Scenario** 逐条映射到实现、测试与证据，并给出状态。状态口径：

- ✅ 已实现且有可复现自动化测试证据；
- ⚠️ 已实现但证据为部分覆盖 / 已知风险（见 §6）；
- ⛔ 未实现或按设计推迟（见 §6，需后续变更或成员A 补齐）。

---

## 1. 环境

| 项 | 值 |
|---|---|
| 构建 JDK | Android Studio JBR 21.0.10（`JAVA_HOME` 指向该 JBR，`kotlin.jvmToolchain(21)`） |
| Android SDK | `ANDROID_HOME=C:\Users\pinow\AppData\Local\Android\Sdk`；platforms 36；build-tools 36.0.0 |
| 设备 | 模拟器 `Pixel_Tablet`（Android 16 / API 36，2560x1600）；`Pixel_10`（API 37，Espresso 已知不兼容，见 §6 DEF-1） |
| 构建类型 | Debug + Release（R8 + 资源压缩 + 正式本地 keystore 签名） |

---

## 2. 门禁真实结果（逐命令）

| # | 命令 | 结果 |
|---|---|---|
| 1 | `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:assembleAndroidTest` | **BUILD SUCCESSFUL**；Debug 单测 **202 用例 / 0 失败**（46 套件）；`lintDebug` **0 error / 18 warning**；androidTest APK 组装通过 |
| 2 | `./gradlew :app:lintRelease :app:testReleaseUnitTest :app:assembleRelease` | **BUILD SUCCESSFUL**；Release 单测 **202 用例 / 0 失败**；`lintRelease` **0 error / 18 warning**；签名 release APK 产出（1,900,352 B） |
| 3 | `./gradlew verifyReleaseCompliance` | **BUILD SUCCESSFUL**：`verifyDependencyLicenses`（150 个 release 运行时依赖合规）/ `verifyReleaseSigning`（apksigner 退出码 0，证书 `CN=FlowPage Local Release`，非 Debug）/ `verifyNoSensitiveDiagnostics` / `verifyReleaseNoDebugArtifacts` 四项全 PASS |
| 4 | `./gradlew :app:bundleRelease` | **BUILD SUCCESSFUL**；AAB 产出（4,400,033 B） |
| 5 | `./gradlew :app:connectedDebugAndroidTest`（Pixel_Tablet API36） | **BUILD SUCCESSFUL**；设备套件 **59 用例 / 0 失败 / 1 跳过**（跳过项为真实服务设备用例，未推凭据，见 §3.4） |

> 门禁日志（会话产物，位于 `android/build/verify/`，不入库）：`gate_debug_final.log`、`gate_release_final.log`、`gate_compliance_final.log`、`connected_tablet_final3.log`。

### 2.1 构建产物哈希（§16.4 交接冻结）

| 产物 | 大小 | SHA-256 |
|---|---|---|
| 签名 APK `app-release.apk` | 1,900,352 B | `909b9407dc77497d61577fed57cb30a00377d8d77778d932ab42c4b671f5689a` |
| AAB `app-release.aab` | 4,400,033 B | `fe17c0ead04ad6c43c12304e8628a96064553c9a86b49f3f36e956fc33e9d3a2` |

> 哈希随每次构建/依赖变更而变；以发布当次 `sha256sum` 为准并登记发布记录。

---

## 3. 真实坚果云双端 RC 验收（§16.2）

凭据从本地凭据文件**仅运行时内存读取**（绝不写入仓库/日志/文档/测试源码/对话）；临时联调脚本已删除。

### 3.1 方法

用生产 `OkHttpWebDavClient`（真实 OkHttp 传输 + 真实 Basic Auth）对真实坚果云端点 `https://dav.jianguoyun.com/dav/`
执行：只读验证（PROPFIND `Depth:0`）→ 在 MKCOL 隔离子集合内做条件写（`If-None-Match`）/ 跨副本增量下载 /
条件更新（`If-Match`）/ 过期 ETag 冲突（412）/ 条件删除，并逐操作计数请求。两副本 A、B 使用**相互独立的本地状态与
独立 HTTP 客户端**，模拟两台设备对同一远端的增量对账与一致性。

### 3.2 真实结果（逐项）

| 项目 | 结果 | 请求计数 |
|---|---|---|
| 只读验证（PROPFIND Depth:0，根） | ✅ SUCCESS（207） | 1 |
| MKCOL 隔离子集合 | ✅ 201 | — |
| 条件创建（`If-None-Match:*`） | ✅ SUCCESS | A=1 |
| 跨副本增量下载（B 读 A 写入内容） | ✅ 字节一致 | B=1 |
| 条件更新（B 携新鲜 ETag）+ A 观测到 v2 | ✅ 两端一致 | A=2 / B=2 |
| 过期 ETag 条件写冲突 | ✅ `CONDITION_CONFLICT`（412） | A=3 |
| 条件删除（过期 `If-Match`） | ⚠️ **服务器仍删除（未强制 If-Match）** | A=4 |
| 两端记录一致性 | ✅ `twoEndConsistent=true` | 合计 A=4 / B=2 |

### 3.3 真实服务兼容性结论（重要）

1. **根目录直接 PUT 返回 404**：坚果云根不可直接建文件，必须在子集合内写；生产同步引擎**没有 MKCOL 建集合**动作
   → 全新账号上 `list(bookmarks/)` 与 `create(bookmarks/<id>.json)` 会失败（见 §6 G1）。
2. **PUT 201 不返回 ETag 头**：创建后 ETag 只能经 `GET` 取得；生产 `create()` 的 `RemoteWriteAck.etag` 为 null
   （见 §6 G2）。
3. **DELETE 未强制 `If-Match`**：过期前置条件仍删除成功（PUT 同条件正确返回 412）→ 条件删除防丢更新在坚果云上不生效
   （见 §6 G3）。
4. 限流（429/Retry-After）在低流量真实调用中**未触发**；机制由受控 MockWebServer（`RetryPolicyTest`、
   `WebDavRetryAfterContractTest`、`SyncReconcilePerformanceTest.rateLimitWaitIsMeasuredSeparately`）覆盖（见 §6 G4）。
5. 快照开关默认关 + E2EE 文案由 `SyncSetupPresentationTest`（`e2eeBoundaryNotice` 明示「不等于内容端到端加密」）与
   `SyncSetupSectionTest` 覆盖；**快照实际传输尚未接入对账轮**（见 §6 G5）。

### 3.4 设备维度说明

真实服务在**生产传输层 + 两副本**上跑通（上表）；设备侧新增 `JianguoYunRealServiceDeviceTest`（真实 Keystore +
真实端点，读设备 `filesDir` 凭据），在未推凭据时 `Assume` 跳过（`connectedDebugAndroidTest` 1 跳过即此项），
因此**「模拟器双端真实服务」未在两台模拟器同时跑**，列为 RC 缺口（见 §6 G6）——但同步配置 UI、`SyncConnectionStore`、
真实引擎装配（INTERNET 权限 + `AppContainer` 注入）已由 `SyncSetupSectionTest` / `SyncSetupViewModelTest` /
`SyncConnectionStoreTest` 在设备上验证。

---

## 4. android-app-shell 规格 → 实现 / 测试 / 证据

| # | Requirement / Scenario | 实现 | 测试 / 证据 | 状态 |
|---|---|---|---|---|
| S1 | 独立应用离线启动 / 无网络首次启动 | `MainActivity`、`FlowPageApp`、离线空壳 | `ExampleComposeUiTest`；[offline-vertical-slice.md](offline-vertical-slice.md) §4 STEP01（飞行模式冷启动空态） | ✅ |
| S2 | 一级目的地导航 / 往返保留状态 | `FlowPageApp` `NavHost` + `saveState/restoreState` | `FlowPageAppNavigationTest.switchesBetweenTopLevelDestinations` | ✅ |
| S3 | Android 返回层级 / 逐层返回 | Navigation Compose 历史栈、无根级拦截 | `FlowPageAppNavigationTest.systemBackFromDestinationReturnsToStart` | ✅ |
| S4 | 语义设计 tokens 一致性 | `core/ui/theme`、`AppTheme` tokens | `AppTokensTest` | ✅ |
| S5 | 正常内容状态 / 正常加载本地收藏 | `CollectionRoute` + reducer | `CollectionReducerTest`、`CollectionScreenStateTest`、`CollectionRoomIntegrationTest` | ✅ |
| S6 | 空状态区分与引导 / 筛选无结果可退出 | `UiState.Empty/FilteredEmpty` | `CollectionScreenStateTest`、`ErrorModelTest`（状态映射） | ✅ |
| S7 | 错误状态可恢复 / 保存失败仍可重试 | `ErrorModel`、`FeedbackBanner` | `ErrorModelTest`、`SettingsScreenTest` | ✅ |
| S8 | 离线状态不阻塞本地任务 / 离线浏览与编辑 | `UiState.Content(connectivity)` | `ErrorModelTest`（离线→非阻塞）、[offline-vertical-slice.md](offline-vertical-slice.md) §4 | ✅ |
| S9 | 接收 Android 系统分享 / 分享链接需经确认 | `ShareIntakeRoute`/`ShareIntakeViewModel` | `ShareIntakeViewModelTest`、`SharePayloadTest`；[release.md](release.md) §5.1 分享入口冒烟 | ✅ |
| S10 | 发起 Android 系统分享 / 分享收藏链接 | `ShareOut`（`core` 分享出口） | `SharePayloadTest` | ✅ |
| S11 | 权限按操作请求 / 首次启动无无关权限请求 | `PermissionGateway.foundation()` | `PermissionGatewayTest`；`AndroidManifest` 仅声明 `INTERNET`（普通权限，非运行时） | ✅ |
| S12 | 权限拒绝后的功能降级 / 拒绝可选权限后继续使用 | `PermissionGateway` 降级 | `PermissionGatewayTest` | ✅ |
| S13 | 无障碍语义与焦点 / 读屏完成目的地切换 | Compose semantics、`core/ui/semantics` | `FlowPageAppNavigationTest`（语义定位）、[accessibility.md](accessibility.md) | ⚠️ 仅语义级覆盖，读屏专项见 R3 |
| S14 | 触控目标可命中 / 小屏点击高风险操作 | tokens 最小触控尺寸 | `AppTokensTest`；[accessibility.md](accessibility.md) | ⚠️ 见 R3 |
| S15 | 系统字体放大适配 / 大字体完成核心任务 | Compose 字体缩放 | — | ⛔ 200% 字体未纳入自动化（R3） |
| S16 | Android 兼容性基线 / 支持矩阵核心流程一致 | minSdk 26 / target 36 | [release.md](release.md) §9；设备矩阵 Pixel_10/Pixel_Tablet（[performance-acceptance.md](performance-acceptance.md) §5） | ✅ |
| S17 | 生命周期状态恢复 / 回收后恢复编辑现场 | `SavedStateHandle` | `ShareIntakeViewModelTest`、[lifecycle.md](lifecycle.md) | ✅ |
| S18 | 千条首屏与滚动性能 / 千条数据首屏可用 | Paging + 索引查询 | `PerformanceQueriesInstrumentedTest`；[performance-acceptance.md](performance-acceptance.md) §3/§4（R1/R2） | ⚠️ 查询达标；冷启动/滚动见 R1/R2 |

---

## 5. android-local-library 规格 → 实现 / 测试 / 证据

| # | Requirement / Scenario | 实现 | 测试 / 证据 | 状态 |
|---|---|---|---|---|
| L1 | 本地数据库为唯一事实源 / 远端未落库不显示已保存 | Room 版本化 schema、`RoomLibraryRepository` | `LibraryRepositoryContractTest`、`LibraryRepositoryInstrumentedTest`、`DatabaseMigrationTest` | ✅ |
| L2 | 统一写入语义 / 不同入口修改结果一致 | `LibraryWriteCoordinator` 单事务 | `LibraryRepositoryContractTest`、`LibraryRepositoryInstrumentedTest` | ✅ |
| L3 | 多记录写入原子性 / 写入中断无半成品 | 单事务 + `OperationReceipt` | `LibraryRepositoryInstrumentedTest`（失败零收据/零半成品） | ✅ |
| L4 | 写入后跨界面一致刷新 / 移动后计数同步 | Flow 观察同一事实 | `LibraryRepositoryContractTest`（Flow 一致）、`CollectionRoomIntegrationTest` | ✅ |
| L5 | 规范化链接去重 / 重复收藏已有链接 | `LinkNormalizer`、`url` 唯一索引 | `LinkNormalizerTest`、`LibraryRepositoryContractTest`（Existing 返回位置） | ✅ |
| L6 | 文件夹树与书签归属 / 未分组保持可见 | `Folder` 单父树、`parentKey` 哨兵 | `LibraryRepositoryInstrumentedTest`、`FlowPageDatabaseInstrumentedTest` | ✅ |
| L7 | 同父文件夹名称唯一 / 同父重名被拒 | `NameKey` + `(parentKey,nameKey)` 唯一索引 | `NameKeyTest`、`FlowPageDatabaseInstrumentedTest` | ✅ |
| L8 | 文件夹禁止循环归属 / 移入子孙被拒 | `FOLDER_CYCLE` 校验 | `LibraryRepositoryContractTest` | ✅ |
| L9 | 标签多对多关联与去重 / 重复添加同名标签 | `BookmarkTag`、`NameKey` | `LibraryRepositoryInstrumentedTest` | ✅ |
| L10 | 本机设置持久化 / 重启保留阅读偏好 | `PreferencesSettingsRepository`（DataStore 单写者） | `PreferencesSettingsRepositoryTest`、`SettingsRepositoryContractTest` | ✅ |
| L11 | 正文快照缺失降级 / 快照损坏不丢收藏 | `RoomSnapshotStore` | `SnapshotStoreContractTest`、`SnapshotStoreInstrumentedTest`（已修 D1） | ✅ |
| L12 | 缓存清理保护用户数据 / 清理后数据仍在 | `LocalDataMaintenance.clearCache` | `LocalDataMaintenanceInstrumentedTest`、`SettingsScreenTest` | ✅ |
| L13 | 阅读位置本机恢复 / 重启后继续阅读 | `ReadingPositionRepository` | `LocalDataMaintenanceInstrumentedTest`、[local-data-lifecycle.md](local-data-lifecycle.md) | ✅ |
| L14 | 离线写入即时生效 / 飞行模式完成整理 | 本地即写 | [offline-vertical-slice.md](offline-vertical-slice.md) §4（飞行模式新增/编辑） | ✅ |
| L15 | 回收站保留与恢复 / 保留期内恢复关系 | 软删 30 天 + 恢复落根（B-06） | `LibraryRepositoryInstrumentedTest` | ✅ |
| L16 | 彻底删除清理派生数据 / 到期清理无正文残留 | Tombstone + PurgeJournal | `LibraryRepositoryInstrumentedTest`（墓碑+日志+到期清理）、`SnapshotStoreInstrumentedTest` | ✅ |
| L17 | 当前详情随事实源消失腾空 / 删除时切换不受旧响应影响 | `CollectionRoomIntegrationTest` | `CollectionRoomIntegrationTest`（删除→恢复、详情腾空） | ✅ |
| L18 | 迟到文件夹引用容忍 / 收藏先于文件夹到达 | 保留未知 `folderId`、JOIN 归位 | `RoomSyncLocalStoreTest.applyRemoteWritesEntityWithoutEchoOutbox`、`LibraryRepositoryInstrumentedTest` | ✅ |
| L19 | 千条本地读写性能 / 千条查询与保存 | 索引 + Paging | `PerformanceQueriesInstrumentedTest`、`PerformanceDatasetTest`；[performance-acceptance.md](performance-acceptance.md) §3 | ✅ |

---

## 6. android-webdav-sync 规格 → 实现 / 测试 / 证据

| # | Requirement / Scenario | 实现 | 测试 / 证据 | 状态 |
|---|---|---|---|---|
| W1 | 坚果云作为首个认证服务 / 首次打开同步配置 | `SyncSetupRoute`/`SyncSetupViewModel`、`SyncConnectionStore` | `SyncSetupSectionTest`、`SyncSetupViewModelTest`、`SyncConnectionStoreTest`、[sync-setup.md](sync-setup.md) | ✅ |
| W2 | 连接验证结果真实 / 凭据无效不上传 | `verifyAndSave`（Depth:0，失败清除密文） | `SyncConnectionStoreTest`、`SyncSetupViewModelTest.verifyRejectedDoesNotPersistNorMarkVerified`；§3 真实服务只读验证 | ✅ |
| W3 | Android Keystore 保护凭据 / 无明文凭据 | `KeystoreCredentialStore`（AES/GCM） | `KeystoreCredentialStoreTest`、`CredentialStoreContractTest`、[credential-boundary.md](credential-boundary.md) | ✅ |
| W4 | 明示内容未采用 E2EE / 开启前看到加密边界 | `e2eeBoundaryNotice()` | `SyncSetupPresentationTest`、`SyncSetupSectionTest` | ✅ |
| W5 | 授权收藏元数据双向对账 / 标题变更可同步 | `WebDavSyncRoundExecutor`、`SyncWireCodec` | `WebDavSyncRoundExecutorTest`、`SyncWireCodecTest`、`GoldenFixturesTest`；§3 真实增量上传/下载 | ✅ |
| W6 | 手动同步立即可见 / 连续点击只执行一轮 | `DefaultSyncEngine` single-flight | `SyncEngineContractTest`、`DefaultSyncEngineTest` | ✅ |
| W7 | 自动同步仅限前台 / 后台无自动同步 | `SyncTriggers`（前台 ON_START） | `DefaultSyncEngineTest`、[sync-states.md](sync-states.md) | ✅ |
| W8 | 离线 outbox 持久化 / 断网重启继续保留 | `Outbox`（Room） | `RoomSyncLocalStoreTest`、`LibraryRepositoryInstrumentedTest`（outbox 仅授权写） | ✅ |
| W9 | outbox 按确认完成 / 部分成功后续传 | `acknowledge`（operationId+targetVersion 精确） | `RoomSyncLocalStoreTest.acknowledgeRequiresExactTargetVersion`、`SyncLocalStoreContractTest` | ✅ |
| W10 | 同步连接状态分类 / 限流与认证可区分 | `SyncUiState` 映射 | `DefaultSyncEngineTest`、`ErrorModelTest`、[sync-states.md](sync-states.md) | ✅ |
| W11 | 连接状态与本地数据隔离 / 服务异常不影响本地 | 连接隔离 | `RoomSyncLocalStoreTest`（连接隔离）、`SyncLocalStoreContractTest` | ✅ |
| W12 | ETag 与 rev 增量对账 / 无变化不重复传输 | ETag 比对 + VersionStamp | `WebDavSyncRoundExecutorTest`、`SyncReconcilePerformanceTest`（无变化内容 GET=0）；§3 | ✅ |
| W13 | 远端写入采用条件写 / 远端版本已变化停止覆盖 | `If-Match`/`If-None-Match` | `OkHttpWebDavClientTest`、`WebDavSyncRoundExecutorTest`；§3 真实 412 | ⚠️ 坚果云 DELETE 未强制 If-Match（G3） |
| W14 | 冲突按整记录 LWW 收敛 / 两端并发得到同一版本 | `reconcileConflict` LWW | `WebDavSyncRoundExecutorTest`、`WebDavXmlFixturesTest` | ✅ |
| W15 | 冲突记录本机可查询 / 条件写冲突留裁决 | `SyncConflict` | `WebDavSyncRoundExecutorTest`、`SyncLocalStoreContractTest` | ✅ |
| W16 | 墓碑防止删除后复活 / 旧设备迟到上传不复活 | `tombstonePhase` | `WebDavSyncRoundExecutorTest`、`LibraryRepositoryInstrumentedTest`（墓碑） | ✅ |
| W17 | 同步结果如实报告 / 部分完成不冒充成功 | `SyncRunResult/SyncCounts` | `SyncEngineContractTest`（counts 真实）、`ErrorModelTest`（部分完成不虚增） | ✅ |
| W18 | 瞬时失败有界重试 / 长等待提示不被无限遵守 | `RetryPolicy`（≤5s Retry-After、早停） | `RetryPolicyTest`、`WebDavRetryAfterContractTest` | ✅ |
| W19 | 认证失败停止写入且不重试 / 凭据失效不丢待同步 | 401/403 终止态 | `WebDavSyncRoundExecutorTest`、`DefaultSyncEngineTest` | ✅ |
| W20 | 持续限流降速与早停 / 有限时间结束 | `RetryPolicy` 早停 | `RetryPolicyTest`、`SyncReconcilePerformanceTest.rateLimitWaitIsMeasuredSeparately` | ✅（受控 MockWebServer） |
| W21 | 正文快照同步默认关闭 / 默认设置零快照流量 | `snapshotSyncEnabled` 默认 false | `SyncSetupPresentationTest`（默认关文案）、`SettingsRepositoryContractTest`（默认 false） | ⚠️ 默认零流量成立，但见 G5 |
| W22 | 正文快照增量上传 / 未变化快照零内容传输 | 未接入对账轮 | — | ⛔ 快照上传数据路径未实现（G5，推迟至 collection 能力） |
| W23 | 正文快照本地优先 / 两端快照不同互不覆盖 | 本地优先（设计 D17） | 契约层无覆盖路径（未接入） | ⛔ 随 G5 |
| W24 | 阅读位置不参与同步 / 快照同步不含阅读位置 | `ReadingPosition` 本地专属、不进 payload | `SyncWireCodecTest`、`GoldenFixturesTest`（白名单断言不含本机专属字段） | ✅ |
| W25 | 本地匿名诊断 / 离线查看诊断无敏感内容 | `FileDiagnosticsRepository`（四字段） | `DiagnosticsRepositoryContractTest`、`DiagnosticsCanaryTest`、`FileDiagnosticsRepositoryTest` | ✅ |
| W26 | 千条同步性能与增量验收 / 首次与无变更增量对账 | `WebDavSyncRoundExecutor` | `SyncReconcilePerformanceTest`、`SyncReconcilePerformanceTest`（1000 条首轮/无变化）；[performance-acceptance.md](performance-acceptance.md) §3.3 | ✅ |
| W27 | （Purpose 边界）授权字段白名单 / 本机专属永不出端 | `SyncEnvelope` 白名单 | `GoldenFixturesTest`、`ContractBaselineTest`、`SyncWireCodecTest` | ✅ |

---

## 7. B-01～B-11 阻塞项关闭核对

| 决策 | 结论 | 证据 |
|---|---|---|
| B-01 SDK/JDK/AGP/Kotlin 基线 | ✅ 关闭 | [dependency-baseline.md](dependency-baseline.md) §1；[release.md](release.md) §1（36/36/26、JDK 21） |
| B-02 设置事实源（DataStore vs Room） | ✅ 关闭 | [decisions/b-02-b-04-b-05-b-06.md](decisions/b-02-b-04-b-05-b-06.md) §2；`SettingsRepositoryContractTest` |
| B-03 applicationId/版本/签名 | ✅ 关闭 | [release.md](release.md) §1/§3；`verifyReleaseSigning` PASS（非 Debug 证书） |
| B-04 双向编辑授权字段 | ✅ 关闭 | [decisions/b-02-b-04-b-05-b-06.md](decisions/b-02-b-04-b-05-b-06.md) §3；`SyncWireCodecTest`、`GoldenFixturesTest` |
| B-05 golden fixtures 线格式 | ✅ 关闭 | 同上 §4；`GoldenFixturesTest`、`WebDavXmlFixturesTest`、`ContractBaselineTest`（schemaVersion=1） |
| B-06 删除与墓碑语义 | ✅ 关闭 | 同上 §5；`LibraryRepositoryInstrumentedTest`、`WebDavSyncRoundExecutorTest` |
| B-07 连接切换/旧 outbox/重新授权 | ✅ 关闭 | [sync-setup.md](sync-setup.md) §3；`RoomSyncLocalStoreTest`（连接隔离） |
| B-08 坚果云账号/服务地址/受控 WebDAV | ✅ 关闭（本次 RC 消费） | §3 真实服务结果 + `MockWebServer` 受控测试 |
| B-09 许可 allowlist / 隐私责任人 | ✅ 关闭 | [release.md](release.md) §7/§13；`verifyDependencyLicenses` PASS |
| B-10 备份/迁移边界 | ✅ 关闭 | [release.md](release.md) §8；`verifyNoSensitiveDiagnostics`（`allowBackup=false`） |
| B-11 OperationReceipt 保留时长/清理/DTO 兼容 | ⚠️ **未正式关闭（安全默认）** | `OperationReceipt.retentionUntil` 恒 `null`、**无自动清理**（[contracts.md](contracts.md) §待确认）；符合 D24「确认前不自动删除完成收据」，但保留策略与前台分批清理、草稿/未完成 outbox 保护、结果 DTO 兼容范围尚未落定（见 G7） |

> 结论：B-01～B-10 有已文档化关闭证据；**B-11 未正式关闭**，当前处于“不自动清理”的安全默认态，列为残余项（G7）。

---

## 8. 残余风险 / 缺口（RC 结论）

| ID | 类型 | 说明 | 处置 / 责任 |
|---|---|---|---|
| R1 | 未达阈值（沿用） | 冷启动 5.2–6.4s > 2s（debug + 软件 GPU 模拟器） | 发布前 release-like + 基准真机复测（[performance-acceptance.md](performance-acceptance.md) §4.1） |
| R2 | 未测（沿用） | 10s 滚动冻结未测（无 1000 行灌入运行 app 路径） | 发布前 Perfetto/FrameMetrics 补测 |
| R3 | 未覆盖（沿用） | 200% 字体、读屏、分享/权限全流程未纳入自动化设备矩阵 | 后续 UI Automator + 人工读屏专项 |
| DEF-1 | 环境/工具（沿用） | Pixel_10 API37 Espresso `InputManager.getInstance` 反射不兼容，Compose UI 自动化失败 | 固定 AVD 到 API≤36 手机镜像或升级 Espresso |
| G1 | 已修复（#31，待真实复验） | 全新账号首同步集合缺失 | 已修复：对账轮前 best-effort 预创建 bookmarks/folders/tags/tombstones 集合（`SyncRoundExecutor`），全门禁绿；真实服务重验建议 owner 本地凭据复跑 |
| G2 | 已修复（#31，待真实复验） | 坚果云 PUT 201 无 ETag | 已修复：create 成功后经 `learnEtag()` 回读 ETag 并记录，避免下轮重复 create；全门禁绿 |
| G3 | 已缓解（#31，服务端限制留存） | 坚果云 DELETE 不强制 If-Match | 已缓解：DELETE 前读取当前 ETag，仅与预期匹配才删（`SyncRoundExecutor` G3 分支），不一致→412 对账不误删；服务端忽略 If-Match 的行为在 webdav-contract.md 记录为已知兼容限制 |
| G4 | 观测限制 | 真实服务低流量未触发 429/Retry-After | 机制由受控 MockWebServer 覆盖；如需真实限流观测需构造高频调用，列为可选 |
| G5 | **功能缺口** | 快照同步开关/文案就绪，但快照上传/拉取数据路径未接入对账轮（`snapshotSyncEnabled` 未被消费） | 按设计推迟至 `android-collection-reader` 快照能力；本底座不虚构正文块 |
| G6 | 验收维度缺口 | 真实服务在“生产传输层 + 两副本”上跑通；**未在两台模拟器同时以 UI 现场配网跑真服务**（凭据安全策略不落设备、`Pixel_10` Espresso 受限） | 如需补：受控环境推凭据后运行 `JianguoYunRealServiceDeviceTest`（已就绪，`Assume` 门控） |
| G7 | 已关闭（#31） | B-11 收据生命周期 | 已实现：OperationReceipt 保留 7 天、前台分批清理 200/次、排除活跃草稿/未完成 outbox、结果 DTO 兼容 1 主版本（`OperationReceiptMaintenance`）；全门禁绿 |

---

## 9. 证据索引

| 证据 | 位置 |
|---|---|
| Debug/Release/合规门禁日志 | 会话产物 `android/build/verify/gate_*_final.log`（不入库） |
| 设备套件结果 | `android/app/build/outputs/androidTest-results/connected/debug/`（会话产物） |
| 真实坚果云结果 | 本文件 §3（脚本已删除；数字已固化于此） |
| 离线竖切 | [offline-vertical-slice.md](offline-vertical-slice.md) |
| 性能验收 | [performance-acceptance.md](performance-acceptance.md) |
| 同步配置 | [sync-setup.md](sync-setup.md) |
| 发布合规 | [release.md](release.md) |
| 契约基线 | [contracts.md](contracts.md) |

---

## 10. 文档自检

- **全量 Markdown 内链检查**：本文件所有相对链接目标均已确认存在（`contracts.md`、`release.md`、`sync-setup.md`、
  `offline-vertical-slice.md`、`performance-acceptance.md`、`error-model.md`、`handoff.md`、`accessibility.md`、
  `lifecycle.md`、`local-data-lifecycle.md`、`credential-boundary.md`、`sync-states.md`、`decisions/b-02-b-04-b-05-b-06.md`、
  `../openspec/changes/android-app-foundation/{tasks.md,specs/*/spec.md}`），无死链。
- **禁用词 grep**：正文仅描述 Android 独立应用（Kotlin / Jetpack Compose / Room / DataStore / OkHttp / Gradle / JUnit4 /
  Espresso / AndroidX Test / WebDAV / 坚果云），不含其它移动平台的框架、构建工具、包格式或运行时组件名称；扫描零命中。