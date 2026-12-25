# 验证记录：文件交付与 HTML/JSON 导入验收（transfer §9）

> 平台范围：仅 Android 独立应用（Gradle `:app` 单模块，Android Studio JBR 21 构建）。
> 本记录汇总 `android-collection-reader` 第 9 章（SAF 文件交付、HTML/JSON 导入、幂等提交、导入预览 UI）的集成验收，覆盖矩阵 **T01–T09 / T15(导入向) / T19 / T28(导入向) / T30**（design 2.5）。
> 交付经 `android/a/transfer-import-core`（核心层 9.1–9.4）与 `android/a/transfer-import-ui`（9.5–9.6）逐批实现、两轴评审、设备验收后 FF 合并入 `android/foundation-integration`；`main=0fc7042` 始终未动。导出/分享（§10）与设置/同步/诊断/清理（§11）均已完成并验收（见 §10、§11 及文末 §11.8 总验收）；T29 千条性能归 §12。

## 子能力验证记录（证据索引）
- §9.1 SAF 输入网关（内容嗅探/私有副本/上限预检/最小权限）→ `SafImportGateway.kt` + 单测；矩阵 T01/T05/T19
- §9.2 HTML 书签解析（Jsoup DL/DT/H3/A、最深归属、ADD_DATE、同父同名合并、标记仅忽略属性）→ `HtmlBookmarkParser.kt` + `HtmlBookmarkParserTest`（7）；矩阵 T02/T04/T15
- §9.3 JSON 流式解析（`android.util.JsonReader`、版本/必需字段/关系校验、旧版兼容、有界内存）→ `JsonBookmarkParser.kt` + `JsonBookmarkParserInstrumentedTest`；矩阵 T03/T04/T05/T15
- §9.4 幂等提交（默认幂等、ImportMergePolicy、稳定 `import:{previewId}:{itemKey}`、保存点部分成功、ID 重映射、悬空 SKIPPED）→ `ImportCommitCoordinator.kt` + `ImportCommitCoordinatorInstrumentedTest`；矩阵 T06/T07/T08/T28
- §9.5 系统入口（SAF ACTION_OPEN_DOCUMENT / 打开方式 VIEW / 文件分享 SEND）+ 导入预览页 → `AndroidManifest.xml`、`MainActivity.kt`、`ImportScreen.kt`(ImportRoute)、`ImportSourceHolder.kt`；矩阵 T01/T04/T05/T19/T30
- §9.6 预览/合并/进度/结果 UI + ImportViewModel → `ImportUiState.kt`、`ImportViewModel.kt`、`ImportScreen.kt`、`ImportViewModelTest`（9）；矩阵 T06/T07/T08/T28/T30

