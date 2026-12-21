# 验证记录：collection 5.3 正文搜索（元数据 OR 正文 · 片段降级 · 前台回填）

> 平台范围：仅 Android 独立应用。分支 `android/a/library-search`（从 `android/foundation-integration` HEAD `24bed3b` 切出）；
> **未并入 integration，待 Lead 评审**。`main` 保持不动。

## 提交
- `d9f6d6a` feat: 5.3 LIKE 转义与码点安全片段工具（`SqlLike`、`SnippetGenerator`、`LibrarySearch` + 单测）
- `31eaeb4` feat: 5.3 正文索引搜索 DAO 与回填决策抽取（`BookmarkBodyIndexDao.searchBookmarkIds/bodyTextsFor/observeStamps`、`BodyIndexDecision` + 单测）
- `913d85e` feat: 5.3 元数据 OR 正文搜索、命中标记与片段回退（`LibraryQueryEngine`、`BookmarkSummary`、`RoomLibraryRepository` + 单测）
- `892cf02` feat: 5.3 前台正文索引回填接线与 Room 搜索设备测试（`LocalDataModule`、`BookmarkBodySearchInstrumentedTest`）

## 实现要点
- **元数据 OR 正文（L10）**：`LibraryQueryEngine.select/viewCounts` 新增 `bodyHitIds` 维度——命中判定为
  `title/url/summary/note 大小写不敏感子串` **OR** `id ∈ bodyHitIds`。正文命中 id 由
  `BookmarkBodyIndexDao.searchBookmarkIds("%<escaped>%")` 在 `bookmark_body_index.searchText`
  （`Locale.ROOT` 小写投影，回填时写入）上以 `LIKE ... ESCAPE '\'` 求得；关键词先 `Locale.ROOT` 小写。正文独有词可命中，
  媒体 URL/替代文本/封面/标题/时长等不入索引故不命中。
