# Design

## Context

本变更在 `android-app-foundation` 已定义的单生产模块、Compose 外壳、Room/DataStore/私有文件、Repository、SyncEngine、错误模型和前台同步边界上增加收藏阅读业务。底座复用关系是：

- 页面继续依赖 `LibraryRepository`、`SettingsRepository`、`SyncEngine`、`SnapshotStore`、`DiagnosticsRepository`，不得绕过它们直接写 DAO 或 WebDAV。
- `OperationId`、`AppResult`、`AppError`、`BookmarkId/FolderId/TagId`、`VersionStamp` 和本地提交后才展示成功的规则保持不变。
- 本变更新增的字段、索引和解析格式通过显式 Room migration、版本化 fixtures 和兼容性测试引入；不得借业务功能私改远端记录契约。
- 正文阅读位置、显示偏好、图片开关和诊断继续留在本机；快照同步仍由底座逐设备、逐连接 opt-in 控制。
- 需求动机见 `proposal.md - Why`。本文不重复底座的构建、签名、安全和同步算法，只定义业务增量及其衔接。

当前仍有能力矩阵、认证站点、同步回写字段、文件格式和上限等未确认项；凡影响范围、接口或验收的内容均列入“实施前阻塞项”，不填假定值。

## Goals / Non-Goals

**Goals:**

- 用统一收笺管线覆盖手动、批量、系统分享、粘贴、外部交付和支持窗口中的拖放，并保证抓取失败不影响本地保存。
- 建立可组合查询、确定性排序、正文搜索、连续分页和可部分成功的批量整理事务。
- 建立完整文件夹/标签/回收站关系，以及详情和阅读层的对象消失、旧响应隔离规则。
- 建立版本化结构化快照、千块长文懒渲染、可见才加载的图片、受能力矩阵控制的视频和链接打开策略。
- 建立经预览确认的 HTML/JSON 导入导出、真实系统分享、设置、同步、诊断导出和数据清理闭环。
- 以逐项能力矩阵和分组测试文档定义“可交付”，杜绝占位入口与虚假成功。

**Non-Goals:**

- 不改变底座单模块、前台同步、LWW、凭据和本地事实源设计。
- 不实现任何生成式、语义搜索、自动推荐或自动写库增强。
- 不把未实测网页、认证站点、媒体格式、文件类型或外部打开方式标为支持。
- 不引入桌面小组件或其他未列入四份规格的功能；若评审要求加入，必须先变更范围与验收矩阵。
- 不在导入、导出、分享或清理中使用全量存储权限，不把网络或同步成功作为本地操作前提。

## Decisions

### D01：保持单模块，以业务用例扩展底座接口而不是复制数据通路

**选择**：继续在 `app` 模块内增加 `feature/intake`、`feature/library`、`feature/reader`、`feature/transfer`，以及 `core/usecase`、`core/snapshot`、`core/media`、`core/transfer` 包。ViewModel 只组合用例；用例通过底座 Repository 和新增端口访问存储。确需跨多实体事务的操作扩展 `LibraryWriteCoordinator`，禁止页面自行拼 SQL、另建数据库或绕开 outbox。

**理由**：业务量增加不改变单一应用边界；用例层能承载跨页面一致性，同时让底座接口和 fake 继续复用。

**备选与否决**：

- 为每个业务新建 Gradle 模块：否决，仍无独立交付证据，且增加两人共享构建成本。
- ViewModel 直接访问 DAO/文件/OkHttp：否决，会绕过事务、同步和错误契约。
- 每个页面自建 Repository：否决，列表、详情、导入和同步会产生不同写入语义。

### D02：能力矩阵是唯一入口开放与交付门禁

**选择**：建立覆盖四份规格全部场景的能力矩阵，每项记录入口、用例、数据、异常/离线/权限状态、测试 ID、性能证据和交付级别。级别仅分 `M`（规格明确，必须交付）、`C`（仅在确认的设备或内容矩阵内交付）、`N`（未验证，不开放入口）。实现任务不得自行把 `N` 改为可点击占位；每项必须经 A/B 双方和验收负责人签字后才标记“可交付”。

**理由**：规格中的“未实现不得提供入口”需要由数据化矩阵执行，而不是靠页面自觉隐藏。

**备选与否决**：

- 只做页面清单：否决，无法覆盖数据行为、异常状态和测试证据。
- 先显示“敬请期待”再补实现：否决，规格明确禁止。
- 仅由开发者自报完成：否决，缺少独立验收和真实结果证据。

### D03：所有收笺入口汇入统一 `IntakeDraft`，确认前不产生收藏事实

**选择**：手动、批量、系统分享、粘贴、外部链接和拖放只负责生成原始输入，统一经 `PrepareIntakeUseCase` 生成草稿和逐项预览。草稿具有 `draftId`、来源、原始内容和条目状态，取消只清理草稿。短小状态存 `SavedStateHandle`；千条原始文本及预览存应用私有草稿文件，SavedStateHandle 只保存 draftId，避免系统状态序列化过大。草稿不属于收藏事实源，不写 outbox，不进入导出或诊断。

**理由**：入口协议不同但确认、去重和保存语义一致；私有草稿兼顾进程恢复和千条输入限制。

**备选与否决**：

- 系统分享/外部链接直接保存：否决，违反确认边界。
- 每种入口单独实现解析和查重：否决，结果容易不一致。
- 千条文本全部放 SavedStateHandle：否决，可能超过系统状态事务限制。
- 将未确认草稿写 Bookmark 表再事后删除：否决，会污染事实、计数和同步。

### D04：显式 HTTP(S) 校验、统一 `HttpUrl` 规范化、保存时重新查重

**选择**：`LinkExtractor` 只识别显式 `http://`/`https://`，`LinkNormalizer` 使用 OkHttp `HttpUrl` 解析并统一 scheme/host 大小写、移除 fragment 和经确认的跟踪参数；不自动补 scheme，不接受其他 scheme，不擅自重排或删除内容定位参数。批量提取使用确定性扫描器和边界 fixtures，而非直接信任系统链接识别。确认保存时再次解析、规范化并查询 Room；唯一索引是最终防线，重复返回文件夹路径或回收站位置。预览中的已有对象消失后，该步骤自然重新判定，不使用预览缓存作保存依据。

**理由**：解析、规范化和唯一约束形成三层一致语义，且完整 URL 始终保留在值对象中，显示省略不参与存储。

**备选与否决**：

- 无 scheme 自动补全：否决，当前规格明确要求拒绝。
- 仅用正则校验最终 URL：否决，无法可靠处理转义、端口、国际化主机和重复参数。
- 全局删除常见查询参数：否决，可能误删内容定位；跟踪参数清单必须由 B-04 冻结。
- 只在预览时查重：否决，确认前删除或并发导入会造成陈旧结果。

### D05：批量收笺按项幂等提交、独立失败、持续报告守恒计数

**选择**：预览条目用 LazyColumn 和稳定 itemId 展示，可移除、查看完整 URL；解析在计算调度器执行，首批可用后尽快呈现但不跳过剩余项。确认后每项以 `batchId + itemId` 派生稳定 operationId，在独立 Room 事务中写书签、标签/归属和 outbox；批内相同规范化 URL 也复用同一最终结果。逐项更新 `NEW/EXISTING/INVALID/FAILED` 和进度，失败项保留原始内容与重试入口。任何元数据或正文抓取均不在保存事务和预览关键路径中。

**理由**：规格要求单项失败不回滚其他成功项；稳定操作标识覆盖重试和进程恢复，分项计数保证总和等于输入项数。

**备选与否决**：

- 整批一个事务：否决，单项失败会回滚合法项。
- 整批保存后才显示进度：否决，千条流程缺少真实反馈。
- 先抓元数据再保存：否决，网络失败会阻断收藏。
- 仅按输入数组下标重试：否决，移除或重排后可能写错项。

### D06：抓取采用提交后、版本守卫的增强写入

**选择**：新增 `MetadataCaptureUseCase` 与 `ArticleCaptureUseCase`。Bookmark 本地提交后立即显示域名或完整链接回退标题；随后在前台按能力矩阵抓取元数据/正文。抓取结果回写携带 `expectedBookmarkVersion` 和初始 URL 身份，用户已编辑标题/备注或对象已删除时不得覆盖。失败只更新可重试的抓取状态和错误类别，不回滚 Bookmark。认证站点和特定网页提供独立 `ExtractionProvider`，只有 B-05 验证通过的实现被注册；未注册来源只提供打开原文等真实动作。

**理由**：本地收藏与派生内容解耦，版本守卫避免迟到的自动结果覆盖用户输入。

**备选与否决**：

- 抓取成功后才创建 Bookmark：否决，违反离线保存。
- 抓取结果无条件覆盖标题：否决，可能抹掉用户编辑。
- 为所有网站启用通用自动提取并宣称成功：否决，认证和页面差异未经验证。
- 失败时自动无限重试：否决，增加流量并干扰前台任务。

### D07：单一 `LibraryQuery` 驱动智能视图、组合筛选和四种确定性排序

**选择**：`LibraryQuery(smartView, folderId, tagId, searchText, sort, queryGeneration)` 是唯一列表条件。智能视图包括全部、未读、星标、归档、回收站；默认全部/未读/星标排除归档和回收站，归档/回收站只显示对应范围。文件夹、标签和关键词在同一查询中叠加，条件 chips 支持逐项/全部清除。排序固定为最新、最早、标题、域名，均带完整字段和 ID 决胜次序；排序变化递增 generation、重建 Paging 并回到第一页。

标题排序在写入/导入/标题变化时预计算 `titleSortKey/titleInitial`。为跨设备一致，建议引入锁定版本的 ICU4J，以 Han→Latin、去声调、Latin→ASCII 和 Locale.ROOT 小写生成键；空标题回退域名再回退完整链接，数字/符号进入末尾 `#`。域名排序同样预计算键。排序偏好只写 SettingsRepository，本机持久化且不同步。

**理由**：查询值对象避免页面条件漂移；预计算把本地化和拼音成本移出滚动路径，并保证分页使用同一全序。

**备选与否决**：

- 只排序已加载页面：否决，违反完整结果集排序。
- 直接依赖不同系统版本的本地化转换行为：否决，支持矩阵内可能出现不同次序。
- 滚动时实时转换全部标题：否决，增加首屏和分页耗时。
- 把排序偏好同步到其他设备：否决，规格限定本机。
- FTS 或第三方搜索组件决定排序：否决，职责混杂且无法保证指定顺序。

### D08：自定义 keyset PagingSource、查询代次和选择集合收敛

**选择**：在 Paging3 框架内实现 keyset `PagingSource<SortCursor, BookmarkSummary>`，游标携带当前排序字段及 BookmarkId，过滤条件与 queryGeneration 必须匹配。最新/最早、标题、域名分别定义可测试的比较和下一页边界；标题分组跳转通过目标组最后一条的排序边界定位，不一次性加载全库。Room 数据变化使当前 PagingSource 失效并重载已加载窗口，UI 显示“结果已更新”；任何旧 generation 的 append/detail 结果直接丢弃。

批量选择只保存 BookmarkId 集合。事实源刷新时与仍存在且仍可操作的 ID 求交；确认操作前再读一次事实，消失项记为 SKIPPED。系统返回按菜单/选择器 → 退出批量态 → 详情 → 页面历史的顺序收束。

**理由**：keyset 避免新增记录导致 OFFSET 漂移，代次和稳定 ID 同时解决分页、旧响应和选择残留。

**备选与否决**：

- 普通 OFFSET 且不处理刷新：否决，插入时容易重复或遗漏。
- 一次加载 1000 条再内存分页：否决，不符合普通分页边界且不能扩展。
- 选择保存完整 Bookmark 对象：否决，对象更新后选择状态陈旧。
- 只用返回按钮防抖：否决，无法表达临时操作层级。

### D09：正文搜索采用转义子串查询，索引和片段均可独立降级

**选择**：新增 `BookmarkBodyIndex(bookmarkId, bodyText, searchText, snapshotHash, indexState)`。只连接文字类块，媒体 URL、替代文本、封面、标题、时长和简介均不进入。元数据和正文分别生成 Locale.ROOT 小写搜索值，关键词使用统一 LIKE 转义；以元数据匹配 OR 正文表匹配返回书签。1000 条基线优先采用索引列子串查询，不以 FTS 分词替代任意子串语义。