## 矩阵映射（§9 范围）
| ID | 能力 | 证据 | 状态 |
|---|---|---|---|
| T01 | SAF/打开方式/文件分享直达 HTML/JSON 导入预览；内容嗅探；确认前零写入；不误入收笺 | 三入口接线（Manifest VIEW/SEND + SAF picker）→ 同一 ImportViewModel 管线；设备实测 SAF 选文件进预览零写入；instrumented ImportScreenTest 空态/预览 | ✅ |
| T02 | HTML 还原多级文件夹/最深归属/创建时间；语义标记默认仅忽略属性；同父同名合并；不派生标签 | `HtmlBookmarkParserTest`（多层三级最深、root 书签、ADD_DATE、同父同名合并、toolbar/unfiled 计数、深层仅忽略、普通网页 StructureInvalid、空文件 Empty、长文本/非ASCII/标记字符不截断） | ✅ |
| T03 | JSON 校验版本/必需字段/实体关系；悬空 folderId 可定位；未来版本/整体无效零写入 | `JsonBookmarkParserInstrumentedTest`（FUTURE_VERSION/旧版放行/坏结构/缺 bookmarks/空/关系解析/超限）；`ImportPreviewBuilderTest` 悬空 skipped+issue | ✅ |
| T04 | 空文件/无书签 HTML/无实体 JSON 独立空态，不建空文件夹/Bookmark、不报成功 | parser 返回 EMPTY/STRUCTURE_INVALID；ImportViewModel→Empty/Error，零写入；ImportScreenTest 空态用例 | ✅ |
| T05 | 导入前执行已声明大小/条目上限；超限零写入、近上限不静默截断 | `ImportLimits`（10 MiB / 20000 条）；gateway sizeBytes 预检 + 复制中二次限流；parser maxItems→TOO_LARGE；单测 TOO_LARGE | ✅ |
| T06 | 默认重复导入幂等，复用位置且无额外 rev/outbox | `ImportCommitCoordinatorInstrumentedTest`：同 previewId 二次 confirm 零重复零 rev/outbox；新文件二次导入 URL 去重 EXISTING 零写 | ✅ |
| T07 | 合并预览明确字段数量、只改授权范围、未选不变、悬空不移动 | `ImportMergePolicy`（mergeFolderAssignment/TITLE/NOTE/preserveFileCreatedAt）；默认全 false；instrumented merge 仅改归属不动标题 | ✅ |
| T08 | 新增/合并/已存在/跳过/失败分项，失败可定位重试；悬空新项跳过、不建占位 Folder、不落根 | ImportViewModel per-itemKey 状态汇总守恒；Result 失败清单+重试；coordinator SKIPPED(error=null) 不写 Bookmark/Folder/outbox；instrumented 覆盖 | ✅ |
| T09 | HTML/JSON 导入离线可用，不依赖账号/网络/同步成功 | 导入全程本地解析 + Room 事务写，无网络/连接依赖（authorizedConnections 空亦工作）；设备端到端全程离线 | ✅ |
| T15 | 长文本/换行/非 ASCII/标记符号保真（导入向） | `HtmlBookmarkParserTest` 长文本/非ASCII/HTML标记字符不截断；导出版本见 §10 | ◑ 导入向 ✅，导出向 §10 |
| T19 | 文件交互只访问用户交付 URI；不申请全量存储权限；权限拒绝仍可 SAF | 无新增任何存储权限；`AndroidSafImportGateway` 仅读交付 URI；SecurityException→PERMISSION_DENIED | ✅ |
| T28 | 导入确认前对象变化重新核对范围（导入向） | 预览绑定 sourceFingerprint；confirm 重读事实源、folder 悬空/失败分离；导出版本 §10 | ◑ 导入向 ✅，导出向 §10 |
| T30 | 未支持文件类型/选项/标记保真/分享目标/清理能力无入口 | Manifest 仅声明 text/html·xhtml·json（无 `*/*`）；导入页无未验证选项；导出/分享/清理入口 §10/§11 未实现即无入口 | ✅（§9 范围） |

> T10–T14、T16–T18（导出/分享，§10）与 T20–T27（设置/同步/诊断/清理，§11）均已完成并验收（见 §10/§11 及文末 §11.8 总验收）；T29 千条性能归 §12。

## 门禁与设备证据（§9 最终）
| 项 | 结果 |
|---|---|
| JVM 单测 `:app:testDebugUnitTest` | **667 tests / 0 failures / 0 errors / 0 skipped**（基线 647 + 核心层 10 + ImportViewModelTest 10，含 cancelConfirmStopsFurtherWrites） |
| `:app:lintDebug` | **0 errors / 18 warnings**（均既有依赖/Manifest 类；transfer 新代码 0 告警） |
| `:app:assembleDebug` / `:app:assembleAndroidTest` | **BUILD SUCCESSFUL** |
| 设备 connected（Pixel_Tablet API36）定向 instrumented | **27 tests / 0 失败**（ImportScreenTest Compose + ImportCommitCoordinatorInstrumentedTest + JsonBookmarkParserInstrumentedTest） |
| 平台中立禁用词 grep 自检 | **CLEAN**（android 目录，无跨平台术语） |

### 设备端到端（真实 HTML，Pixel_Tablet；UI 经对齐为设置页内底部 Modal Sheet，非独立页）
导入文件：`bookmarks_test.html`（Netscape 书签，3 层文件夹：Bookmarks bar〔PERSONAL_TOOLBAR_FOLDER=true〕/ Dev / Deep；4 条书签含 ADD_DATE）。

| 步骤 | 观测 | 截图 |
|---|---|---|
| 冷启动主页（空库） | "还没有收藏" | `build/verify/transfer/home.png` |
| 设置页导入入口（sheet 宿主在设置页上下文） | "导入书签文件（HTML/JSON）"+"确认前不会写入任何内容" | `build/verify/transfer/sheet_settings.png` |
| 点"导入书签文件"→ 底部 Modal Sheet 弹出（Idle） | 内容 y≈243 自底部弹出、上方露出设置页；"确认后才会写入本地库；取消不会写入任何内容" | `build/verify/transfer/sheet_open.png` |
| 系统选择器 Downloads | bookmarks_test.html 可见可选 | `build/verify/transfer/docsui.png` |
| sheet 内导入预览（内容嗅探 HTML） | 格式 HTML·版本0；总数4·有效4·无效0；新增4·合并0·已存在0·跳过0；文件夹3·标签0；已忽略1个工具栏语义标记；合并选项默认不改 | `build/verify/transfer/sheet_preview.png` |
| sheet 内确认结果 | 新增4·合并0·已存在0·跳过0·无效0·失败0（共4，守恒） | `build/verify/transfer/sheet_result.png` |
| 列表回读 | "4 条"：Issue Tracker / Compose Guide / Kotlin Docs / Example Alpha（标题+URL 正确，最深归属） | `build/verify/transfer/list_stream.png` |

