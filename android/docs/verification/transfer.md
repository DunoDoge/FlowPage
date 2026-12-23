# 验证记录：文件交付与 HTML/JSON 导入验收（transfer §9）

> 平台范围：仅 Android 独立应用（Gradle `:app` 单模块，Android Studio JBR 21 构建）。
> 本记录汇总 `android-collection-reader` 第 9 章（SAF 文件交付、HTML/JSON 导入、幂等提交、导入预览 UI）的集成验收，覆盖矩阵 **T01–T09 / T15(导入向) / T19 / T28(导入向) / T30**（design 2.5）。
> 交付经 `android/a/transfer-import-core`（核心层 9.1–9.4）与 `android/a/transfer-import-ui`（9.5–9.6）逐批实现、两轴评审、设备验收后 FF 合并入 `android/foundation-integration`；`main=0fc7042` 始终未动。导出/分享/设置/同步/诊断/清理（§10–§11）尚未实现，对应矩阵项保持 **N（无入口）**。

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

> T10–T14、T16–T18（导出/分享）与 T20–T27（设置/同步/诊断/清理）属 §10–§11，尚未实现，保持 **N 且无入口**。T29 千条性能归 §12。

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

## 遗留 / 未实现（N，不伪装完成）
1. 导出与真实系统分享（§10，T10–T14/T16–T18）：未实现，入口不出现。
2. 设置/同步页/诊断导出/数据清理（§11，T20–T27）：未实现，无入口。
3. JSON 导入线格式（`version/folders/tags/bookmarks`）为本变更范围内 envelope，B-06 若冻结不同线格式需联动 parser/规格修订。
4. `PreparedImport` 为进程内 LRU 缓存（上限 16），confirm 依赖“预览→确认同进程”；跨进程重启不恢复（已注释声明）。
5. 普通网页（含 `<dl>` 但无书签）经 core 归为 `IMPORT_STRUCTURE_INVALID`，UI 以 Error（零写入、无确认）呈现，非独立“空态”文案。
6. T29 千条性能（导入预览 ≤3s）归 §12 专项。7. 导入 sheet 在 Confirming（确认写入中）不可下滑/点遮罩关闭（防止后台无 UI 续写）；`cancelConfirm()/onCleared()` 会中断 confirm 流；仅 Idle/Preview/Result 关闭等价取消（确认前零写入）。