快照提交后更新索引，前台增量回填缺失/旧 hash 项；回填不阻塞首屏或元数据搜索。`SnippetGenerator` 从原始 bodyText 生成码点安全片段；因大小写映射、空内容或提取异常无法定位时，保留正文命中标记并回退原摘要，不改变查询、排序或分页游标。

**理由**：显式文本边界满足媒体字段不计入正文；独立索引任务和片段降级保证故障不扩散。

**备选与否决**：

- 仅使用 FTS：否决，默认分词不能保证规格要求的任意子串和中英文行为。
- 把媒体所有字段拼入正文：否决，会产生虚假命中和复制内容。
- 回填未完成就阻塞搜索：否决，元数据搜索应立即可用。
- 片段失败就丢弃命中项：否决，规格明确要求降级。

### D10：批量整理使用单事务内逐项 SAVEPOINT，兼顾部分成功与一次刷新

**选择**：移动、已读、星标、归档和删除批量操作先按最新事实分类，再在 `BatchWriteCoordinator` 的外层 Room 事务中为每项建立 SAVEPOINT。单项校验/约束失败回滚该项并记 FAILED/SKIPPED，其他项继续；每项 Bookmark、关联、版本和 outbox 同处其 SAVEPOINT。外层提交成功后 Room 统一失效刷新，结果报告成功、跳过、失败及已消失项。若发生无法继续的数据库级错误，外层回滚，未提交项全部不得报成功。

**理由**：普通逐条事务会产生多次中间刷新，整批直接失败又违反部分成功；嵌套保存点同时满足两项约束。

**备选与否决**：

- 全部成功或全部回滚：否决，违反批量部分失败语义。
- 每项独立提交：否决，当前列表和计数会出现多次中间状态。
- 捕获异常后继续但不回滚保存点：否决，可能留下半成品关系。
- 根据旧选中对象直接更新：否决，目标消失会被误报成功。

### D11：删除组恢复文件夹子树（**取代 foundation B-06「成员上移根级」**），标签合并在同一事务迁移关联和筛选

**决策来源**：`android/docs/decisions/b-06-vs-d11-deletion-semantics.md`。foundation **B-06「删文件夹 → 成员上移根级」由本 D11 取代**；collection 以 D11 为准，实现期**不得**再按 B-06 把成员书签上移到根级。

**选择**：Bookmark/Folder 均增加 `deletionGroupId`、`deletedDirectly` 等回收站元数据。删除文件夹时，在**一个事务**中把整棵子树（该文件夹及全部后代文件夹）与成员书签标为**同一删除组（deletionGroup）**：文件夹与成员书签软删除进回收站，保留原父子关系、标签、星标、归档和已读状态；回收站保留 **30 天**。软删除时释放该文件夹名的同父唯一名槽（写入仅回收态使用的占位 `nameKey`），使回收期间可再建同名文件夹；恢复时按**原名**重新计算 `nameKey` 并再次校验同父唯一。

- **整组恢复**：恢复删除组内全部子树文件夹与成员书签。
- **单条恢复**：只恢复被选中的书签及其可见所必需的祖先文件夹（仍属同一删除组的回收态祖先）；其余成员书签继续留在回收站。
- **恢复前冲突检查**：对每个待恢复文件夹按「原名 + 生效父级」重新检查同父名称冲突；冲突**不得静默改归属到根级**，而进入**显式改名或取消**流程（返回 `RestoreConflict`，本次不应用任何变更，待用户改名后重试）。
- 恢复保留有效标签/星标/归档/已读；仅对**非冲突的失效祖先**按根级回落，与 B-06 的失效父级安全边界一致。
- **彻底删除**：对整组或单条执行彻底删除时写墓碑（tombstone），同步**先传墓碑再删远端**，保证不复活；墓碑写入、行删除与 PurgeJournal 记录处于**同一事务**，快照/派生清理由 PurgeJournal 幂等补偿（崩溃安全）。

标签改名、合并、删除均经 LibraryWriteCoordinator。合并先插目标关联并去重，再更新受影响 Bookmark 版本/outbox、删源标签；当前筛选 tagId 等于源标签时由 `LibraryQueryReducer` 原子迁移到目标，其他筛选不变。删除标签只移除关联，不删除 Bookmark。

**理由**：删除组表达“同一回收操作”而不复制关系；回收期释放名槽让用户在清空回收站前即可复用名称，代价是恢复时必须显式处理重名冲突；墓碑先行使远端“不复活”且崩溃可补偿。筛选迁移必须由领域事件驱动，不能靠页面猜测新名称。

**备选与否决**：

- 沿用 B-06（删除文件夹只删文件夹、成员上移根级）：否决，成员脱离原归属且回收站无法整组还原。
- 删除文件夹只删文件夹而保留孤立树：否决，违反子树和成员一起回收。
- 回收期间继续占用同父名槽（B-06 唯一名槽保留）：否决，回收站长期阻塞名称复用，与 D11 冲突处理语义矛盾。
- 恢复单条书签时恢复整个删除组：否决，其余未恢复书签不应离开回收站。
- 恢复冲突时自动放到根级：否决，会静默丢失原归属语义。
- 标签合并先删源再补关系：否决，中断会丢关联。

### D12：详情与阅读统一对象生命周期，区分状态变化和彻底消失

**选择**：`DetailViewModel` 与 `ReaderViewModel` 都以 `bookmarkId.flatMapLatest` 观察本地事实，并持有独立 `selectionGeneration`。普通星标、已读或归档只更新详情状态；列表选中随当前过滤条件移除。软删使普通详情/阅读入口不可用并安全关闭；彻底删除或同步墓碑立即取消正文、媒体、图片查看器和操作入口。切换 Bookmark 时取消旧查询、旧解析和旧媒体请求，结果同时校验 id+generation，禁止覆盖新对象。

**理由**：规格既要求归档后详情显示状态，也要求对象不可用时腾空，因此不能以“离开当前列表”单一条件关闭所有详情。

**备选与否决**：

- 任何字段变化都关闭详情：否决，会破坏归档等正常操作。
- 仅按网络响应顺序管理正文：否决，迟到响应会覆盖新对象。
- 删除后保留操作入口以便恢复：否决，普通阅读上下文不得继续展示已消失对象。
- 各页面分别监听删除事件：否决，容易遗漏同步和批量路径。

### D13：版本化 `SnapshotDocument` + sealed 块模型，先校验完整性再展示

**选择**：快照由 `schemaVersion`、Bookmark 身份、元数据和有序 `List<ArticleBlock>` 构成。块类型包括 Heading、Paragraph、List、Quote、Image、Video；文字块携带文本及链接区间，Image/Video 使用独立媒体字段。未知可选字段忽略；未知块有可验证文本时按文字降级，否则只忽略该块并保持其余顺序。缺失核心字段、截断、摘要/结构校验失败或主版本不支持时，整篇标记不可用/不完整，不把已解析前缀冒充全文。

快照在 IO/计算调度器完成有界读取、完整校验和解析，再交给 Compose 懒渲染。媒体字段不参与正文字符数、摘要、选择复制或正文索引；SnapshotDocument 的具体线格式、字段名、大小和块上限由 B-05 fixtures 冻结。

**理由**：sealed 模型让 Compose 和索引共享明确语义；完整性强校验避免损坏快照被误认为完整文章。

**备选与否决**：

- 阅读器直接解析 HTML：否决，页面结构和正文快照职责混杂，难以保证顺序与兼容。
- 块使用 `Map<String, Any>`：否决，字段无类型安全且容易误索引媒体。
- 未知主版本尽力展示：否决，可能误读字段语义。
- 校验失败后仍展示部分内容且不提示：否决，违反不完整正文边界。

### D14：千块正文使用稳定 key 的 LazyColumn，文字选择、链接和无障碍按块组合

**选择**：ReaderScreen 以 `LazyColumn` 按块顺序渲染，key 使用快照内稳定 `blockKey`，contentType 区分文字/媒体；禁止固定预览长度和一次性超大 Text。文字块使用 AnnotatedString 表达链接区间，选择容器与链接动作不得互相吞事件；列表、引用和标题复用语义 tokens。图片尺寸未知时使用稳定占位，加载完成只在对应块内更新，不重置列表状态。阅读控制、占位、视频和链接按正文顺序提供焦点、名称、角色和状态，200% 字体下可换行且主要动作可达。

**理由**：组合懒加载只测量可见块，稳定 key 保持滚动与阅读锚点；文本与媒体语义可从同一模型直接派生。

**备选与否决**：

- WebView 渲染整篇快照：否决，选择、无障碍、媒体和阅读位置控制难以统一。
- 把全部块拼成单 Text：否决，千块测量、媒体混排和链接焦点不可控。
- 图片到达后滚动到“估计位置”：否决，会造成持续位置跳动。
- 固定截断长文：否决，违反完整可达。

### D15：阅读位置使用快照 hash + blockKey + 字符偏移，本机独立保存

**选择**：`ReadingPosition` 扩展为 `bookmarkId`、`snapshotHash`、`blockKey`、`blockOrdinal`、`textOffset`、`updatedAt`。相同快照恢复精确块和偏移；快照更新后优先寻找同 blockKey并钳制偏移，缺失时按 blockOrdinal 找最近可读文字块，仍失败则回文章起点并提示位置已调整。滚动停止、onStop 和明确退出时防抖保存，不在每帧写库。位置按 BookmarkId 隔离，不进入 outbox、同步 DTO、导出或诊断。

**理由**：仅保存百分比无法准确恢复文字；快照身份和顺序双锚点可处理正文更新。

**备选与否决**：

- 只保存滚动像素：否决，字体、屏幕和媒体变化后无意义。
- 只保存文章百分比：否决，长文定位不准确。
- 每次滚动事件立即写 Room：否决，产生无谓 IO。
- 把位置放入快照或同步记录：否决，违反永不同步。

### D16：图片由可见性追踪器触发，Coil 负责缓存解码，查看器仅限本篇

**选择**：`ReaderVisibilityTracker` 根据块在 Reader 视口的真实相交状态发出 `ImageVisible(imageId)`；只有可见、开关开启、无可用缓存且生命周期活跃时才创建 Coil 请求。禁用 LazyLayout 预取导致的视口外网络加载，不调用全篇 preload。Coil 负责内存/磁盘缓存和解码，媒体缓存放可重建目录；成功缓存可离线显示，失败保留尺寸稳定占位并只对单图重试。关闭“阅读时加载图片”后所有图片显示已隐藏占位、零下载且不可打开查看器。

图片查看器由当前 Bookmark 的 Image 块构造独立列表，支持双指/双击缩放、长图滚动和左右切换；单图隐藏切换反馈。查看器只持有 imageId 和当前 Bookmark generation，关闭恢复 Reader 原 block 锚点，对象消失或图片开关关闭时立即退出。

**理由**：成熟图片库减少缓存/解码样板，可见性门控确保库能力不会绕过规格的实时网络边界。

**备选与否决**：

- 进入正文即预载全部图片：否决，违反可见才下载。
- 自写完整图片下载、解码和缓存库：否决，成本高且收益不足。
- 仅依赖 LazyColumn 默认预取行为：否决，组合/预取不等于真实可见。
- 打开系统图库查看：否决，难以限定本篇图片并恢复阅读锚点。
- 关闭图片后仍为了查看器预取：否决，违反零网络行为。

### D17：视频、正文链接和原文统一经能力策略打开，媒体单实例并随生命周期收口

**选择**：`ExternalContentNavigator` 接收强类型目标而非任意 Intent。HTTP(S) 原文和正文链接优先使用已验证的应用内方式或 Custom Tabs，失败回落系统网页；临时阅读不写 Bookmark，用户可另行收笺。非 HTTP scheme 必须展示明确系统交付确认，取消不执行。视频卡只在播放地址有效时显示动作；`VideoOpenPolicy` 根据 B-05 矩阵选择已验证的内嵌 WebView 或有效播放页，未知来源不显示内嵌播放器。

