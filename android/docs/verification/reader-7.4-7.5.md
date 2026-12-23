# 验证记录：reader 7.3 / 7.4 / 7.5 —— 正文获取能力面、ReaderScreen 渲染、阅读状态页

> 平台范围：Android 独立应用。批次1（Reader 核心竖切）在短分支 `android/a/reader-ui`（base `android/foundation-integration` HEAD `042bede`，含 7.3）实现并 FF 合并。矩阵：**R01、R02、R03、R04、R05、R06、R17、R27**。无 schema/迁移；不改冻结契约 `ReaderContracts`/`SnapshotDocument`。
>
> 明细：7.3 单独分支 `android/a/reader-fetch` 先行实现并合入（提交见 §Git）；7.4+7.5 在 `android/a/reader-ui` 实现。

## Git
- 7.3（`android/a/reader-fetch`）：`e3ff91f` 能力面动态 FETCH_SNAPSHOT（R02/R27）、`23ccd07` 正文获取用例 + 接线（R02/R03）、`06d74e3` 单测、`042bede` 注释兜底 —— 已 FF 合入 integration。
- 7.4+7.5（`android/a/reader-ui`）：`bf19bc7` ReaderScreen 块渲染、`ed4472a` ReaderViewModel、`7b28584` ReaderScreen、`3ba2e0e` 导航接线、`69617b8` 测试、`221fa4a` 导入清理、`a8e0f4d` 评审 Minor 修复 —— FF 合入 integration。

## 实现要点（矩阵证据）
- **R02 无正文真实空态 + 可用动作**：`DefaultReaderRepository.NoSnapshot.availableActions` 由 `ReaderCapabilitySource.canFetch(url)`（适配 `ExtractionProviderRegistry.supports`）动态给出——仅已验证 provider 覆盖该书签 host 时含 `FETCH_SNAPSHOT`，`OPEN_ORIGINAL` 始终（书签必有 URL）。`NoSnapshotView` 仅有 FETCH 才显示「获取正文」、仅有 OPEN_ORIGINAL 且真实 URL 才显示「打开原文」，无动作不渲染按钮（R27）。
- **R02/R03 正文获取**：`ArticleFetchUseCase.fetch(bookmarkId)` 先经 `BookmarkVersionSource` 读当前 VersionStamp 再 `CaptureUseCase.capture(ARTICLE)`（复用 provider 选择/URL 身份守卫/Pending·Failed·Unsupported·Rejected 分类）；缺失/软删→`Rejected(BOOKMARK_GONE)` 零抓取。新快照经 observeMeta→Content 自动刷新。
- **R03 损坏/不支持可恢复且区分**：`UnavailableView` 按 `SnapshotUnavailableReason`（CORRUPT / UNSUPPORTED_SCHEMA / MISSING）给不同文案 + 「重试」（`retrySnapshot`，busy 门控）+ 「打开原文」；收藏不删（数据层保证）。
- **R01 结构化顺序渲染**：`ReaderBlocks.ReaderBlock` 按 sealed `ArticleBlock` 分派 Heading（level→字重）/Paragraph/ListBlock/Quote/Image（稳定 aspectRatio 占位）/Video（卡片信息）/Unknown（fallbackText，null 忽略）；LazyColumn `items(blocks, key=blockKey, contentType=text|media)`，顺序=快照顺序。
- **R06 长文完整可达**：稳定 blockKey + contentType 懒渲染，无单超大 Text、无固定截断；测试 `longArticleTailIsReachable`（61 块滚到末块）。
- **R17 媒体字段不进文字语义**：媒体块不在 SelectionContainer、不产出可选文字；仅文字块 AnnotatedString；`ArticleText.bodyOf` 不含 altText/视频标题/时长（测试断言）。
- **R04 离线优先本地**：Content 直接渲染本地快照，阅读层只有显式 fetch 才联网，不自动外跳、不清位置。
- **R05 对象消失/旧响应**：`ReaderState.Gone` 不渲染正文/入口 + `ReaderRoute` LaunchedEffect popBack；`ReaderViewModel` 以 bookmarkId + 单调 generation 过滤（`staleOlderGenerationDoesNotOverwriteNewerContent`）。
- **R27 未验证能力无占位**：动作完全由 `availableActions` 决定；图片/视频无播放/查看器/外开假按钮；链接仅着色承载 `reader-link` 注解、不接下划线可点暗示（点击属 §8）。「打开原文」为系统 `ACTION_VIEW` https 真实拉起 + `runCatching` 失败回执（正式 `ExternalContentNavigator` 属 §8）。
- **导航**：`Routes.READER="reader/{bookmarkId}"`，NavHost 取参构造 `ReaderViewModel`；阅读页隐藏底部页签；详情 `BookmarkDetailSheet`「阅读正文」入口仅当 `readerRepository`+`articleFetch` 均接线时显示（`FeatureDependencies` 可空，纯 fake 场景不造假入口）。

## 门禁真实结果
| 命令 | 结果 |
|---|---|
| `:app:testDebugUnitTest` | **584 tests / 0 failures / 0 errors / 0 skipped**（7.3 +9：ArticleFetchUseCaseTest 7 + DefaultReaderRepositoryTest 12→14；7.4 +10：ReaderViewModelTest；总量 565→574→584） |
| `:app:lintDebug` | **0 errors / 18 warnings**（与基线一致；0 条命中本批文件） |
| `:app:assembleDebug` / `:app:assembleAndroidTest` | **BUILD SUCCESSFUL**（含评审修复后复跑） |
| 定向 `connectedDebugAndroidTest`（`ReaderScreenTest`，Pixel_Tablet API36） | **13 tests / 0 failures / 0 errors** |
| 冷启动 | `com.dunodoge.flowpage/.app.MainActivity` 前台无崩溃；截图 `android/build/verify/reader-7.4-7.5/home.png` |
| 禁用词 grep | 空 |

## 评审（成员B 两轴 Standards+Spec）
结论 **PASS（0 Blocker / 0 Major / 6 Minor）**，R01/R02/R03/R04/R05/R06/R17/R27 全 PASS。Minor 处置：
- **m1 已修**：Content 态标题在顶栏与正文首项重复 → 正文不再重复（顶栏唯一）。
- **m2 已修**：`retrySnapshot` 加 `_fetching` 重入守卫 + `UnavailableView` 重试按钮 fetching 禁用/文案「重试中…」（与 `fetchArticle` 一致）。
- **m3 已修**：正文链接去下划线（仅着色 + `reader-link` 注解），去除无点击的可点暗示（R27），点击动作待 §8.5。
- **m4 记录**：每块独立 SelectionContainer → 跨块选择受限，D14 既定取舍，后续评估整篇选择。
- **m5 记录**：`FeatureDependencies.kt` 末尾缺换行（lint 未报，不影响）。
- **m6 记录**：`ReaderRoute` 的 ACTION_VIEW 真实降级/Gone 弹栈/依赖缺失关闭/离线直渲缺自动化用例——核心渲染与状态由 ReaderScreenTest 13 例覆盖，路由级用例留待后续补。

## 已知限制 / 遗留
- 图片下载/查看器、视频播放、正文链接外开、正式 `ExternalContentNavigator` 属 **§8**；本批仅占位与卡片信息，无假入口。
- 「打开原文」当前系统 `ACTION_VIEW` https（真实可用降级），§8 统一经 `ExternalContentNavigator`。
- m4/m5/m6 如上。
- 位置恢复滚动/保存接线属 7.6（`Content.position` 已透传预留）。