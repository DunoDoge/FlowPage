# 页面状态（Android 独立应用）

> 状态：草案（对应 [tasks.md 第 5.3 项](../../openspec/changes/android-app-foundation/tasks.md)，契约 [UiState](../../openspec/changes/android-app-foundation/design.md) 与 [contracts.md](contracts.md)、[error-model.md](error-model.md)）。
> 平台范围：仅 Android 独立应用（Kotlin / Jetpack Compose / 契约 fake）。

## 1. 目标

用共享契约 fake（`core/contracts/fake`）驱动**正常内容 / 初始空库 / 筛选无结果 / 可恢复错误 / 非阻塞离线**五类状态；失败时**保留输入与既有内容**；离线浏览与编辑不被登录或网络弹层阻断；任何待处理项不显示为全部成功。

## 2. 状态骨架

页面统一消费封闭的 `UiState<T>`（`core/contracts/UiState.kt`）：

| 状态 | 触发条件 | 展示 |
|---|---|---|
| `Loading` | 首次订阅、尚无结果 | 加载指示（`LoadingState`） |
| `Empty` | 库为空且无筛选 | 初始收笺引导（`EmptyState`） |
| `FilteredEmpty` | 有内容但当前搜索/筛选无结果 | 「当前筛选没有结果」+ 清除筛选（`FilteredEmptyState`） |
| `Offline` | 无本地内容且离线 | 离线说明 + 重试（`OfflineState`） |
| `Content<T>` | 有内容 | 列表；`connectivity=OFFLINE` 或 `nonBlockingError` 以**非阻塞**反馈条叠加 |
| `Error` | 无本地内容且非离线失败 | 用户可理解文案 + 重试（`ErrorState`） |

要点：
- **非阻塞**：`Content` 通过 `connectivity`、`freshness`、`nonBlockingError` 承载离线/软错误，绝不整屏替换已有内容（`error-model.md` §4）。
- **空态区分**：`Empty` 与 `FilteredEmpty` 文案与入口不同。
- **不泄露**：`Error` 只渲染 `AppError.userMessage`（按 code 派生），不显示异常/URL/账号。

## 3. 代码位置

| 职责 | 位置 |
|---|---|
| 纯 reducer `deriveCollectionUiState` 与 `CollectionQueryState` | `feature/collection/CollectionUiState.kt` |
| 收藏 ViewModel（fake 流 + 连通性 + 写失败保留输入） | `feature/collection/CollectionViewModel.kt` |
| 连通性来源（离线开关，可注入） | `feature/common/ConnectivitySource.kt` |
| 状态容器组件 | `core/ui/component/AppStates.kt`、`AppFeedback.kt` |

`CollectionViewModel` 以 `flatMapLatest(query) { combine(observeBookmarks, connectivity, streamError) }` 生成 `StateFlow<UiState>…>`；写路径 `saveDraft()` 在失败时**不清空**草稿字段，成功才清空。

## 4. 用 fake 驱动

`FeatureDependencies.inMemoryFake()` 绑定 `FakeLibraryRepository / FakeSettingsRepository / FakeSyncEngine`：
- 正常/空库：`FakeLibraryRepository` 初始为空即 `Empty`；写入后 `revision` 驱动流刷新为 `Content`。
- 筛选无结果：设置 `search` 或「回收站」筛选后空结果即 `FilteredEmpty`。
- 可恢复错误：读流抛错经 `catch` 映射为错误（无内容→`Error`，有内容→`Content.nonBlockingError`）；写失败经 `failNext` 注入，`saveDraft()` 返回 `Failure` 且保留输入。
- 非阻塞离线：`MutableConnectivitySource` 置 `OFFLINE`，有内容时为 `Content(connectivity=OFFLINE)` + `OfflineBanner`。

fake 不伪造生产结果为成功：`failBookmark`/`failNext` 失败原样返回 `AppResult.Failure`。

## 5. 测试