内嵌播放由单一 `MediaSessionController` 管理：关闭播放层、离开 Reader 或 onStop 时停止音频、取消加载并释放 WebView；返回后只有明确用户动作才重新播放。外部拉起/网页失败保留正文与阅读锚点，并提供可用 HTTPS 回落。自定义 scheme、无效 URL 和离线状态不得伪装为播放中。

**理由**：统一策略避免每个块自行处理安全和回落；单实例防止双重声音和后台播放。

**备选与否决**：

- 所有视频都交给同一个内嵌播放器：否决，未验证来源可能黑屏或需要登录。
- 为所有网页视频引入通用播放引擎：否决，播放页不等于可直接播放媒体流。
- 任意链接直接隐式拉起外部应用：否决，未知 scheme 缺少确认。
- 播放生命周期仅依赖页面销毁：否决，退到后台时页面可能仍存在。
- 临时链接打开后自动收藏：否决，违反明确收藏边界。

### D18：文件只经 SAF/系统交付，内容嗅探后走 HTML 或流式 JSON 解析

**选择**：目标实现使用 `ACTION_OPEN_DOCUMENT`、系统“打开方式”或文件分享交付导入，使用 `ACTION_CREATE_DOCUMENT` 交付导出；只在授权有效期内读取用户交付 URI，需要跨进程预览时先按上限复制到私有临时文件。MIME/扩展名只作入口提示，最终通过内容嗅探和结构校验区分 HTML/JSON，绝不误入单链接收笺。无需也不请求全量存储权限；对应实现和验收通过前不开放文件入口。

HTML 目标采用 Jsoup 解析浏览器书签结构，按 DL/DT/H3/A 的层级关系还原文件夹和书签；普通网页无有效条目时返回独立空态。JSON 目标采用 Android `JsonReader/JsonWriter` 流式校验和读写，外层 envelope 验证版本、必需数组和关系后再逐实体生成预览；不把整个大文件无界读成字符串。远端 JSON 的 kotlinx.serialization 契约保持不变，文件 DTO 与远端 DTO 不混用。

HTML 语义标记执行以下**默认安全分支**。这是本变更转移规格内的降级取舍，不宣称[历史书签流转规格](../../specs/bookmark-transfer/spec.md)要求的类别同步与标记往返已经交付：

| 输入标记 | 导入映射与保留 | 默认 HTML 导出 |
|---|---|---|
| 顶层 H3 的 `PERSONAL_TOOLBAR_FOLDER="true"` | 忽略属性语义，H3 仍按原名称和层级作为普通文件夹，其书签照常导入；不映射到固定系统文件夹，不生成标签，不持久化 `toolbar` 类别 | 不回写该属性 |
| 顶层 H3 的 `UNFILED_BOOKMARKS_FOLDER="true"` | 忽略属性语义，保留普通文件夹树及成员；不映射到智能视图，不持久化 `unfiled` 类别 | 不回写该属性 |
| 深层标记、非 `true` 值及未知 H3 属性 | 只忽略属性，不影响可验证的名称、层级和成员；不保存原始属性袋 | 不回写 |

目标导入预览以非阻塞说明展示被忽略的语义标记数量，不提供“保留标记”选项。[历史书签流转规格](../../specs/bookmark-transfer/spec.md)中的完整保真会新增 Folder 类别持久化、同步字段和导出契约，超出[本变更转移规格](specs/android-data-transfer/spec.md)当前只承诺层级、归属与创建时间的范围，因此保留为 B-06 明确确认项；若确认纳入，必须先修订规格并联动 B-03，冻结仅顶层生效、深层忽略、同父同名首个类别生效及幂等 fixtures，再更新矩阵，不得由解析器自行扩大范围。

**理由**：SAF 提供最小授权；HTML 容错解析与 JSON 流式校验分别适配格式特性。默认忽略属性而保留普通树，可避免丢失收藏，又不会把尚未确认的类别字段、同步流量或浏览器专有行为伪装成已支持能力。

**备选与否决**：

- 使用文件绝对路径和全量存储权限：否决，违反最小授权。
- 用 XmlPullParser 或正则解析任意书签 HTML：否决，HTML 不一定良构，正则无法可靠还原层级。
- 大 JSON 一次性反序列化为完整对象图：否决，接近上限时容易内存峰值和预览无响应。
- 仅凭 MIME 或扩展名判定格式：否决，文件交付声明不可靠。
- 默认持久化并同步 toolbar/unfiled 类别：不作为默认分支，当前规格和字段契约均未覆盖，须由 B-06 先确认范围；未确认前无选项、无类别写入、无标记回写。
- 丢弃带语义标记的文件夹或其成员：否决，属性无法支持不应扩大为收藏数据丢失。
- 把标记转换为标签、特殊文件夹名或智能视图归属：否决，会捏造源文件不存在的关系。
- 原样保存全部未知 HTML 属性以便未来使用：否决，会形成无边界私有格式，也不等于已验证的语义保真。

### D19：导入默认幂等，合并选项字段化，整体结构与单项失败分离

**选择**：目标 `ImportPreview` 在确认前列出格式、版本、总数、有效/无效、已有/新增和关系问题。JSON 版本或整体结构不支持时确认不可用且零写入；整体有效后，单项非法关系按预览规则处理，合法项继续。HTML 目标按同父同名文件夹 find-or-merge，路径只形成文件夹不生成标签，Bookmark 归最深文件夹并保留合法创建时间；没有文件夹上下文的锚点是合法根级条目，不属于悬空引用。

JSON 的未知/悬空文件夹引用是指 `Bookmark.folderId` 非空，但在本文件 Folder 集合及其确认后的 ID 重映射结果中均无目标；根级 `folderId=null` 是有效归属。不得仅凭本地恰好存在相同外部 ID 就把书签挂到文件未声明的 Folder。目标行为固定为：

1. **预览**：按稳定 itemKey 定位问题，显示缺失引用和预计处理结果，不创建预览 Folder。需新建或按文件合并归属的条目标记为“将跳过”；默认导入已命中现有 URL 且无需变更的条目仍报告已存在并显示当前位置，同时提示文件归属无效、现有位置不变。
2. **提交**：完成 ID 重映射后再次校验引用。新条目引用仍悬空时记 SKIPPED，不写 Bookmark、Folder 或 outbox；已有条目的默认导入保持原事实且不产生版本/outbox；用户选择合并归属但目标悬空时，该合并记 SKIPPED 且不移动。其他合法项继续，单项存储失败仍记 FAILED，不与 SKIPPED 混算。
3. **关系边界**：不得写入原始悬空 ID，不得创建空名或占位 Folder，也不得为让条目入库而默认改到根级。修正文件后重新生成预览；相同有效内容重试继续使用稳定 `importId + itemKey`，不产生重复实体。

默认以规范化 URL 复用已有 Bookmark，文件夹/标签也按确定性 nameKey 复用；字段和关系未变化时不递增版本、不写 outbox。合并选项用 `ImportMergePolicy` 的显式布尔/枚举字段描述，例如仅合并文件夹归属；未选择字段保持原值。目标导入为每项或小组使用稳定操作标识和保存点，结果分别统计新增、合并、已存在、跳过和失败，可定位失败项重试。JSON 中实体 ID 只在无冲突时保留，冲突时生成新 ID 并重映射全部关系；不得覆盖同 ID 的不同实体。

**理由**：默认不变更不产生同步流量；结构错误与内容项错误分离可同时满足零写入和逐项恢复要求。历史规格只规定“导出遇悬空引用落根”，没有规定导入也落根；导入侧跳过无效新关系、保留已有事实，符合本变更逐项失败语义，且避免静默篡改归属。

**备选与否决**：

- 重复导入总是新建：否决，违反幂等。
- 默认覆盖所有元数据：否决，合并必须限于用户选择。
- 整个文件遇到任一内容错误就回滚：否决，规格要求有效内容保留；但整体结构无效仍零写入。
- 盲目保留外部 ID：否决，已有库可能发生身份碰撞，且不能证明文件外 Folder 就是源关系目标。
- 将文件夹路径派生成标签：否决，规格明确禁止。
- 悬空引用在导入时默认落根：否决，会把导出专用的数据保全降级错误扩展成导入归属改写；如未来需要该选项，须先经 B-06 和规格变更确认。
- 为悬空引用生成占位 Folder 或允许坏外键入库：否决，会制造虚假树、污染同步并把问题推迟到阅读和导出。
- 因少量悬空引用拒绝整个结构有效的文件：否决，会连带拒绝可独立导入的合法项。

### D20：导出先生成有界快照并复核范围，系统目标完整写入才算成功；分享只发真实内容

**选择**：目标 `PrepareExportUseCase` 生成格式、范围、Bookmark/Folder/Tag 数量、回收站选项、根级回退数量和 `expectedVersions`。确认时重新查询事实源；数量或版本变化则更新预览并要求确认，不把已删除对象写入。目标导出从 Room 分批读取并流式写私有临时文件，校验条目、层级、关联及预期根级回退计数后再复制到用户选择的 SAF URI；flush/close 和目标失败均不报成功。文件 IO 不占 Room 事务，若写入期间检测到范围代次变化则中止并允许按新范围重试。

本机 Bookmark 的非空 `folderId` 在确认时查无有效 Folder 即为导出悬空引用。目标预览把它计入 Bookmark 总数和 `rootFallbackCount`，以非阻塞警告说明归属不可还原，但不丢弃书签；Folder 在确认前到达或消失时更新 manifest、回退计数和 `expectedVersions`，要求重新确认。验收后的格式行为为：

- **HTML**：无文件夹 Bookmark 与悬空引用 Bookmark 均直接置于根级，后者计入回退数量；保留有效创建时间，不生成占位 H3，不单因悬空引用失败。默认不回写 toolbar/unfiled 属性，规则见 D18。
- **JSON**：悬空引用 Bookmark 保留，文件 DTO 以 `folderId=null` 表达根级，禁止输出无法解析的原始 ID；真实根级与回退根级在预览计数中可区分，其他可解析关系不变。具体线格式由 B-06 冻结，未冻结前 JSON 入口保持 N。

两种格式均不为回退创建 Folder，不把回退计为关联修复或本地数据变更。HTML 目标使用流式 writer 和统一转义，默认文件名含日期，不写标签或本机偏好；JSON 目标携带格式版本和声明的元数据、树、标签、已读/星标/归档状态，不写凭据、诊断、阅读位置或本机设置。空范围默认禁用生成；只有用户明确选择零条文件时才生成明确空结构。

目标系统分享先形成预览并重新核对对象。单条提供有效链接及已有标题或摘要，空标题回退链接；批量只选择非回收站 Bookmark，将全部完整链接按单个空格聚合成一条单行文本。系统仅返回已拉起/未确认/失败等真实状态，无法确认目标应用最终结果时不显示“分享成功”；取消或失败不改本地数据、选择和阅读位置。

**理由**：临时文件、范围版本和最终目标确认避免虚假导出。HTML 根级回退直接遵循历史规格的悬空引用场景；JSON 采用相同的保全书签原则，避免生成不可回读文件。历史规格未规定 JSON 悬空引用，本设计只复用已有根级语义并显式披露信息损失，不新增导入选项或声称恢复原归属；若要求保留原始坏引用或等待远端关系到达，则属于另一项范围决策。

**备选与否决**：

- 预览后不再查询直接导出：否决，会包含已消失对象或过期范围。
- 持有 Room 事务完成全部文件 IO：否决，阻塞本地读写并放大卡死风险。
- 直接向 SAF 目标边生成边报告进度：否决，中断时难以区分完整文件；先写私有临时文件可预检。
- 以“系统面板出现”等同分享完成：否决，目标结果不可由本应用保证。
- 批量分享附加标签、文件夹或换行：否决，违反规定文本形态。
- 导出时跳过悬空引用 Bookmark 或让整次导出失败：否决，前者丢失用户收藏，后者违反历史规格的 HTML 降级要求并放大局部关系问题。
- JSON 原样输出悬空 ID，或两种格式生成占位 Folder：否决，会产生不可回读关系或虚假层级。
- 根级回退不在预览披露：否决，用户无法得知文件不能恢复原归属，容易把降级误认为无损往返。