- **LIKE 转义（`SqlLike`）**：`escape` 对 `\`、`%`、`_` 逐个加 `\` 前缀，`containsPattern` 包裹 `%…%`；特殊字符不再被当作通配符误匹配。
- **码点安全片段（L11）**：`SnippetGenerator` 从库内**原始大小写** `bodyText` 出发，用码点边界移动窗口（绝不切断代理对/emoji），
  定位首个大小写不敏感命中并给出 `highlightStart/highlightEnd`（UTF-16 偏移，供 Compose 高亮），超窗加 `…`。
- **片段降级（L11）**：`LibrarySearch.bodyMatch` 将「命中」与「片段」解耦——片段不可得（body 缺失/定位失败）时 `bodyHit=true, bodySnippet=null`，
  `BookmarkSummary` 保留命中标记并回退原 `summary`，不丢弃命中、不改排序/分页。
- **前台回填（L12）**：复用 3.2 的 `BodyIndexBackfill`（批事务、事务外解析、`snapshotHash` 旧盖新守卫、幂等、单条失败可重试）：
  抽取纯函数 `BodyIndexDecision.decide(body?, hashMatch)`（FAILED/STALE/INDEXED）便于 JVM 覆盖中断语义；接线点
  `LocalDataModule.backfillBodyIndex(provider)` / `scheduleBodyIndexBackfill(scope, provider)`。索引变化经
  `observeStamps()`（轻量 bookmarkId+snapshotHash 流）作为刷新触发，使回填完成后正文结果收敛（L12），回填期间元数据搜索不受阻。
- **查询数据流**：`RoomLibraryRepository` 三处读（`observeLibrary/observeLibraryCounts/observeViewCounts`）均以同一 `bodyHitIds`
  与 `LibraryQueryEngine` 组合；片段只为已命中行经 `bodyTextsFor(ids)` 取原始正文，避免整库正文入内存。

## 门禁真实结果（`android/` 下执行）
| 命令 | 结果 |
|---|---|
| `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` | **BUILD SUCCESSFUL**；**405 tests / 0 failures / 0 errors / 0 skipped**（新增 28：`SqlLikeTest` 5 + `SnippetTest` 7 + `LibraryBodySearchTest` 12 + `BodyIndexDecisionTest` 4）；lint **0 error / 19 warning**（与 5.1/5.2 基线一致，无新增） |
| `./gradlew :app:assembleDebugAndroidTest` | **BUILD SUCCESSFUL**（`BookmarkBodySearchInstrumentedTest` 编译打包通过；设备执行归成员B，见下） |

## 能力矩阵（L10/L11/L12）
| ID | 证据（单测，生产同源谓词） |
|---|---|
| L10 元数据 OR 正文大小写不敏感子串 | `LibraryBodySearchTest.bodyOnlyKeywordHitsThroughBodyIndex`（正文独有词命中）、`likeMetacharactersInKeywordDoNotOverMatch`（特殊字符不误匹配）、`metadataStillMatchesWhenBodyIndexIsAbsent`、`mediaAddressesNeverMatchBecauseTheyAreNotInTheBodyIndex`（媒体不命中）、`bodyHitDoesNotBypassSmartViewScope`/`bodyHitCombinesWithFolderAndTag`（与视图/文件夹/标签取交集）；`SqlLikeTest`（转义） |
| L11 正文命中标记与上下文片段，失败回退摘要 | `SnippetTest`（高亮区间/码点安全/超窗省略/定位失败返回 null）；`LibraryBodySearchTest.bodyHitWithBodyTextProducesSnippet`、`snippetFailureKeepsBodyHit`（命中保留、片段空回退摘要）、`nonBodyHitHasNoSnippet`；`BookmarkSummary.bodyHit/bodySnippet` 契约 |
| L12 索引维护不阻塞、不伪报 | `metadataStillMatchesWhenBodyIndexIsAbsent`（无正文索引仍可元数据搜索）、`bodyOnlyTermIsNotFalselyReportedWhenNotIndexed`（未覆盖不伪报）；`BodyIndexDecisionTest`（缺失→FAILED 可重试、旧 hash→STALE 不覆盖、单条失败不影响同批其他项）；`observeStamps()` 触发收敛 |
| 设备侧（成员B 执行） | `BookmarkBodySearchInstrumentedTest`（真 Room：正文独有命中+片段、媒体地址不命中、`%`/`_` 字面、缺索引仍元数据搜索）；3.2 既有 `CollectionSchemaInstrumentedTest`（回填幂等/故障重试/中途快照变更守卫） |

## 契约 / schema 影响面
- **schema：零变更**（`bookmark_body_index` 表已于 v2 存在，本任务复用；未新增列/表/迁移，schema 版本仍为 3）。
- **契约：additive**——`BookmarkSummary` 增 `bodyHit: Boolean = false`、`bodySnippet: String? = null`（默认值，源码兼容）。
- **DAO（internal）**：`BookmarkBodyIndexDao` 增 `searchBookmarkIds`/`bodyTextsFor`/`observeStamps`；`Projections` 增内部投影 `BodyIndexStamp`/`BodySearchRow`。
- **共享枚举/错误码/DTO：无改动**；新增正文索引相关类型均 LOCAL-ONLY，不进入远端 payload/导出/诊断（与 `docs/collection-schema.md` 口径一致）。

## 与 5.1 引擎 / 7.x 正文写入的接线边界
- **5.1 兼容**：`LibraryQueryEngine` 原有 View/Folder/Tag/元数据 keyword 语义与既有 5.1/5.2 单测全部保持通过（新增参数 `bodyHitIds` 带默认空集，
  旧调用零改动）；正文命中仅作为 keyword 的 OR 维度加入，不改变智能视图范围、排序与计数口径。
- **7.x 正文写入点**：`BodyTextProvider`（`fun interface`）由阅读/快照栈（7.1 快照解析）实现——只返回**文字块**拼接正文（媒体/URL 等排除）；
  快照落库（7.x）后由前台调用 `LocalDataModule.scheduleBodyIndexBackfill(scope, provider)`（建议首帧后后台发起，仿 5.2 `backfillDerivedSortKeys`
  于 `AppContainer` 启动处）；亦可对单篇快照提交后触发一次 `backfillBodyIndex`。本任务不实现快照解析或 provider，故 `AppContainer` 暂未接 provider 调用。

## 延后 / 未纳入
- 5.4 keyset Paging（未来把正文子串下推为分页 SQL 查询）；5.5/5.6 LibraryScreen 搜索 UI 与片段高亮渲染；7.x 快照解析与 `BodyTextProvider` 实现。
- 设备端 `connectedDebugAndroidTest` 由成员B 在模拟器执行（本机无 AVD 实跑，不报「已验证」）。