结论：三入口（设置页按钮 / 系统打开方式 VIEW / 文件分享 SEND）一致进入同一设置页内 Modal Sheet 预览管线；内容嗅探识别真实格式；预览计数守恒、语义标记仅忽略并披露；确认前零写入；确认后分项统计守恒并正确落库多级文件夹与书签；深层书签（Compose Guide 位于 3 层 Deep）归属最深文件夹。

> **UI/IA 对齐（PREFERENCE_16）**：按参考产品 IA 将导入由"独立全屏页"重构为"设置页上下文内底部 Modal Sheet"（Material3 `ModalBottomSheet`，`skipPartiallyExpanded=true` 全屏可滚动；`ImportScreen/ImportViewModel/ImportUiState` 业务逻辑冻结未改，仅换宿主）。系统打开方式/文件分享：冷启动 `startDestination=SETTINGS`、热启动 `navigateTopLevel(SETTINGS)` 后由 SettingsRoute 打开同一 sheet（token 一次性消费）。
> **Major-1 回归修复**：sheet 常驻 SETTINGS entry store，确认写入中关闭会导致"后台无 UI 续写"；已修——Confirming 时 `confirmValueChange` 阻止 Hidden、`onDismissRequest` 忽略关闭（`rememberUpdatedState` 读最新态）；`ImportViewModel` 持 `confirmJob`，`cancelConfirm()/onCleared()` 取消 confirm 流；仅 Idle/Preview/Result 关闭等价取消（确认前零写入）；新增单测 `cancelConfirmStopsFurtherWrites` 覆盖。

## 契约 / schema 影响面
- `AppErrorCode` 新增 5 个封闭码（`IMPORT_UNSUPPORTED`/`IMPORT_TOO_LARGE`/`IMPORT_EMPTY`/`IMPORT_STRUCTURE_INVALID`/`IMPORT_ITEM_INVALID`，共 25 码），`ContractBaselineTest` 同步期望集（未删/未跳过），`AppError` 文案 +5，`AppTokens.feedbackKindFor` +5；`docs/contracts.md` §2.1/§8.5 同步。「不新增 AppErrorCode」决策经架构 Owner 批准于 2026-12-23 加例外（导入分类需独立码区分空态/超限/不支持版本/坏结构）。
- **无 Room schema/表/列变更**；`TransferFileFormat/ImportRequest/ImportPreview/ImportMergePolicy/ImportProgress/TransferUseCases` 等契约语义未改。
- `FeatureDependencies` 增可选字段 `transferUseCases`/`importSourceHolder`（默认 null 兼容，release 不链 fake）。

## §10 流式导出与真实系统分享验收（transfer §10）

> §10.1–10.7 已完成：核心层（`prepareExport`/`writeExport`/`SafExportTarget`/`prepareShare` + HTML/JSON 流式 writer）两轴评审 PASS；UI（`ExportScreen` 设置页内 Modal Sheet、`ShareSheet` + 系统 Sharesheet、详情/批量栏/Reader 分享入口）评审修复 Major 后设备验收。

### 子能力证据
- 10.1 prepareExport（manifest 计数/expectedVersions/rootFallback/空范围）→ `DefaultTransferUseCases` + `ShareAndManifestTest`。
- 10.2 HTML/JSON 流式 writer（分批读、往返保真、悬空落根、无 secrets/位置/诊断）→ `HtmlExportWriter`/`JsonExportWriter`/`ExportWriter` + `ExportWriterTest`。
- 10.3 ACTION_CREATE_DOCUMENT 写（flush/close 才成功、取消/失败可重试）→ `SafExportTarget`；设备实测保存成功。
- 10.4 prepareShare（单条空标题回退/批量单空格单行/确认前复核）→ `DefaultTransferUseCases.prepareShare` + 测试。
- 10.5 导出 UI（设置页内 Modal Sheet、格式/范围/includeTrash、预览、SAF 保存、RangeChanged 重预览、空范围禁用）→ `ExportViewModel`/`ExportScreen` + `ExportViewModelTest`/`ExportScreenTest`。
- 10.6 分享 UI（单条/批量预览、详情/批量栏/Reader 入口、真实 Sharesheet 如实）→ `ShareViewModel`/`ShareSheet` + `ShareViewModelTest`/`ShareSheetTest`。