### D21：设置、同步和诊断只消费真实状态；缓存与全量清理使用不同作用域

**选择**：SettingsViewModel 直接消费 SettingsRepository，显示、字体、行距、主题、图片加载和快照同步开关立即生效；只有已验证选项可见，图片开关与快照开关独立。SyncViewModel 只渲染 SyncEngine 的连接、最近时间、进行中及成功/待处理/冲突/失败，不自行播放无请求进度。DiagnosticsViewModel 离线读取 DiagnosticsRepository，空态默认不可导出；诊断报告 envelope 可带必要应用/格式版本和导出时间，记录项仍只含结果、耗时、错误类别和请求数，导出由用户主动触发且无上传接口。

`CacheCleaner` 只按可重建媒体/临时目录 allowlist 清理，Bookmark、Folder、Tag、快照、阅读位置、设置和 outbox 不动。`LocalDataWiper` 是全量清理独立用例：先持久化 WipeJournal、断开并禁用同步、等待当前请求到安全边界，再清凭据、Room 用户数据、快照/媒体/阅读位置、outbox、诊断和偏好；远端默认不删除。任何残留都保持“未完成”并列出重试范围，重启发现 journal 后继续安全收口，不得自动重新连接并拉回旧数据。

**理由**：真实接口状态防止设置/同步/诊断造假；全量清理跨存储无法原子化，journal 和同步先行断开才能形成可恢复流程。

**备选与否决**：

- 清缓存直接清空整个私有目录：否决，会误删快照、阅读位置和待同步数据。
- 全量清理先删数据库再处理同步：否决，可能残留连接并在下次前台拉回数据。
- 清理失败仍显示完成：否决，规格明确禁止。
- 诊断报告为便于定位加入 URL/查询：否决，敏感边界不可突破。
- 同步页自行实现进度动画：否决，必须来自真实对账状态。

### D22：业务状态模型统一表达错误、离线、权限和生命周期，不覆盖可用内容

**选择**：各 ViewModel 使用 `ContentState`（CONTENT、INITIAL_EMPTY、FILTER_EMPTY、SEARCH_EMPTY、READ_ERROR）与独立 `OperationState`、`ConnectivityState`、`PermissionState`。本地读取错误不得映射为空库，操作失败保留草稿和上下文；离线只影响抓取、未缓存媒体和同步，不影响本地整理、阅读、导入导出。SAF、分享和剪贴板无需额外全量权限；运行时权限若由未来能力引入，仍走底座 PermissionGateway 并按操作降级。

保存草稿只保存恢复所需最小值；长输入/导入文件使用私有临时文件 + ID。所有异步结果携带 query/selection/draft generation，onStop 停止媒体、图片新请求和抓取新派发，onStart 不自动重交已确认写操作。Compose 返回处理只收束临时状态，不吞根页面系统返回。

**理由**：正交状态避免“错误=空”“离线=本地不可用”等常见误判，generation 统一处理对象变化与进程恢复。

**备选与否决**：

- 每页自定义一组松散布尔值：否决，会产生 loading/error/empty 同时成立等非法状态。
- 网络错误覆盖整页本地内容：否决，违反离线可用。
- 为导入导出申请全量存储权限：否决，SAF 已满足。
- 生命周期恢复时重放所有 intent：否决，会重复收藏、删除或分享。

### D23：四组测试文档与能力矩阵同 ID，性能结果必须来自确认设备

**选择**：为收笺、管理、阅读、转移分别维护测试计划与结果文档；每个用例包含矩阵 ID、前置数据、操作步骤、预期本地事实、UI/无障碍状态、异常注入、网络/权限、证据、Owner 和构建哈希。JVM 测试负责纯解析/规范化/排序/reducer/LWW 衔接，Room 设备测试负责事务/迁移/索引，Compose/UI Automator 负责系统交互，受控服务负责抓取和同步失败。千条/千块性能沿用底座外部 Perfetto/FrameMetrics 方案，所有规格阈值逐次达标。

**理由**：矩阵与测试同 ID 可直接找出未验收项；分组文档使两人并行交付仍能汇总完整证据。

**备选与否决**：

- 只保留自动化测试源码而没有验收记录：否决，真实分享、读屏和服务差异难以审计。
- 只做手测记录：否决，解析、事务和并发回归不可持续。
- 在开发机以平均值代替基准设备逐次结果：否决，会掩盖超标运行。

### D24：A 主实现 / B 质量验收，四组契约先 fake 后真实集成

**选择**：延续底座分工，成员A 承担全部生产代码（页面/ViewModel/系统交互、用例、存储、解析、媒体）；成员B 承担全部测试代码、评审、设备/性能验收与证据文档。每组先提交接口、模型、错误码、fake 和 fixtures（成员A 起草、成员B 评审），再由成员A 实现、成员B 并行写测试；成员A 不得用固定成功 fake 作为交付，成员B 不得改变接口后置条件而不更新消费测试。契约冲突在组内评审解决，涉及 Room schema、远端字段、SAF 或生命周期时由成员B 升级评审；每日集成按组运行对应门禁。

**理由**：分工延续底座所有权，接口 fake 提供并行速度，组内 fixtures 保证合并时语义一致。

**备选与否决**：

- 按人各自独立完成整条功能且不共享接口：否决，页面与事务语义会在联调时冲突。
- A 等 B 全部完成后再开发页面：否决，串行延长交付。
- 为赶进度绕过契约评审：否决，schema 和生命周期错误代价更高。

### D25：业务功能以 additive migration 和分组开关灰度，回滚只关闭入口不清数据

**选择**：上线顺序为契约/矩阵 → 收笺与本地管理 → 快照阅读 → 转移与数据控制 → 全量性能。新增列、索引、正文索引、删除组和媒体元数据均通过显式 Room migration；标题排序键和正文索引采用前台幂等回填，元数据列表先可用。每组功能开关只控制入口，不绕过数据约束；未达可交付口径保持 N 级且入口隐藏。回滚优先关闭问题组入口并保留新 schema/数据，再以前向修复恢复；不得通过删表、清库或撤销远端记录掩盖问题。

**理由**：增量迁移和幂等回填保护底座已验证数据；分组降级避免单项媒体或解析故障拖垮全部收藏。

**备选与否决**：

- 业务版本直接重建数据库：否决，会丢失收藏、outbox 和阅读位置。
- 首屏同步回填全部标题/正文：否决，会阻塞首屏和搜索。
- 回滚时删除新功能产生的全部用户数据：否决，回滚不应扩大损失。
- 所有功能一个总开关：否决，无法隔离单组故障。

## Capability Matrix and Definition of Done

### 2.1 矩阵字段与“可交付”口径

矩阵固定字段为：`ID`、用户入口、核心行为、异常/离线/权限/生命周期、接口与数据、测试 ID、性能阈值、级别、Owner、证据链接、双方签字。下表给出设计基线；实现时的测试文档必须补齐执行结果，**本设计中的 M/C 不代表功能已经完成**。

- **M（必须交付）**：四份规格明确承诺的能力，缺少任一项即本组不可交付。
- **C（条件交付）**：只对 B-01/B-05 确认的设备、窗口、网页或媒体形态开放；矩阵外的通用降级仍必须真实可用。
- **N（不开放）**：未实现或未验证，不渲染入口、不显示虚假进度、不写“成功”。N 不算 M 缺陷，但把 M 降为 N 必须经过范围变更。

一项能力只有同时满足以下条件才可标记“可交付”：

1. 入口完成真实 Repository/系统调用，无固定数据、假进度或占位按钮。
2. 正常、空、错误、离线、权限拒绝、内容缺失、对象消失和进程恢复均按矩阵通过。
3. 本地提交、关系、计数、版本/outbox 和跨页面刷新与规格一致。
4. 对应 JVM、设备、UI 测试通过；需要真实服务或系统的场景有设备证据。
5. 读屏名称/角色/状态、焦点顺序、48dp 热区和 200% 字体核心任务通过。
6. 涉及千条/千块的行在确认基准设备逐次达到阈值，并附 Perfetto/请求计数证据。
7. 不含敏感日志、未授权文件访问、阅读位置同步或默认远端删除。
8. 测试文档、已知限制、回滚入口和双方评审记录齐全。

### 2.2 收笺能力矩阵

| ID | 入口与核心交付 | 异常、边界与接口 | 验收证据 | 级别 |
|---|---|---|---|---|
| I01 | 手动输入 → 单条预览 → 确认后立即可见；取消零写入 | `Prepare/ConfirmIntakeUseCase`；本地失败保留预览 | INTAKE-UI-001、INT-DB-001 | M |
| I02 | 只接受显式 HTTP/HTTPS | 无 scheme、纯文本和危险 scheme 拒绝；`LinkNormalizer` | INTAKE-UNIT-001 fixtures | M |
| I03 | 查重和保存共用规范化 URL | fragment/确认跟踪参数移除，内容参数保留 | INTAKE-UNIT-002 golden fixtures | M |
| I04 | 重复返回文件夹路径或回收站位置 | 总数不增；确认时再次查 Room | INTAKE-INT-002 | M |
| I05 | 批量逐条预览、识别数、移除和完整 URL 查看 | LazyColumn；草稿私有文件；移除项不落库 | INTAKE-UI-002、PERF-IN-001 | M |
| I06 | 新增/已存在/无效/失败分项报告和单项重试 | 独立事务与 operationId；成功项不回滚 | INTAKE-INT-003 计数守恒 | M |
| I07 | 系统文本/链接分享进入单条或批量预览 | 确认前零写入，取消无收藏 | INTAKE-SYS-001 | M |
| I08 | 用户点击粘贴才读取剪贴板并展示识别结果 | 无链接/读取失败零写入；无后台读取 | INTAKE-SYS-002、隐私检查 | M |
| I09 | 外部 HTTP 链接交付复用统一确认流程 | 不因来源绕过校验；`IntakeSource.EXTERNAL` | INTAKE-SYS-003 | M |
| I10 | 支持窗口中外部拖入复用收笺和去重 | 非链接零写入；应用内整理手势优先 | INTAKE-SYS-004 窗口矩阵 | C |
| I11 | 空输入、未识别链接各有独立空态和下一步 | 确认禁用，不创建空 Bookmark | INTAKE-UI-003 | M |
| I12 | 飞行模式本地保存、待抓取/待同步真实可见 | 不等待远端；重启仍在 | INTAKE-DEVICE-001 | M |
| I13 | 元数据/正文/可选增强失败仍保存并给回退标题 | 提交后抓取；版本守卫回写；可打开原文 | INTAKE-INT-004 故障注入 | M |
| I14 | 本地保存失败明确未收藏、输入可恢复 | 重试同 operationId，至多一条 | INTAKE-INT-005 | M |
| I15 | 长链接/长文本完整校验与保存 | 仅显示省略；完整值可核验，无显示截断落库 | INTAKE-UNIT-003、UI-004 | M |
| I16 | 已有目标确认前消失后重新判定 | 不打开已删详情；可按当前事实新增 | INTAKE-INT-006 | M |
| I17 | 1000 项预览可滚动、可操作、进度真实 | 预览 ≤2s；新增+已存在+无效+失败=1000 | INTAKE-PERF-001 | M |
| I18 | 未验证收笺形式无入口 | 能力注册表只返回真实动作 | 全组入口审查 | M |

### 2.3 笺流与整理能力矩阵