- JVM `feature/collection/CollectionReducerTest.kt`：五类状态映射。
- JVM `feature/collection/CollectionViewModelTest.kt`：写成功清空草稿、写失败保留草稿且零写入、重复确认仅一行。
- Compose `feature/CollectionScreenStateTest.kt`：空/筛选空/错误/内容渲染，且 200% 字体下主操作仍可见。

## 6. 验证

`./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug`。
## 7. 导入页多态状态（9.5/9.6，设置页内 ModalSheet 承载）

导入不再有独立全屏路由：由 `feature/transfer/ImportScreen.kt` 的 `ImportSheetHost` 作为**设置页上下文内的底部 `ModalBottomSheet`**（`skipPartiallyExpanded=true`、全屏可滚动、`testTag=import.sheet`）承载 `ImportViewModel`、SAF `OpenDocument` 选择器与无状态 `ImportScreen`。设置页按钮与系统打开方式/文件分享（先切 SETTINGS pane 再打开、带 `initialUri`，类似 pendingImportHtml 模式）拉起同一 sheet；关闭 sheet 即取消（零写入）。各阶段用封闭的 `ImportUiState`（`feature/transfer/ImportUiState.kt`）表达，UDF 单一状态源：

| 状态 | 触发条件 | 展示 / 可执行动作 |
|---|---|---|
| `Idle` | 未选择文件（应用内入口初始态） | 选择文件（SAF `OpenDocument`）；返回 |
| `Loading` | 读取并解析私有副本中 | 加载指示（无假进度） |
| `Preview(ImportPreview, options)` | 解析成功且有可导入条目 | 只读计数（格式/版本/总数/有效/无效/新增/已存在/跳过/文件夹/标签）+ 被忽略语义标记说明 + 悬空 folder 引用明细（itemKey/externalFolderId/将跳过）+ 合并选项（归属/TITLE/NOTE/保留创建时间）；确认导入/重新选择/取消 |
| `Confirming(progress)` | 逐项提交中（真实 `ImportProgress` 流） | 进度条 + 已处理/总数；失败项按 itemKey 定位 |
| `Result(ImportResult)` | 流 `done` 后 | 分项计数（守恒，按 itemKey 汇总，retry 不虚高）+ 失败清单（itemKey·错误类别）+ 重试失败项/完成/重新选择 |
| `Empty(failure)` | 空文件/未识别到条目（`IMPORT_EMPTY`） | 空态文案 + 重新选择/返回（零写入） |
| `Error(failure)` | 超限/不支持/坏结构/未来版本/权限拒绝/未知 | 标题 + 可读文案 + 重新选择/返回（零写入，无确认入口） |

要点：
- **确认前零写入**：`Idle/Loading/Preview/Empty/Error` 均不写库；只有 `Confirming` 的逐项事务落库。
- **计数守恒**：`Result` 的分项由 per-itemKey 状态 map 汇总（NEW+MERGED+EXISTING+SKIPPED+INVALID+FAILED == total）；retry 仅更新失败项状态，成功项 replay 原状态，不重复计数。
- **文案不泄露**：仅按封闭 `ImportFailure`/`AppErrorCode` 派生可读文案，不含异常/URL。
- **主线程不做 IO**：`ContentResolver` 查询与文件解析在 IO/work dispatcher，`ImportSourceHolder` 一次性消费后 clear。
- **宿主**：导入 sheet 仅存在于设置页上下文（`SettingsRoute` 持有 `showImportSheet`/`importSession`）；系统入口 `MainActivity → FlowPageApp` 先将导航切到 `Routes.SETTINGS` 再把待处理 `ImportLaunch` 交给 `SettingsRoute` 打开 sheet，冷/热启动均可到达。
- **确认中不可下滑关闭**：`Confirming` 态 `confirmValueChange` 阻止 `SheetValue.Hidden` 且 `onDismissRequest` 忽略关闭，避免“视觉关闭但后台无 UI 继续写”；`ImportViewModel` 持有 `confirmJob`，`cancelConfirm()` 与 `onCleared()` 会取消该 job。仅 `Idle/Preview/Result` 关闭才等价取消（确认前零写入）。