### 矩阵（§10）
| ID | 能力 | 证据 | 状态 |
|---|---|---|---|
| T09 | HTML/JSON 导出离线可用、不依赖账号/网络/同步 | 本地 Room 读 + 临时文件 + SAF 写，无网络前提 | ✅ |
| T10 | 导出预览明确格式/Bookmark·Folder·Tag/回收站/根级回退；悬空计入不丢弃 | 设备 sheet：书签4·文件夹3·标签0·文件名；VM/测试计数+回退 | ✅ |
| T11 | HTML 含树/根级/时间/无标签偏好/无占位 H3/无 toolbar | 设备导出 4 书签/3 文件夹/层级/ADD_DATE 保真 | ✅ |
| T12 | JSON 元数据/树/标签/状态/悬空 folderId=null/无 secrets·位置·诊断 | `JsonExportWriter` + `ExportWriterTest` | ✅ |
| T13 | 确认时范围复核，计数/版本/Folder 到达消失变化→RangeChanged 零写 | `exportMatchesManifest` + instrumented（folder 到达/删除） | ✅ |
| T14 | SAF 目标完整 flush/close 才成功，取消/失败不报成功、可重试 | `SafExportTarget`；设备 SAVE→Written 621B；失败如实 | ✅ |
| T15 | 长文本/非 ASCII/转义往返保真 | `ExportWriterTest` 往返 | ✅ |
| T16 | 单条分享含链接+标题/摘要，空标题回退 | 设备 sheet：Issue Tracker+链接；VM 测试 title/summary/url | ✅ |
| T17 | 批量非回收站单空格单行聚合 | 批量栏分享入口；`ShareText.compose` + 测试 | ✅ |
| T18 | 分享不可用/失败/取消不显示成功、可重试、本地不变 | 设备系统面板如实「分享启动失败」（不误报成功） | ✅（实机弹窗待真机） |
| T19 | 无全量存储权限，仅交付 URI | 无新增存储权限 | ✅ |
| T28 | 导出/分享确认前对象变化复核 | manifest/expectedVersions/文件夹集合比对；share 确认前重 prepareShare | ✅ |
| T29 | 1000 条导出 ≤5s、关系/回退守恒 | 分批读插桩；千条性能归 §12 | ◑ §12 专项 |
| T30 | 未支持格式/无目标/清理无入口 | 导出仅 HTML/JSON；分享无目标时如实失败 | ✅ |

### 门禁与设备证据（§10）
| 项 | 结果 |
|---|---|
| JVM 单测 | **689 tests / 0 failures / 0 skipped**（ExportViewModelTest 7、ShareViewModelTest 7、ExportWriterTest 4、ShareAndManifestTest 4 等） |
| lintDebug | **0 error / 18 warning** |
| assembleDebug / assembleAndroidTest | **BUILD SUCCESSFUL** |
| 平台中立 grep | CLEAN |

设备端到端（Pixel_Tablet，真实数据 4 书签/3 文件夹）：
- **导出**：设置页「导出书签」→ 设置页内底部 Modal Sheet（格式 HTML/JSON、含回收站、`书签4·文件夹3·标签0`、文件名 `flowpage-bookmarks-20261223.html`）→ 生成 → SAF `CreateDocument`（Downloads、文件名预填）→ SAVE → 结果「已写入 flowpage-bookmarks-20261223.html（621 字节）」→ 拉取校验 HTML `4 <A HREF> / 3 <H3>`、层级 Bookmarks bar→Dev→Deep→Compose Guide 最深归属、ADD_DATE 保留、无 toolbar 属性。截图：`export_sheet.png` / `export_saf.png` / `export_written.png` / `exported.html`。
- **分享单条**：详情「分享」→ 分享 sheet（`Issue Tracker` + 链接，无标签/归属/诊断）→「分享」→ 系统 Sharesheet 在本模拟器无目标时**如实报「分享启动失败」不误报成功**。截图：`share_sheet.png` / `share_chooser.png`。
- **批量/Reader 入口**：批量选择栏含「分享」；Reader 阅读顶栏含「分享」。截图：`batch_bar.png` / `reader_share.png`。

### §10 契约 / schema 影响
- 未改 core 契约/Room schema/错误码（复用 `CANCELLED`/`PERMISSION_DENIED`/`LOCAL_WRITE_FAILED`）；`DefaultTransferUseCases` 新增带默认值的 `exportTempDir` 注入；`FeatureDependencies` 新增可空 `createExportTarget`/`shareLauncher`（默认 null 兼容，release 不链假实现；AppContainer 注入 `applicationContext.cacheDir` 与真实 SAF/Sharesheet）。