| ID | 页面与核心交付 | 异常、边界与接口 | 验收证据 | 级别 |
|---|---|---|---|---|
| L01 | LibraryScreen 显示本地真实 Bookmark 和计数 | Room/Paging；提交后刷新，无占位数据 | LIB-UI-001、DB-001 | M |
| L02 | 初始空库/智能视图空/筛选空/搜索空分别引导 | `ContentState` 不混淆空态 | LIB-UI-002 | M |
| L03 | 读取失败显示错误和重试，保留条件及滚动上下文 | READ_ERROR 不映射为空库 | LIB-UI-003 故障注入 | M |
| L04 | 离线浏览、搜索、编辑、移动、标签和删除完整可用 | 同步状态独立；重启保持 | LIB-DEVICE-001 | M |
| L05 | 全部/未读/星标/归档/回收站及真实计数 | 互斥状态由 SmartView 清除；操作后收敛 | LIB-DB-002 | M |
| L06 | 文件夹+标签+关键词+智能视图交集及条件 chips | `LibraryQuery`；逐项/全部清除 | LIB-DB-003、UI-004 | M |
| L07 | 最新/最早/标题/域名作用于完整筛选并回第一页 | 四种全序含 ID 决胜；新 Paging generation | LIB-DB-004 | M |
| L08 | 中文无声调拼音、拉丁忽略大小写、空标题回退、`#` 组 | 预计算 titleSortKey/titleInitial | LIB-UNIT-001 多语言 fixtures | M |
| L09 | 排序偏好在重启/重建/筛选变化后保持 | 仅 SettingsRepository，本机不同步 | LIB-DEVICE-002、SYNC-ASSERT | M |
| L10 | 标题/摘要/域名/备注/正文大小写不敏感子串搜索 | 元数据 OR BodyIndex；无语义搜索前置 | LIB-DB-005 | M |
| L11 | 正文命中标记和上下文片段 | 片段失败回退原摘要，结果与游标不变 | LIB-UNIT-002 | M |
| L12 | 索引前台回填不阻塞首屏和元数据搜索 | 未覆盖正文暂不命中；完成后 Room 刷新 | LIB-DB-006 | M |
| L13 | 连续分页和分组跳转无重复/遗漏 | keyset 游标、失效重载、结果更新提示 | LIB-PAGING-001 | M |
| L14 | 多选移动/已读/星标/归档/删除及一次一致刷新 | `BatchWriteCoordinator`；选择只存 ID | LIB-INT-001 | M |
| L15 | 批量成功/跳过/失败真实分项，消失项跳过 | SAVEPOINT 回滚单项；失败不冒成功 | LIB-INT-002 | M |
| L16 | 文件夹树层级、展开、含后代计数；过滤只看直属 | 递归计数与直属查询分开 | LIB-DB-007 | M |
| L17 | 新建/改名/移动保持同父唯一且禁止循环 | 同事务校验，非法操作零关系变化 | LIB-DB-008 | M |
| L18 | 文件夹子树和成员一起回收；单条/整组恢复 | deletionGroup；祖先链、冲突显式处理 | LIB-INT-003 | M |
| L19 | 标签新建/改名/合并/删除实时更新关联和计数 | 合并不删 Bookmark；复合关联去重 | LIB-INT-004 | M |
| L20 | 当前筛选随源标签合并迁移，无关标签不改筛选 | `LibraryQueryReducer` 同事务后收敛 | LIB-VM-001 | M |
| L21 | 详情编辑标题/备注/文件夹/标签一次一致提交 | 校验/写失败保留输入；标题重排 | LIB-INT-005 | M |
| L22 | 显式已读/未读，未读视图和行状态立即更新 | 离线在本地提交，不等远端 | LIB-DB-009 | M |
| L23 | 星标/归档驱动当前视图，默认流排除归档 | 详情显示新状态；归档视图可查 | LIB-UI-005 | M |
| L24 | 回收站 30 天恢复文件夹/标签/星标/归档/已读 | 到期前不物理删除；关系仍有效才恢复 | LIB-DB-010 | M |
| L25 | 彻底删除/清空回收站明确不可恢复和数量 | 取消零变化；确认走墓碑/PurgeJournal | LIB-UI-006、INT-006 | M |
| L26 | 列表/详情/选择在对象删除或不可用后一致腾空 | 软删关普通入口；墓碑取消正文媒体 | LIB-LIFE-001 | M |
| L27 | 旧列表/搜索/详情响应不得覆盖新条件/对象 | generation + flatMapLatest + id 守卫 | LIB-VM-002 延迟 fake | M |
| L28 | 长标题/备注/名称列表安全省略，详情完整可读 | 搜索/排序/保存使用完整原值 | LIB-UI-007、UNIT-003 | M |
| L29 | 返回先关菜单/选择器/批量态，再详情和页面历史 | 保留已提交结果与列表上下文 | LIB-SYS-001 | M |
| L30 | 1000 条筛选/排序/搜索首屏 ≤1s；滚动冻结 ≤500ms | 预计算排序键、索引、keyset Paging | LIB-PERF-001 | M |
| L31 | 未验证整理动作不出现在菜单 | 动作注册表与能力矩阵一致 | 全组菜单审查 | M |

### 2.4 阅读与媒体能力矩阵

| ID | 页面与核心交付 | 异常、边界与接口 | 验收证据 | 级别 |
|---|---|---|---|---|
| R01 | Reader 按快照顺序显示已支持文字/列表/引用/链接/图片/视频 | sealed ArticleBlock；未知块安全降级不重排 | READER-UNIT-001 fixtures | M |
| R02 | 无快照显示真实空态及当前可用获取/原文动作 | 不渲染假正文；无可用动作时不显示按钮 | READER-UI-001 | M |
| R03 | 损坏/截断/不支持版本与无正文明确区分 | 完整校验失败不冒充全文；Bookmark 保留 | READER-INT-001 | M |
| R04 | 离线显示本地正文和已缓存媒体 | 未缓存媒体离线占位，不自动外跳或清位置 | READER-DEVICE-001 | M |
| R05 | 当前对象删除后停止正文媒体并安全退出 | generation 取消旧内容，无残留操作入口 | READER-LIFE-001 | M |
| R06 | 长文所有块可达，媒体到达不重置位置 | LazyColumn 稳定 key；不固定截断 | READER-PERF-001、UI-002 | M |
| R07 | 字体/行距/主题立即生效并重启保持 | 只改本机显示偏好，不改快照或 URL | READER-DEVICE-002 | M |
| R08 | 每篇位置独立在本机恢复 | snapshotHash+blockKey+offset；防抖保存 | READER-DB-001 | M |
| R09 | 正文更新后位置失效回最近文字块或起点并提示 | blockKey→ordinal→start 回落链 | READER-UNIT-002 | M |
| R10 | 阅读位置不上传、下载、合并、导出或被远端覆盖 | DTO 白名单和 outbox 断言 | READER-SYNC-001 | M |
| R11 | 阅读器不自行开启快照同步，本地已有快照优先 | 默认关时无远端快照请求 | READER-SYNC-002 | M |
| R12 | 图片仅真实进入视口后下载，缓存命中不重复请求 | VisibilityTracker；无全篇 preload | READER-NET-001 | M |
| R13 | 已缓存图片离线可用，加载不改变文字锚点 | Coil 磁盘缓存；稳定 key/占位 | READER-DEVICE-003 | M |
| R14 | 下载/解码失败有稳定占位和单图重试 | 不整页空白、不无限请求、文字可读 | READER-NET-002 | M |
| R15 | “阅读时加载图片”默认开；关闭零下载且禁查看器 | 设置重启保持；隐藏占位不可点击 | READER-UI-003、NET-003 | M |
| R16 | 本篇图片全屏查看、缩放、长图滚动、切换和原位返回 | 单图无假切换；对象消失立即关闭 | READER-UI-004 | M |
| R17 | 媒体地址/替代文本/封面/标题/时长/简介不进文字语义 | 字符数/摘要/复制/索引只取文字块 | READER-UNIT-003 | M |
| R18 | 视频卡显示已知信息，缺封面/简介安全省略 | 无有效地址不显示播放动作 | READER-UI-005 | M |
| R19 | 视频只使用已验证内嵌或系统播放页 | 未验证内嵌回落有效网页，不显示假播放器 | READER-SYS-001 平台矩阵 | M；内嵌 C |
| R20 | 视频拉起/播放失败保留正文位置并提供网页回落 | 离线不伪装播放中；外部应用不存在可提示 | READER-SYS-002 | M |
| R21 | 关闭、离开或退后台停止音频和加载，无双重声音 | MediaSessionController 单实例；明确动作再播 | READER-LIFE-002 | M |
| R22 | 正文链接临时阅读/系统网页，不自动收藏，返回原位 | 可另行明确收笺；本地总数不自动变化 | READER-SYS-003 | M |
| R23 | 链接失败保留正文；非 HTTP scheme 明确确认 | 取消不交付、不收藏、不反复跳转 | READER-SYS-004 | M |
| R24 | 打开原文使用保存的完整链接并有系统网页回落 | 失败保留 Bookmark 与阅读上下文 | READER-SYS-005 | M |
| R25 | 正文/占位/视频/设置读屏、焦点和大字体可操作 | 链接/选择/播放不遮挡，动作按内容顺序 | READER-A11Y-001 | M |
| R26 | 1000 文字块及混合媒体首屏 ≤1s，冻结 ≤500ms | 只加载可见图片，懒渲染全部块 | READER-PERF-001 | M |
| R27 | 未验证提取、播放、查看器和格式无可用入口 | 仅真实说明和已验证降级 | 全组动作审查 | M |

### 2.5 导入导出、分享与数据控制能力矩阵

以下均为目标及验收通过后的行为，不表示解析器、文件入口或格式支持已经存在；证据未补齐前不得标记可交付。

| ID | 页面与核心交付 | 异常、边界与接口 | 验收证据 | 级别 |
|---|---|---|---|---|
| T01 | SAF/打开方式/文件分享直达 HTML/JSON 导入预览 | 内容嗅探；确认前零写入；不误入收笺 | TRANSFER-SYS-001 | M |
| T02 | HTML 恢复多级文件夹、最深归属和创建时间；语义标记默认只忽略属性 | 同父同名合并；普通树和成员保留；不写类别、路径标签或回写属性 | TRANSFER-UNIT-001 fixtures | M |
| T03 | JSON 校验版本、必需字段和实体关系，悬空 folderId 可定位 | 未来版本/整体无效零写入；未知引用进入预览问题且不保留坏外键 | TRANSFER-UNIT-002 | M |
| T04 | 空文件、无书签 HTML、无实体 JSON 独立空态 | 不创建空文件夹/Bookmark，不报成功 | TRANSFER-UI-001 | M |
| T05 | 导入前执行已声明大小和条目上限 | 超限零写入；近上限不静默截断 | TRANSFER-LIMIT-001 | M |
| T06 | 默认重复导入幂等，复用位置且无额外同步变更 | URL/nameKey 查重；含标记文件重复导入也无类别写入、rev/outbox 变化 | TRANSFER-INT-001 | M |
| T07 | 合并预览明确字段和数量，只改授权范围 | ImportMergePolicy；未选字段不变；合并目标悬空时不移动 | TRANSFER-INT-002 | M |
| T08 | 新增/合并/已存在/跳过/失败分项，失败可定位重试 | 悬空新项/合并跳过，已有默认项不改；不创建占位 Folder 或默认落根 | TRANSFER-INT-003 | M |
| T09 | HTML/JSON/诊断导入导出离线可用 | 不依赖账号、网络或同步成功 | TRANSFER-DEVICE-001 | M |
| T10 | 导出预览明确格式、Bookmark/Folder/Tag、回收站和根级回退数量 | 确认时重新核对范围；悬空 Bookmark 计入总数且不静默丢弃 | TRANSFER-UI-002 | M |
| T11 | HTML 重建树、根级/悬空回退条目和创建时间，文件名含日期 | 正确转义；无占位 H3；不含标签、本机偏好或默认不支持的标记属性 | TRANSFER-ROUNDTRIP-001 | M |
| T12 | JSON 还原可解析元数据、树、标签和已读/星标/归档 | 悬空 folderId 输出 null 根级；不含坏引用、凭据、诊断、位置和设置 | TRANSFER-ROUNDTRIP-002 | M |
| T13 | 空范围默认禁用生成；显式零条文件有明确空结构 | 不创建伪装成功的非空文件 | TRANSFER-UI-003 | M |
| T14 | 仅 SAF 目标完整写入/关闭后报成功 | 取消/不可写/中断为取消或失败，可重试 | TRANSFER-SYS-002 故障注入 | M |
| T15 | 长文本、换行、非 ASCII 和标记符号往返保真 | 预览省略不进文件；统一转义 | TRANSFER-UNIT-003 | M |
| T16 | 行/详情/Reader 分享先预览，含链接和标题/摘要 | 空标题回退链接；当前对象复核 | TRANSFER-SYS-003 | M |
| T17 | 批量分享为一条单空格分隔单行完整链接文本 | 仅非回收站 Bookmark；文件夹/回收站无动作 | TRANSFER-UNIT-004、SYS-004 | M |
| T18 | 分享不可用/失败/取消不显示成功且可重试 | 本地数据、选择和阅读位置不变 | TRANSFER-SYS-005 | M |
| T19 | 文件交互只访问用户交付 URI | 不申请全量存储权限；权限拒绝仍可 SAF | TRANSFER-PERM-001 | M |
| T20 | 设置仅显示真实项并立即本机持久化 | 图片与快照开关独立，默认偏好不同步 | TRANSFER-DEVICE-002 | M |
| T21 | 同步页显示真实连接、最近时间、进行中和四类计数 | 手动入口调用 SyncEngine，无假进度 | TRANSFER-SYNC-001 | M |
| T22 | 离线/认证/限流/服务/本地错误分别呈现恢复动作 | 不阻塞收藏、阅读和转移 | TRANSFER-SYNC-002 | M |
| T23 | 诊断离线查看、用户主动导出、默认不上传 | 报告白名单；无 URL/正文/凭据/查询 | TRANSFER-SEC-001 canary | M |
| T24 | 空诊断不可导出；读取/导出失败可重试且保留记录 | 取消不报成功，不创建空成功报告 | TRANSFER-UI-004 | M |
| T25 | 清缓存只清可重建临时文件 | 收藏/快照/位置/设置/outbox 全保留 | TRANSFER-WIPE-001 | M |
| T26 | 全量清理明示数量/不可恢复/远端默认不删并断开同步 | 清凭据、关系、快照、媒体、位置、队列和诊断 | TRANSFER-WIPE-002 | M |
| T27 | 清理失败保留“未完成”和可重试范围，应用安全可入 | WipeJournal；同步保持断开；残留不冒完成 | TRANSFER-WIPE-003 | M |
| T28 | 导入/导出/分享确认前对象变化重新核对范围 | expectedVersions；Folder 到达/消失同步更新回退数，不导出已删除 Bookmark | TRANSFER-RACE-001 | M |
| T29 | 1000 条导入预览 ≤3s，HTML/JSON 导出 ≤5s，关系与回退计数守恒 | 流式解析/写入，固定基准设备 | TRANSFER-PERF-001 | M |
| T30 | 未支持文件、选项、标记保真、分享目标和清理能力无入口 | 只显示真实动作；未确认的导入落根选项和类别保真保持 N | 全组入口审查 | M |