## §11 设置、同步、诊断导出与数据控制（transfer §11，已完成）

> §11.1–§11.7 全部已完成、两轴评审 PASS、设备 connected 通过并合入集成线；§11.8 集成与 30 项矩阵签字见文末「§11.8 转移全 30 项矩阵总验收与签字」。

### 子能力证据（已完成部分）
- §11.1 设置：SettingsViewModel/Screen 真实消费 SettingsRepository，字体/行距/主题/图片开关/每连接元数据授权+快照开关独立、重启保持（并入 foundation，`SettingsViewModelTest`/`SettingsScreenTest`）。
- §11.2 诊断导出+记录：`SyncDiagnosticRecorder`（一轮结果→四字段，requestCount 如实取自 SyncRunResult.contentTransferRequests）→ 记录链路在 AppContainer round 包装（手动+自动同路径单写者）写 `FileDiagnosticsRepository`；`DiagnosticReportBuilder`（空 records→null）、`DiagnosticReportExporter`（envelope+四字段 JSON→SafTarget，Written/Cancelled/Failed 如实）；`DiagnosticsViewModel`+`DiagnosticsSection`（离线列表/空态禁导出/SAF CreateDocument/取消失败如实/失败保留可重试/清除），挂载于同步页。测试：DiagnosticReportTest(8)/SyncDiagnosticRecorderTest(7)/DiagnosticsViewModelTest(6) + canary 正控。
- §11.3 缓存清理：`CacheCleanupPolicy`/`CacheCleaner` allowlist 仅 reader_images 与 flowpage-export-* 及快照 *.tmp，clearCache 走 IO（`LocalDataMaintenance`）。
- §11.4 全量清理：`DefaultLocalDataWiper`（persist STARTED journal→SYNC_CONNECTIONS+CREDENTIALS 断开→awaitSafeBoundary（5s，超时不破坏删除）→ROOM_USER_DATA→SNAPSHOTS→MEDIA→READING_POSITIONS→OUTBOX→DIAGNOSTICS→PREFERENCES→COMPLETED），WipeDao 逐表删保留 wipe_journal、远端零删除、残留=Incomplete+remainingScopes+journal 存活、resume 续清且 AppContainer wipeSettled gate 不自动重连拉回、SyncStatusStore 纳入清理；测试 DefaultLocalDataWiperTest(8)+设备 LocalDataWiperInstrumentedTest(2，故障注入/resume)。
- §11.5 同步页：`SyncViewModel` 只读 engine.state+`SyncStatusStore`（持久化最近时间+四类计数+hasLocalError，重启一致），`SyncScreen` 展示连接/最近同步/进行中禁用/四类计数/本地写错误单独 FeedbackBanner；手动入口走真实 `engine.requestSync` 无假进度。
- §11.6 诊断页：`DiagnosticsSection`/`DiagnosticsViewModel`（离线四字段列表/空态禁导出/SAF 导出/清除）挂同步页；收尾补 200% 字体与读屏 contentDescription、空态禁导出设备测试；无未验证报告类型/上传入口。
- §11.7 数据控制页：`DataControlViewModel`/`DataControlScreen`（设置页「本地数据管理」入口）——清缓存（§11.3 allowlist，独立确认+真实 removedImages/removedTempFiles）与全量清理（LocalDataWiper preview 9 scope 数量+不可恢复+远端默认不删+确认词→execute，Incomplete 列 remainingScopes+重试 resumeIncomplete，有残留永不报完成）两独立入口不混淆；wiper/localData null 时对应区块隐藏（T30）；移除设置页旧内联清缓存入口（单一入口）。