任务追踪沿用 [tasks.md](tasks.md) 的 1.7（B-06）、3.6（契约/fixtures）、9.2–9.7（HTML/JSON 预览与提交）、10.1–10.7（导出与复核）及 11.8（T 组总验收），不新增矩阵 ID 或任务。上述引用只明确实现和证据落点，不表示任务已完成；未确认的增强保持 N 且无入口。

## Architecture and Contracts

### 3.1 组件与依赖方向

```plantuml
@startuml
package "feature" {
  [IntakeScreen\nIntakeViewModel] as Intake
  [Library / Detail\nViewModels] as Library
  [Reader / ImageViewer\nViewModels] as Reader
  [Import / Export / Settings\nViewModels] as Transfer
}
package "use cases" {
  [Prepare / Confirm Intake] as IntakeUc
  [Observe Query / Batch Write] as LibraryUc
  [Read Article / Position / Media] as ReaderUc
  [Import / Export / Share / Wipe] as TransferUc
}
package "foundation contracts" {
  interface LibraryRepository
  interface SettingsRepository
  interface SnapshotStore
  interface SyncEngine
  interface DiagnosticsRepository
}
[LibraryWriteCoordinator] as Writer
[SnapshotParser] as Parser
[ReaderVisibilityTracker] as Visibility
[SAF + Sharesheet] as Android
[Room / DataStore / Private files] as Local

Intake --> IntakeUc
Library --> LibraryUc
Reader --> ReaderUc
Transfer --> TransferUc
IntakeUc --> LibraryRepository
IntakeUc --> Writer
LibraryUc --> LibraryRepository
LibraryUc --> Writer
ReaderUc --> SnapshotStore
ReaderUc --> SettingsRepository
ReaderUc --> Parser
ReaderUc --> Visibility
TransferUc --> LibraryRepository
TransferUc --> SettingsRepository
TransferUc --> SyncEngine
TransferUc --> DiagnosticsRepository
TransferUc --> Android
Writer --> Local
Parser --> Local
Visibility --> Local
@enduml
```

新增接口仍位于 `core/contracts`，实现由组合根注入。UI 不接触 Room entity、快照文件路径、JSON/XML DTO、OkHttp Response 或原始系统 URI；这些均在用例/实现层转换为领域对象和封闭错误。

### 3.2 页面、ViewModel 与用例责任

| 页面/系统入口 | ViewModel | 用例与底座接口 | 必须持有的状态与边界 |
|---|---|---|---|
| 手动/批量/分享/粘贴/外链/拖放收笺预览 | `IntakeViewModel` | Prepare/ConfirmIntake、DraftStore、LinkExtractor/Normalizer、LibraryRepository | draftId、条目选择、进度、分项结果；确认前零 Bookmark |
| 笺流、智能视图、筛选排序、搜索、批量 | `LibraryViewModel` | ObserveLibrary、LibraryQueryReducer、BatchWriteCoordinator | LibraryQuery、generation、Paging、选择 ID、滚动状态 |
| 文件夹树和标签管理 | `OrganizerViewModel` | ObserveTree/Tags、Folder/TagCommands | 展开节点、删除组、合并目标、冲突结果 |
| Bookmark 详情编辑 | `DetailViewModel` | ObserveBookmark、UpdateDetail、Delete/Restore | selectedId+generation、未提交草稿、校验错误 |
| 正文阅读与设置 | `ReaderViewModel` | ReadArticle、ReadingPositionStore、SettingsRepository、Capture/Navigator | Bookmark 身份、快照代次、ReaderSettings、阅读锚点、媒体状态 |
| 本篇图片查看器 | `ImageViewerViewModel` | ImageRepository、ReaderVisibilityTracker | 当前 Bookmark/imageId、缩放/滚动；离开恢复 Reader 锚点 |
| 视频和链接临时层 | `ExternalContentViewModel` | VideoOpenPolicy、ExternalContentNavigator、MediaSessionController | 当前目标、可用回落、单实例播放；onStop 停止 |
| 导入预览与结果 | `ImportViewModel` | Prepare/ConfirmImport、ImportParser、ImportMergePolicy | URI 私有副本 ID、格式版本、预览数量、选项、逐项结果 |
| 导出预览与结果 | `ExportViewModel` | Prepare/WriteExport、ExportManifest、SAF writer | 范围、expectedVersions、目标状态；取消不冒成功 |
| 系统分享预览 | `ShareViewModel` | PrepareShare、ExternalContentNavigator | 当前 ID/版本、单条或聚合文本、真实拉起状态 |
| 设置与同步 | `SettingsViewModel`、`SyncViewModel` | SettingsRepository、SyncEngine | 只消费真实设置/连接/结果；无独立假状态 |
| 诊断和数据控制 | `DiagnosticsViewModel`、`DataControlViewModel` | DiagnosticsRepository、CacheCleaner、LocalDataWiper | 空态、导出状态、清理进度、残留范围、WipeJournal |

### 3.3 收笺与抓取接口

```kotlin
interface IntakeUseCases {
    suspend fun prepare(request: PrepareIntakeRequest): AppResult<IntakeDraft>
    suspend fun removeItem(draftId: DraftId, itemId: IntakeItemId): AppResult<IntakeDraft>
    fun confirm(draftId: DraftId, batchId: BatchId): Flow<IntakeProgress>
    suspend fun cancel(draftId: DraftId): AppResult<Unit>
}

interface LinkNormalizer {
    fun extract(raw: String): List<LinkCandidate>
    fun normalize(candidate: LinkCandidate): AppResult<NormalizedUrl>
}

interface MetadataCaptureUseCase {
    suspend fun capture(bookmarkId: BookmarkId, expectedVersion: VersionStamp): AppResult<CaptureOutcome>
}

interface ArticleCaptureUseCase {
    suspend fun capture(bookmarkId: BookmarkId, expectedVersion: VersionStamp): AppResult<CaptureOutcome>
}

interface ExtractionProvider {
    val capability: ExtractionCapability
    suspend fun extract(request: ExtractionRequest): AppResult<ExtractedArticle>
}
```

`PrepareIntakeRequest` 的 `source` 是 MANUAL/BATCH/SHARE/PASTE/EXTERNAL/DRAG 封闭枚举。`confirm` 的每个 Flow 元素都由真实已完成事务产生；Flow 被取消或进程退出后，草稿和已完成 operationId 仍在，重试只处理未完成项。CaptureOutcome 只表达成功、待获取、不支持或失败，不改变 Bookmark 已保存事实。

### 3.4 管理、阅读和转移接口

```kotlin
interface CollectionRepository : LibraryRepository {
    fun observeLibrary(query: LibraryQuery): Flow<PagingData<BookmarkSummary>>
    fun observeCounts(query: LibraryQuery): Flow<LibraryCounts>
    suspend fun executeBatch(command: BatchBookmarkCommand): AppResult<BatchOperationReport>
    suspend fun deleteFolderTree(id: FolderId, operationId: OperationId): AppResult<DeletePreview>
    suspend fun restoreDeletionGroup(command: RestoreCommand): AppResult<RestoreOutcome>
    suspend fun mergeTag(source: TagId, target: TagId, operationId: OperationId): AppResult<TagMergeOutcome>
}

interface ReaderRepository {
    fun observeReader(bookmarkId: BookmarkId): Flow<ReaderState>
    suspend fun savePosition(position: ReadingPosition): AppResult<Unit>
    suspend fun retrySnapshot(bookmarkId: BookmarkId): AppResult<Unit>
}

interface SnapshotParser {
    suspend fun parse(handle: SnapshotHandle): AppResult<SnapshotDocument>
}

interface ImageRepository {
    fun observeImage(request: ReaderImageRequest): Flow<ReaderImageState>
    suspend fun retry(imageId: ImageId): AppResult<Unit>
}

interface ExternalContentNavigator {
    suspend fun open(target: ExternalContentTarget): AppResult<ExternalOpenOutcome>
}

interface TransferUseCases {
    suspend fun prepareImport(request: ImportRequest): AppResult<ImportPreview>
    fun confirmImport(previewId: PreviewId, policy: ImportMergePolicy): Flow<ImportProgress>
    suspend fun prepareExport(request: ExportRequest): AppResult<ExportManifest>
    suspend fun writeExport(manifest: ExportManifest, target: SafTarget): AppResult<ExportOutcome>
    suspend fun prepareShare(request: ShareRequest): AppResult<SharePreview>
}

interface LocalDataWiper {
    suspend fun preview(): AppResult<DataWipePreview>
    suspend fun execute(confirmation: DataWipeConfirmation): AppResult<DataWipeOutcome>
    suspend fun resumeIncomplete(): AppResult<DataWipeOutcome>
}
```

`CollectionRepository` 是底座接口的业务扩展并委托同一 LibraryWriteCoordinator，不是第二套存储。`ReaderState` 必须同时携带 Bookmark 是否存在、快照状态和 generation；SnapshotParser 不能返回一个缺少身份的通用块列表。Transfer 的所有 previewId/manifest 在确认时均需重读事实或校验私有输入副本。

## Data Models

### 4.1 字段确认与同步边界

以下是**业务领域和本地存储建议**，不是已经确认的远端或文件线格式。规格明确的语义标为“规格语义”；新增字段名、类型和序列化表示均需 B-03～B-06 对应契约冻结。涉及远端回写的字段必须先经底座同步评审；ReadingPosition、ReaderSettings、LibraryQuery、IntakeDraft 和诊断永远不进入远端 Bookmark payload。

### 4.2 本地领域模型