### 矩阵（§11 已完成部分）
| ID | 能力 | 证据 | 状态 |
|---|---|---|---|
| T20 | 设置变更即时生效、图片与快照开关独立、默认不同步 | SettingsViewModel/ScreenTest | ✅ |
| T21 | 同步页真实连接/最近时间/进行中/四类计数，手动触发真实对账 | SyncViewModel/ScreenTest（connected 9/9） | ✅ |
| T22 | 离线/认证/限流/服务/本地错误分别呈现、可重试不阻塞本地 | syncStateLabel 全映射 + hasLocalError + 测试 | ✅ |
| T23 | 诊断离线查看/主动导出/默认不上传/无敏感 | Builder/Exporter canary + DiagnosticsViewModelTest | ✅（SAF 真机保存留 §11.8 专项） |
| T24 | 空诊断不可导出/失败保留/取消不报成功 | 空 records→null + Cancelled/Failed 映射 + 测试 | ✅ |
| T25 | 清除缓存保护收藏/关系/快照/位置/设置/outbox | CacheCleaner allowlist + 设备测试 | ✅ |
| T26 | 全量清理明示数量/不可恢复/远端默认不删并断开同步 | DefaultLocalDataWiper + preview 计数 + 设备测试 | ✅ |
| T27 | 清理失败保留未完成+可重试范围、同步保持断开、重启续清不拉回 | WipeJournal/remainingScopes/resume + wipeSettled gate + 故障注入设备测试 | ✅ |
| T30 | 未支持格式/无目标/清理能力无入口 | 数据控制页 wiper/localData 空隐藏对应区块；诊断空态禁导出；导出仅 HTML/JSON | ✅ |

### 门禁与设备证据（§11 批B/批C/批D）
| 项 | 结果 |
|---|---|
| JVM 单测 | **754 tests / 0 failures / 0 skipped** |
| lintDebug | **0 error / 18 warning** |
| assembleDebug / assembleAndroidTest | **BUILD SUCCESSFUL** |
| connected SyncScreenTest | **9/9 通过（Pixel_Tablet AVD）** |
| connected LocalDataWiperInstrumentedTest | **2/2 通过（Pixel_Tablet AVD，故障注入+resume）** |
| connected DataControlScreenTest | **10/10 通过（Pixel_Tablet AVD）** |
| connected SettingsScreenTest | **2/2 通过（Pixel_Tablet AVD）** |

设备（Pixel_Tablet，cold start）：首页正常；同步页真实显示「连接：未连接 / 最近同步：尚未同步 / 最近结果：无 / 未配置同步 / 立即同步」，诊断区「暂无诊断记录 / 导出诊断 / 清除诊断」。截图：`android/build/verify/groupB/home.png`、`sync.png`、`sync_diag.png`。

### §11 契约 / schema 影响
- 未新增 AppErrorCode（仍 25）/OperationKind（仍 21），ContractBaselineTest 通过；Room schema v5 无迁移；未改 SettingsRepository/LocalSettings 契约（最近同步走独立 `SyncStatusStore`）；诊断报告仅 envelope(formatVersion/appVersion/exportedAt)+四字段 records，无 URL/正文/凭据/查询；`FeatureDependencies` 新增可空 `diagnosticsRepository`/`syncStatusStore`（默认 null，release 不链 fake）；`app/build.gradle.kts` 开启 `buildConfig=true`（供 BuildConfig.VERSION_NAME）。

## 遗留 / 未实现（N，不伪装完成）
1. 系统 Sharesheet 实机弹窗待真机：本模拟器 AVD 无 ACTION_SEND 目标应用，单条分享已确认「如实失败、不误报成功」(T18)；真实设备有分享目标时会弹出 chooser。导出 SAF 保存已设备实测成功（621B 落盘）。
2. §11.8 已汇总 T01–T30 并签字（见文末）。仍存已知 Minor：诊断导出真实 SAF 系统面板拉起为真机手动专项（未 UiAutomator 自动化）、失败轮 requestCount 低估、同会话手动成功→失败内存计数陈旧、MEDIA 设备故障注入为注入式非 OS 级；T29 千条性能归 §12。
3. JSON 导入线格式（`version/folders/tags/bookmarks`）为本变更范围内 envelope，B-06 若冻结不同线格式需联动 parser/规格修订。
4. `PreparedImport` 为进程内 LRU 缓存（上限 16），confirm 依赖“预览→确认同进程”；跨进程重启不恢复（已注释声明）。
5. 普通网页（含 `<dl>` 但无书签）经 core 归为 `IMPORT_STRUCTURE_INVALID`，UI 以 Error（零写入、无确认）呈现，非独立“空态”文案。
6. T29 千条性能（导入预览 ≤3s、HTML/JSON 导出 ≤5s）归 §12 专项。
7. 导入 sheet 在 Confirming（确认写入中）不可下滑/点遮罩关闭（防止后台无 UI 续写）；`cancelConfirm()/onCleared()` 会中断 confirm 流；仅 Idle/Preview/Result 关闭等价取消（确认前零写入）。
8. 导出临时文件以 `ByteArray` 经 `SafTarget.write` 写入（≤1000 条量级内存可接受；超大数据集可后续改流式到 SAF）；`rangeGeneration` 仅透传，范围复核以计数/版本/文件夹集合/回退数全量比对覆盖（T13/T28）。


## §11.8 转移全 30 项矩阵总验收与签字

> 汇总 `transfer.md` §9/§10/§11 三段证据，形成覆盖 design 2.5 全部 T01–T30 的总矩阵。级别按 D02：M（必须交付）/C（条件）/N（未验证不开放入口）。未验证项（T29 千条性能）如实标 ◑ 归 §12，不伪装完成。

### 全 30 项矩阵（T01–T30）
| ID | 能力（摘要） | 证据 | 状态 |
|---|---|---|---|
| T01 | 三入口 SAF/VIEW/SEND 直达 HTML/JSON 导入预览；内容嗅探；确认前零写入 | §9 三入口接线 + 设备 SAF 实测 | ✅ |
| T02 | HTML 多级文件夹/最深归属/创建时间；标记仅忽略；同父同名合并；不派生标签 | `HtmlBookmarkParserTest` | ✅ |
| T03 | JSON 版本/必需字段/关系校验；悬空 folderId 可定位；未知版本零写入 | `JsonBookmarkParserInstrumentedTest`+`ImportPreviewBuilderTest` | ✅ |
| T04 | 空文件/无书签 HTML/无实体 JSON 独立空态、零写入不报成功 | parser EMPTY/STRUCTURE_INVALID + `ImportScreenTest` | ✅ |
| T05 | 导入前置大小/条目上限，超限零写入不静默截断 | `ImportLimits`+gateway/parser 单测 | ✅ |
| T06 | 默认重复导入幂等、复用位置、无额外 rev/outbox | `ImportCommitCoordinatorInstrumentedTest` | ✅ |
| T07 | 合并预览明确字段数量、只改授权范围 | `ImportMergePolicy`+instrumented | ✅ |
| T08 | 新增/合并/已存在/跳过/失败分项，失败可定位重试 | `ImportViewModel`+coordinator instrumented | ✅ |
| T09 | HTML/JSON/诊断导入导出离线可用、不依赖账号/网络 | 全本地解析/写，无网络前提；设备离线端到端 | ✅ |
| T10 | 导出预览明确格式/Bookmark·Folder·Tag/回收站/根级回退 | `ExportViewModelTest`/`ExportScreenTest`+设备 sheet | ✅ |
| T11 | HTML 重建树/根级/创建时间/文件名日期/转义/无占位 H3 | `HtmlExportWriter`+设备导出回读 | ✅ |
| T12 | JSON 元数据/树/标签/状态/悬空 folderId=null/无 secrets·位置·诊断 | `JsonExportWriter`+`ExportWriterTest` | ✅ |
| T13 | 确认时范围复核（计数/版本/Folder 集合）→RangeChanged 零写 | `exportMatchesManifest`+instrumented | ✅ |
| T14 | SAF 目标完整写入/关闭才成功，取消/失败可重试 | `SafExportTarget`+设备 SAVE 621B | ✅ |
| T15 | 长文本/换行/非 ASCII/标记符号往返保真 | `HtmlBookmarkParserTest`+`ExportWriterTest` | ✅ |
| T16 | 单条分享含链接+标题/摘要，空标题回退 | `ShareSheet` 设备+`ShareViewModelTest` | ✅ |
| T17 | 批量非回收站单空格单行完整链接 | `ShareText.compose`+测试+批量栏入口 | ✅ |
| T18 | 分享不可用/失败/取消不显示成功、可重试、本地不变 | 设备如实失败；系统 chooser 待真机 | ✅（chooser 待真机） |
| T19 | 文件交互仅交付 URI、不全量存储权限、拒绝仍 SAF | 无新增存储权限+gateway SecurityException→PERMISSION_DENIED | ✅ |
| T20 | 设置仅真实项立即持久化、图片与快照开关独立、默认不同步 | `SettingsViewModelTest`/`SettingsScreenTest` | ✅ |
| T21 | 同步页真实连接/最近时间/进行中/四类计数、手动真实对账 | `SyncViewModelTest`/`SyncScreenTest`（connected 9/9） | ✅ |
| T22 | 离线/认证/限流/服务/本地错误分别呈现、不阻塞本地 | `syncStateLabel`+hasLocalError+测试 | ✅ |
| T23 | 诊断离线查看/用户主动导出/默认不上传/无敏感 | Builder/Exporter canary+`DiagnosticsViewModelTest` | ✅（SAF 系统面板真机专项） |
| T24 | 空诊断不可导出/失败可重试保留/取消不报成功 | 空 records→null+Cancelled/Failed+测试 | ✅ |
| T25 | 清缓存仅可重建临时文件，收藏/快照/位置/设置/outbox 全保留 | `CacheCleaner` allowlist+`LocalDataMaintenanceInstrumentedTest`+数据控制页 | ✅ |
| T26 | 全量清理明示数量/不可恢复/远端默认不删并断开同步 | `DefaultLocalDataWiper`+preview+设备 | ✅ |
| T27 | 清理失败保留未完成+可重试、同步断开、残留不冒完成 | WipeJournal/resume+wipeSettled gate+故障注入设备 | ✅ |
| T28 | 导入/导出/分享确认前对象变化复核范围 | §9/§10 manifest/fingerprint/expectedVersions | ✅ |
| T29 | 1000 条导入预览≤3s、导出≤5s、关系与回退守恒 | 归 §12 性能专项（本会话未跑千条） | ◑ §12 |
| T30 | 未支持格式/选项/标记保真/分享目标/清理能力无入口 | 全组入口审查（Manifest 限格式、诊断空态禁导出、wiper/localData 空隐藏） | ✅ |