| 模型 | 增量字段与身份 | 关键不变量 / 确认状态 |
|---|---|---|
| `Bookmark` 增量 | `createdAt`、`summary`、`note`、`readState`、`starred`、`archived`、`titleSortKey`、`titleInitial`、`domainSortKey`、`deletionGroupId`、`deletedDirectly`、`metadataState`、`snapshotState` | 规格要求元数据、状态、排序和恢复语义；字段类型、默认值、远端可写范围待 B-03/B-04 确认；完整原值不被显示截断修改 |
| `IntakeDraft` | `draftId`、`source`、`rawInputUri/privatePath`、`items`、`createdAt`、`status` | 未确认事实；草稿文件有界且取消可删；不上传、不导出、不进入普通列表 |
| `IntakeItem` | `itemId`、`rawText`、`candidateUrl`、`normalizedUrl`、`selected`、`validation`、`existingBookmarkId`、`resultError` | itemId 在 draft 内稳定；保存显示值与完整 normalizedUrl 分离；确认时 existing 字段只作提示不作事实依据 |
| `LibraryQuery` | `smartView`、`folderId`、`tagId`、`searchText`、`sort`、`queryGeneration` | 不可变值对象；空关键词恢复普通列表；folder 默认直属；新 generation 使旧结果无效 |
| `SortCursor` | 当前排序键、`bookmarkId`、`generation`、方向 | 与排序全序一一对应；跨 generation/筛选不可复用；具体编码为设计建议 |
| `BatchBookmarkCommand` | `batchId`、`selectedIds`、`action`、`targetFolderId`、期望状态 | 确认时重读事实；每项独立 SAVEPOINT；成功/跳过/失败计数守恒 |
| `DeletionGroup` | `groupId`、根 Folder/Bookmark、直接删除 ID、子树 ID、成员 ID、删除时间 | 软删组只作恢复关系；不能代替彻底删除 Tombstone；组内容变化后重新核对 |
| `BookmarkBodyIndex` | `bookmarkId`、原始 `bodyText`、`searchText`、`snapshotHash`、`indexState` | 只含文字块；hash 旧则重建；索引失败不删除 Bookmark/快照；正文独有词可命中 |
| `ReadingPosition` | `bookmarkId`、`snapshotHash`、`blockKey`、`blockOrdinal`、`textOffset`、`updatedAt` | Bookmark 主键；同文精确、异文最近回落；仅本机，永不同步/导出 |
| `ReaderSettings` | `fontScale`、`lineSpacing`、`theme`、`loadImages=true` | 显示设置立即生效且本机持久化；不改变正文和 URL；具体档位可在不改变范围下由 UI 评审 |
| `WipeJournal` | `wipeId`、`phase`、`remainingScopes`、`lastError`、开始/完成状态 | 私有持久化；同步先断开；所有 scope 清空前不得完成；重启可恢复 |

### 4.3 快照块模型

```kotlin
data class SnapshotDocument(
    val schemaVersion: Int,
    val bookmarkId: BookmarkId,
    val contentHash: String,
    val title: String?,
    val blocks: List<ArticleBlock>
)

sealed interface ArticleBlock {
    val blockKey: String

    data class Heading(
        override val blockKey: String,
        val level: Int,
        val content: TextContent
    ) : ArticleBlock

    data class Paragraph(override val blockKey: String, val content: TextContent) : ArticleBlock
    data class ListBlock(override val blockKey: String, val ordered: Boolean, val items: List<TextContent>) : ArticleBlock
    data class Quote(override val blockKey: String, val content: TextContent) : ArticleBlock
    data class Image(override val blockKey: String, val image: ImageContent) : ArticleBlock
    data class Video(override val blockKey: String, val video: VideoContent) : ArticleBlock
    data class Unknown(override val blockKey: String, val fallbackText: String?) : ArticleBlock
}

data class TextContent(val text: String, val links: List<TextLink>)
data class TextLink(val start: Int, val endExclusive: Int, val target: String)
data class ImageContent(
    val imageId: ImageId,
    val url: String,
    val altText: String?,
    val width: Int?,
    val height: Int?
)
data class VideoContent(
    val videoId: VideoId,
    val playPageUrl: String?,
    val platform: String?,
    val coverUrl: String?,
    val title: String?,
    val durationText: String?,
    val description: String?
)
```

- `blockKey` 只须在单篇单版本内稳定；阅读位置另存 ordinal 应对新版本。具体生成规则由 B-05 fixtures 确认。
- TextLink 区间使用码点边界，解析后校验 `0 <= start < end <= text.length` 的对应码点映射；非法链接区间忽略链接但保留文字。
- Image/Video 的所有字段都不进入正文索引、字符统计、摘要和选择复制；只有 Image.url 在允许时触发媒体加载，Video.playPageUrl 决定是否存在播放动作。
- 核心块字段缺失或快照截断进入 READ_ERROR；Unknown.fallbackText 可显示，否则忽略该块，不影响其余块顺序。
- schemaVersion、contentHash 和具体字段线格式是待确认项，不因这里的 Kotlin 形状而视为 fixtures 已批准。

### 4.4 转移与分享模型

| 模型 | 字段建议 | 约束与敏感边界 |
|---|---|---|
| `ImportPreview` | `previewId`、格式、schemaVersion、私有输入 ID、总/有效/新增/已有/无效数、文件夹/标签预览、`ignoredSemanticMarkerCount`、`folderReferenceIssues`、支持的 mergePolicy | 整体版本/结构不支持时不可确认；列表项使用分页/懒加载；忽略标记和悬空引用按 D18/D19 预览，省略显示不改变字段 |
| `ImportMergePolicy` | `mergeFolderOnly`、可选的显式元数据字段集、是否保留文件创建时间 | 默认不改变已有字段；每项计数和变更范围可预览；具体选项由 B-06 确认 |
| `ExportManifest` | `manifestId`、格式、范围、includeTrash、Bookmark/Folder/Tag 数、`rootFallbackCount`、`expectedVersions`、默认文件名 | 确认重新核对；悬空 Bookmark 保留并计入根级回退；实际输出与 manifest 一致；不含凭据/设置/阅读位置/诊断 |
| `SharePreview` | 单条 `title/summary/url` 或批量 `links`、来源 ID/版本、聚合文本 | 批量仅非回收站 Bookmark，单空格单行；无标题回退 URL；不夹带标签和归属 |
| `DiagnosticReport` | 报告格式/应用版本、导出时间、记录列表 | 记录项仍只有结果、耗时、错误类别、请求数；无 URL、正文、凭据和搜索词 |
| `DataWipePreview/Outcome` | 各 scope 数量、不可恢复提示、远端不删说明、成功/残留 scope、错误类别 | 取消零变化；全部完成才成功；失败同步仍断开且可重试 |

### 4.5 增量错误模型

| 场景 | 封闭错误码建议 | 用户与数据结果 |
|---|---|---|
| 无显式安全 scheme / 未识别链接 | `INTAKE_NO_SAFE_URL` | 可修正提示，零写入 |
| 本地单项保存失败 | `LOCAL_WRITE_FAILED` | 保留草稿/项，重试同 operationId |
| 已存在目标预览后消失 | 不直接报错，确认时重新查重 | 按当前事实新增或返回新位置 |
| 查询失败 / 对象不可用 | `LOCAL_READ_FAILED` / `BOOKMARK_UNAVAILABLE` | 前者保留条件可重试，后者腾空详情/Reader |
| 排序键或索引回填失败 | `DERIVED_INDEX_FAILED` | 保留元数据功能，记录本地错误并允许重建，不伪造正文命中 |
| 快照缺失/损坏/未来版本 | `SNAPSHOT_MISSING` / `SNAPSHOT_CORRUPT` / `UNSUPPORTED_SCHEMA` | 与空态区分，Bookmark 保留，可重试/原文 |
| 图片离线未缓存 / 解码失败 | `MEDIA_OFFLINE` / `MEDIA_DECODE_FAILED` | 稳定占位，单图重试，正文继续 |
| 视频/链接没有已验证动作 | `EXTERNAL_TARGET_UNSUPPORTED` / `EXTERNAL_OPEN_FAILED` | 不显示假动作或提供真实网页回落 |
| 文件过大/格式不支持 | `IMPORT_TOO_LARGE` / `IMPORT_UNSUPPORTED` | 预览前拒绝，零写入并显示实际上限 |
| JSON 整体无效 / 单项关系无效 | `IMPORT_STRUCTURE_INVALID` / `IMPORT_ITEM_INVALID` | 前者零写入；后者按预览跳过/失败并保留合法项 |
| SAF 目标取消/不可写 | `USER_CANCELLED` / `EXPORT_WRITE_FAILED` | 不显示成功，保留预览，收藏不变 |
| 清理有残留 | `DATA_WIPE_INCOMPLETE` | 明示未完成、同步断开、允许按 scope 重试 |

## Verification and Test Documentation

### 5.1 文档结构与统一记录格式

实现阶段在 Android 工程内建立以下四组测试计划与结果文档；本设计只规定其内容，不提前创建这些文件：

| 文档 | 覆盖矩阵 | 最低自动化集合 | 手工/设备证据 |
|---|---|---|---|
| `android/docs/verification/intake.md` | I01-I18 | LinkExtractor/Normalizer fixtures、草稿 reducer、批量事务/重试、1000 项性能 | 系统分享、粘贴、外部交付、支持窗口拖放、进程恢复 |
| `android/docs/verification/library.md` | L01-L31 | 查询/排序/搜索、keyset 属性测试、SAVEPOINT、树/标签/恢复、migration | 返回层级、读屏/200% 字体、离线重启、同步删除和批量消失 |
| `android/docs/verification/reader.md` | R01-R27 | 快照 fixtures、块/链接边界、位置回落、媒体字段排除、长文性能 | 可见图片网络记录、离线缓存、查看器、视频/外链、后台音频、读屏 |
| `android/docs/verification/transfer.md` | T01-T30 | HTML/JSON fixtures、往返/转义、幂等/合并、范围竞态、1000 条性能 | SAF 取消/失败、系统分享、权限、诊断 canary、缓存/全量清理与中断恢复 |

每条测试记录必须包含：`caseId`、矩阵 ID、Owner、构建哈希、设备/系统、数据集版本、前置条件、操作步骤、预期事实源变化、预期 UI/无障碍状态、实际结果、日志/截图/Perfetto/请求计数证据、已知限制和评审签字。失败记录不得删除；修复后以同一 caseId 追加新结果。

### 5.2 固定测试数据与故障注入

- **收笺数据集**：scheme 大小写、host 大小写、无 scheme、危险 scheme、fragment、确认跟踪参数、内容参数、重复参数、非 ASCII、超长 URL、批量中文相邻文本、批内重复、库内文件夹/回收站重复；1000 项混合新旧/无效/故障集合。
- **管理数据集**：1000 条 Bookmark，三级以上文件夹、后代计数、重复名称、循环移动、同名/合并标签、中文/英文/数字/符号/空标题、长备注、正文独有词和媒体独有词；覆盖所有智能视图及组合筛选。
- **阅读数据集**：1000 文字块及混合图片/视频，未知块、未知可选字段、未来版本、截断文件、错误 hash、非法链接区间、无尺寸图片、长图、损坏图片、无封面/地址视频、已缓存/未缓存离线组合。
- **转移数据集**：多层 HTML、普通网页、空文件、空 JSON、未来 JSON、合法旧版本、无效关系、ID 冲突、长文本/换行/中文/HTML 标记字符、1000 条全关系往返、接近及超过确认上限的文件。另固定顶层/深层 toolbar 与 unfiled 属性及未知属性（默认仅忽略属性、保留普通树）、JSON 未知 folderId 与确认前 Folder 消失（新项/合并跳过且不写坏外键）、HTML/JSON 导出悬空引用根级回退及回退计数。
- **故障注入**：Room 在单项/保存点/迁移阶段失败，文件在临时写/flush/close/SAF 复制阶段失败，图片在网络/解码阶段失败，异步查询按指定顺序迟到，进程在草稿/批量/导入/清理阶段被回收，对象在预览确认前被删除。

### 5.3 性能与网络行为证据