### 专项报告
- **离线可用（T09/T22）**：导入全程本地解析+Room 事务写；导出本地读+临时文件+SAF 写；诊断本地查看/导出，均无网络/账号前提。设备端到端离线可用；同步页离线呈现 OFFLINE 且不阻塞收藏、阅读、导入导出。
- **同步错误（T22）**：`syncStateLabel` 全映射 OFFLINE/AUTH_FAILED/RATE_LIMITED/SERVICE_ERROR；本地写错误（LOCAL_WRITE_FAILED/OPERATION_ID_CONFLICT）经 hasLocalError 单独 FeedbackBanner；手动入口走真实 `engine.requestSync`，无假进度。
- **诊断 canary（T23）**：报告仅 envelope(formatVersion/appVersion/exportedAt)+四字段 records；`DiagnosticReportTest` 注入含 url/token/query 的敏感样本，正控证明检测器非空转、报告解析为 false，绝不写 URL/正文/凭据/查询。
- **清理恢复（T25/T26/T27）**：清缓存 allowlist 仅 reader_images/flowpage-export-*/快照 *.tmp，设备 `LocalDataMaintenanceInstrumentedTest` 4/4 通过；全量清理 WipeJournal 固定顺序、残留=Incomplete+remainingScopes+journal 存活、resume 续清、wipeSettled gate 不自动重连拉回，设备 `LocalDataWiperInstrumentedTest` 2/2（故障注入+resume）通过。

### §11.3 遗留 .tmp 回收设备断言（本次补证）
`LocalDataMaintenanceInstrumentedTest.clearCacheRemovesOnlyMediaAndTempPreservingUserData`（Pixel_Tablet API36，**4/4 通过**）：预置 `filesDir/snapshots/interrupted.tmp-123`、`orphan.txt`、正式 `<id>.txt`、reader_images 媒体、flowpage-export-* 临时；`clearCache()` 后 —— 快照 temp 被回收、正式 `<id>.txt` 与 orphan `.txt` **保留**、收藏/快照 meta/阅读位置/tombstone **全保留**、removedImages≥2 且 removedTempFiles≥2。满足 §11.3「.tmp 回收且不删正式 <id>.txt」遗留验收。

### 门禁与设备证据（§11.8 复跑）
| 项 | 结果 |
|---|---|
| JVM 单测 `:app:testDebugUnitTest` | **754 tests / 0 failures / 0 errors / 0 skipped** |
| `:app:lintDebug` | **0 error / 18 warning** |
| connected `LocalDataMaintenanceInstrumentedTest`（.tmp 取证） | **4/4 通过（Pixel_Tablet AVD）** |
| §11 其余 connected（SyncScreen/Wiper/DataControl/Settings） | 9/9、2/2、10/10、2/2 通过（见 §11 段） |
| 平台中立禁用词 grep | **CLEAN** |

### 双方签字
- 成员A（主实现）：§11.1–§11.7 实现与设备证据已交付（前批逐项签字）。
- 成员B（质量与验收）：两轴评审 §11.1–§11.7 PASS；本 §11.8 全 30 项矩阵与专项报告复核 **PASS**（2026-12-25），按复核意见整改 3 处措辞后 **同意签字**。
- Lead（架构与契约 Owner）：门禁真实性复核通过（单测 754/0、lint 0/18、connected .tmp 4/4，读 XML/报告末行核对）—— **已签字**（2026-12-25）。

> 说明：T29 千条性能为 §12 专项，未在本章跑，保持 ◑（不伪装完成）；T18 系统 Sharesheet chooser 弹窗为真机手动专项（模拟器无 ACTION_SEND 目标），本地数据不变与「不误报成功」已设备验证。