| 验收组 | 指标 | 必须保存的证据 |
|---|---|---|
| 收笺 | 1000 项预览 ≤2s；结果计数总和=1000 | trace、预览可交互时间、最终分类明细、保存 operationId 去重结果 |
| 管理 | 筛选/排序/搜索首屏 ≤1s；分页无重漏；冻结 ≤500ms | SQL 查询计划、Paging ID 序列、Perfetto/FrameMetrics、数据更新注入结果 |
| 阅读 | 1000 块首屏 ≤1s；冻结 ≤500ms；仅可见图片请求 | trace、块顺序/末尾可达证据、网络请求时间轴、缓存命中记录 |
| 转移 | 1000 条导入预览 ≤3s；HTML/JSON 导出 ≤5s | 格式/数量/层级/关联守恒报告、临时文件与 SAF 结果、往返 diff |

性能使用 B-02 确认的基准设备、release-like 构建和固定数据，逐次达到阈值；图片/快照/同步网络行为用请求日志中的固定事件计数证明，但日志不得包含 URL 或查询内容。任何未运行项目标为“未验收”，不得以设计估算代替通过。

## Two-Person Contract Integration

| 组 | A：页面、ViewModel、系统证据 | B：用例、实现、数据证据 | 先行共享契约与集成出口 |
|---|---|---|---|
| 收笺 | 全入口确认预览、批量编辑/进度、完整 URL、错误与恢复 | 草稿存储、扫描/规范化、逐项事务、抓取版本守卫 | IntakeDraft/Item、IntakeProgress、URL fixtures；I01-I17 真实保存通过 |
| 管理 | 列表/筛选/排序/搜索/批量、树/标签、详情与返回 | LibraryQuery DAO、keyset、排序键、正文索引、SAVEPOINT、删除组 | SortCursor、BatchReport、Folder/Tag commands；L 全组计数和竞态通过 |
| 阅读 | 块渲染、文字选择/链接、图片查看器、设置和无障碍 | 快照校验/解析、位置回落、Coil 门控、媒体和 Navigator | ArticleBlock、ReadingAnchor、ImageState、ExternalTarget；R 全组离线/生命周期通过 |
| 转移 | SAF 预览、导出/分享、设置/同步/诊断/清理页面 | Jsoup/JsonReader、幂等导入、流式导出、报告白名单、WipeJournal | Import/Export/Share/Wipe 模型和 fixtures；T 全组往返/故障/权限通过 |

协作规则只增不重复底座流程：

1. 每组先合入接口、模型、错误码、fake、fixtures 和测试计划，由另一方批准；然后 A/B 并行。
2. B 对 Room schema/migration、共享 fixtures 和 SnapShot/Import/Export 版本串行修改；A 提交消费测试，不并行覆盖。
3. A 的系统入口 PR 必须证明取消/失败不写数据；B 的事务 PR 必须附故障注入和 outbox 断言。
4. 接口语义冲突以四份规格和已签矩阵为准；无法在不改范围的情况下解决时，暂停该组并进入对应阻塞项，不自行选择解释。
5. 每日集成按组运行 JVM + fixtures + lint；有设备时运行 Room/UI/媒体/SAF。矩阵项只有真实实现、结果文档和双方签字同时存在才从开发中变为可交付。
6. 合并顺序为契约 → 可并行实现 → 真实 fake 替换 → 设备/性能证据 → 能力开放；隐藏未通过项而不是用占位入口合入。

## Risks / Trade-offs

- **[keyset 在四种排序和组合筛选下游标复杂]** → 为每种排序定义全序和属性测试，随机插入/删除后与完整有序快照对比；generation 不可跨查询复用。
- **[内置系统文本转换可能随系统版本变化，引入 ICU4J 又增加包体]** → 选择锁定 ICU4J 换确定性，排序键仅写时计算；在 B-08 审查许可、包体和启动影响。
- **[SAVEPOINT 的部分成功容易被外层异常破坏]** → 外层失败全部不得报成功；逐项故障、数据库级故障和 outbox 一致性必须在真实 SQLite 测试。
- **[子串 LIKE 在更大数据集可能退化]** → 千条基线固定查询计划和性能门槛；超过范围后再评估索引结构，不能提前换成不满足子串语义的 FTS。
- **[HTML 浏览器变体和 JSON 大小会造成解析差异或内存峰值]** → Jsoup fixtures、JsonReader 流式处理、B-06 上限和整体结构预检；未识别变体不宣称支持。
- **[Coil/LazyLayout 预取可能越过“真实可见”边界]** → 禁止全篇 preload，以视口相交门控请求，并用网络时间轴验收；库升级后重跑。
- **[内嵌 WebView 播放引入安全和生命周期风险]** → 仅对 B-05 已验证来源开放，禁止文件访问和任意 JS 桥，媒体单实例且 onStop 停止；其余使用有效播放页。
- **[图片尺寸未知导致阅读位置跳动]** → 稳定占位、blockKey 锚点和加载后局部更新；位置恢复以文字块而非像素为准。
- **[快照完整校验增加首屏成本]** → IO/计算线程有界处理、LazyColumn 只渲染可见块；若千块门槛失败，优化校验解析而不是展示未校验前缀。
- **[SAF 目标不是本地原子文件系统，失败可能留下不完整目标]** → 私有临时文件预检后复制，尽量删除可删的部分目标并明确失败；绝不能显示成功。
- **[系统 Sharesheet 无法可靠证明目标应用完成分享]** → 只报告已拉起/未确认/失败，不宣称目标已完成；保持本地数据不变。
- **[全量清理跨 Keystore、Room、文件和 DataStore 无法原子提交]** → 同步先断开、WipeJournal、残留 scope 和重启恢复；有残留永不报完成。
- **[归档后详情保留与“不符合筛选即腾空”可能被误读]** → 按 D12 对象可用性策略和 L23/L26 场景测试：普通状态变化更新详情，软删/彻底删除关闭普通入口。
- **[完整字段双向同步未确认，业务字段可能无法安全回写]** → B-03 未关闭前只实现本地语义并保持远端契约不变；不得把本地完成等同远端已同步。
- **[能力矩阵可能沦为形式签字]** → 每项必须链接真实测试证据；无证据自动回到未验收，M 项缺失阻止整组交付。

## Migration Plan

1. **冻结范围与底座边界**：关闭 B-00～B-08 中与当前组相关的阻塞项，双方签署能力矩阵；未确认的网页、媒体、窗口和文件选项保持 N。
2. **建立共享契约**：提交接口、领域模型、fake、URL/快照/HTML/JSON fixtures 和四组测试文档骨架；只读现有底座数据，不修改远端 schema。
3. **执行本地 additive migration**：为 Bookmark 增加业务字段，新增 BodyIndex、ReadingPosition、删除组、抓取状态和 WipeJournal 等表/列；保留已发布 schema 导出，执行每个底座既有版本到当前版本的设备迁移测试。
4. **幂等回填派生数据**：前台分批计算 titleSortKey/titleInitial/domainSortKey 和 BodyIndex；元数据列表先可用，失败项可重建，不阻塞首屏，不把暂未覆盖正文伪报为无命中。
5. **先交付收笺与管理**：真实离线保存、查询、整理、回收站和详情生命周期全部通过后再开放入口；远端字段未获 B-03 批准时不生成未定义同步 payload。
6. **交付阅读**：SnapshotParser 按 fixtures 支持声明版本，Reader 先满足文字和离线，再开放可见图片、查看器和已验证视频方式；任何新快照版本先校验再保存，不覆盖已有可读快照。
7. **交付转移和数据控制**：HTML/JSON 格式及上限冻结后开放；默认幂等导入、显式合并、范围复核、诊断白名单和可恢复清理通过后再显示入口。
8. **联调同步与发布**：仅按批准字段接入底座 outbox/LWW；执行双端状态、删除、旧版本和冲突测试。最后在基准设备完成全部性能与签名 release 冒烟，矩阵逐项签字。

**回滚策略**：

- 收笺/管理缺陷：关闭对应操作入口，保留已提交 Bookmark、关系和 outbox；通过前向修复修正，不能批量删除用户数据来回滚。
- 排序/索引缺陷：保留原字段，关闭派生分组或重建索引；不得清空正文和 Bookmark，普通元数据列表继续可用。
- 快照/媒体缺陷：隐藏查看器或内嵌播放等最小入口，保留最后已校验快照和阅读位置；未知新版本不覆盖旧文件。
- 导入缺陷：停止继续导入并保留已经确认成功的数据；不得自动删除整批作为回滚。导出/分享缺陷不影响本地事实。
- 清理缺陷：同步保持断开，依据 WipeJournal 恢复清理到明确状态；任何残留均报告未完成，不能通过重置界面伪装完成。
- schema 已升级时不回滚到旧应用读取新库；停止分发并发布更高 versionCode 的前向修复，功能开关只关闭入口，不执行 destructive migration。
- 远端 schema 不因业务回滚而删除或降级；必要时停止该连接的写入，保留下次前台对账能力。

## 实施前阻塞项

以下问题会改变范围、接口、数据或验收，不能由实现者自行假定。各项只阻塞其对应生产实现/能力开放；但 M 项未关闭时不得宣告完整变更可交付。

| ID | 必须确认的内容 | 阻塞点与未确认边界 |
|---|---|---|
| B-00 | 底座阻塞项的落实：最低/目标/编译 SDK、工具链、应用身份/签名、设置事实源、远端 fixtures、真实服务账号、许可和备份策略 | 对应底座未就绪前，本变更只能开发接口/fake；不得复制一套绕过底座的实现 |
| B-01 | 两人在开发前签署完整能力矩阵：系统分享、外部拖放窗口、文件打开/分享、网页提取、视频/图片查看、分享边界；是否需要桌面小组件 | 小组件不在当前四份规格，若要求交付必须先做范围变更；C 项只在确认矩阵开放，未验证项 N |
| B-02 | 最低至最新系统代表设备、手机/窗口/字体/读屏矩阵，以及千条/千块基准设备和测试网络 | 性能与系统交互验收前；不能用开发机或平均结果替代 |
| B-03 | 标题、摘要、备注、文件夹、标签、已读、星标、归档、软删/恢复等既有记录哪些允许 Android 回写；对应 rev/LWW payload 和 fixtures | 远端写实现前；未确认字段仅本地可用，不宣称完整双向同步 |
| B-04 | URL 跟踪参数与内容参数清单、重复 query/大小写/Unicode/提取分隔规则；Folder/Tag nameKey；标题拼音和 `#` 分组 golden 结果 | Normalizer、批量扫描、名称唯一和标题排序生产实现前；不得自行扩大规范化规则 |
| B-05 | Snapshot schemaVersion、块/链接字段与 fixtures、完整性/hash、文件/块/媒体上限；公开与认证网页清单及降级文案；各视频来源已验证打开方式 | 解析器、抓取 provider、图片/视频入口开放前；未验证认证站点和内嵌播放不承诺 |
| B-06 | HTML 变体、JSON 格式版本/字段/旧版本兼容、文件字节与条目上限、merge 选项、回收站默认范围、零条导出选择、ID/时间映射；是否新增 toolbar/unfiled 类别保真及其同步范围；JSON 悬空引用的根级 null 线表示 | 默认忽略语义标记但保留普通树、不回写属性，类别保真保持 N；未知/悬空导入新关系跳过且已有事实不变；HTML 导出落根，JSON 采用根级 null 草案且未冻结前入口为 N。生产实现前须冻结差异与 fixtures，不得自行扩大范围 |
| B-07 | 新增长任务的取消/进程恢复目标和草稿保留期限；本地保存失败、SAF 失败、清理残留需要保留的用户可恢复材料范围 | 草稿/临时文件生命周期实现前；不得把含 URL/正文的材料写入诊断或自动上传 |
| B-08 | ICU4J、Jsoup、Coil 及可能媒体依赖的许可、包体、启动预算和批准人；依赖兼容性探针通过标准 | 新依赖合入前；未批准时不得编造版本或改用未评审替代库 |

## Open Questions

无可安全推迟且会改变范围或验收的问题；上述未知项全部进入阻塞表。语义 tokens 的具体色值、间距档位、非关键动画和文案润色可在不改变矩阵行为的情况下由 A 实现并经 UI 评审，不需要另开范围问题。