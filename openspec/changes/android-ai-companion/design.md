# Design

文档导航：[技术决策](#decisions) · [共享接口](#architecture-and-contracts) · [数据与坐标](#data-model-and-coordinates) · [验证与评测](#verification-and-evaluation) · [迁移计划](#migration-plan) · [阻塞项](#实施前阻塞项)

## Context

本变更只增加 Android 端的本地 AI 派生能力。目标是在前序变更验收后复用 `SnapshotDocument/ArticleBlock`、`CollectionRepository`、`ReaderViewModel`、`IntakeViewModel`、设置/诊断和统一写入协调器；AI 代码不得直接修改正式 Bookmark、Folder、Tag、正文快照或远端记录。

前序契约与目标衔接：

- 前序 `SnapshotParser` 验收后应产出带 Bookmark 身份、contentHash 和有序文字/媒体块的快照；本变更只投影其中的文字块，媒体及其卡面字段不进入 AI 正文。
- 前序 Reader 验收后应提供 bookmarkId、selectionGeneration、blockKey 和本机 ReadingPosition；AI 证据回跳通过新增的强类型 EvidenceTarget 接入，不另建阅读页面。
- 前序 Intake 和 Detail 的正式写入应统一经过 CollectionRepository/LibraryWriteCoordinator；AI Provider 只能返回建议草稿，确认后才进入这些用例。
- AI 表、模型资产、建议、纠正、问答和评测记录均是可删除、可重建的本机派生数据；不产生远端 outbox，不参与收藏或快照同步。
- 生成式资源、模型资产、推理运行时和性能预算尚未确认；未通过门禁时只开放已验证的本地检索、抽取式回答与证据卡。

共享契约通过版本化 golden fixtures 表达，本文只规定 Android 实现和适配边界。需求动机见 `proposal.md - Why`，不重复收藏阅读、构建、签名及同步底座设计。

## Goals / Non-Goals

**Goals:**

- 建立稳定 document_id、可验证 source_hash/content_hash/chunk_id、原文坐标和精确 quote 的本地派生索引。
- 用真实状态、原子代际提交和任务守卫覆盖无正文、过期、失败、删除、重建与乱序完成。
- 在既有文件夹/个人标签体系内提供可解释、可修改、可拒绝且不静默写库的建议。
- 以 LIKE、BM25、向量和 RRF 的可替换端口实现范围硬过滤、稳定融合、分页和真实降级。
- 优先交付抽取式回答和逐项引用证据；生成式 RAG 只有在资源、许可、质量和真机门禁全部通过后开放。
- 建立隐私授权、数据删除、非 AI 基线及质量/时延/资源/成本/同步一致性评测。

**Non-Goals:**

- 不把 AI 索引、模型输出、问答历史或个人纠正作为正式事实源。
- 不实现开放域聊天、知识图谱、多模态理解、外部自动化、自动删除或全库静默重组。
- 不训练通用模型，不同步 embedding、索引状态、问答历史、点击或纠正记录。
- 不假定存在免费生成模型、外部算力或可用运行时，不指定未经验证的模型/框架版本。
- 不在证据不足、引用过期或校验失败时生成无来源事实回答。

## Decisions

### D01：正式事务追加 FactChangeJournal，AI 在提交后按水位消费并独立失败

**选择**：AI 数据使用独立 `ai_*` 表、DAO、Repository 和清理入口，不与正式表共享 DAO，也不允许 AI DAO 更新正式表。正式写入协调器在同一个正式 Room 事务中，只追加由正式领域拥有的 `FactChangeJournal`；该日志记录单调 changeSequence、封闭事件类型、documentId/范围身份、schemaVersion、必要的哈希/版本和发生时间，不保存标题、URL、正文、查询或凭据。无论 AI 是否启用，日志都与正式事实一起提交；正式事务失败时二者一起回滚并向用户报告正式写失败。

AI 消费只在正式事务提交后发生。`AiFactChangeConsumer` 逐批读取日志，在独立 AI 事务中更新 `ai_*` 代际/状态和 `AiJournalCursor`，随后提交。AI 异常、模型失败或进程退出只保留未消费日志，不回滚已经成功的正式收藏；重启和下一次前台继续从 cursor 消费。查询侧通过比较正式日志水位与 AI 已消费水位推导待失效状态：正文日志未消费时按 STALE/METADATA_ONLY 限制证据，正式删除和范围变化则始终实时查询正式事实并立即排除，无需等待 AI 表更新。

日志消费按 changeSequence 有序且幂等；同一事件重放不得重复递增 AI 代际。只有消费者确认后才允许按确认策略压缩日志；若日志因停用 AI 等原因已压缩，则恢复时必须留下 `REBUILD_REQUIRED` 水位并通过正式事实全量对账重建，不能静默跳过失效。日志不是同步 outbox，不向远端发送，也不因 AI 清理删除正式事实。

**理由**：持久日志同时满足“正式事实与失效意图不丢”和“AI 失败不阻塞正式保存”；水位推导消除运行中等待 AI 消费时的旧证据窗口。把 AI 状态强塞进正式事务虽然看似原子，却会让派生异常直接扩大正式写失败。

**备选与否决**：

- 在正式事务中直接调用 AI DAO 更新状态：否决，AI 异常只能回滚正式写或破坏原子失效，二者不可兼得。
- 仅在正式事务完成后发内存通知：否决为唯一机制，进程中断会漏事件；持久日志必须先行。
- 复用远端 outbox 作为 AI 日志：否决，未授权同步时没有 outbox，且远端确认/合并语义不等于本地派生消费水位。
- 单独 `ai.db` 并跨库提交：否决，无法保证日志与正式事实的原子性；本方案使用同库日志但隔离 AI 表权限。
- 消费失败后丢弃事件并仅等待下次启动：否决，水位和前台重试必须保留可恢复性。

### D02：document_id 复用 Bookmark 身份，source/content/chunk 三类哈希各司其职

**选择**：`document_id` 直接使用稳定 BookmarkId 的字符串表示，正文重建、元数据编辑和清空索引后均不改变，已删 Bookmark 的 ID 永不重分配。`source_hash` 对通过完整性校验的原始快照字节按确认算法计算，用于发现来源及原文坐标变化；`content_hash` 对完整规范化正文 UTF-8 字节计算 SHA-256，仅由规范化文本决定。`chunk_id` 由 content_hash、chunkerVersion、结构段身份、规范化区间和规范化块文本确定性生成，同一输入重复构建完全一致。

每次构建同时记录 normalizer/parser/chunker/tokenizer/embedding 的实际版本。source_hash 变化但 content_hash 相同时，可复用语义向量，但必须重建原文映射并使旧引用重新校验；不得只更新版本标签。

**理由**：三层身份分别解决文档稳定、来源坐标和正文语义版本，避免把元数据编辑误判为正文重新嵌入。

**备选与否决**：

- 每次重建随机生成 document_id：否决，历史证据和去重无法收敛。
- source_hash 与 content_hash 共用：否决，原始排版变化与规范化正文变化需要不同处理。
- chunk_id 用自增序号或完成时间：否决，乱序重建和续跑会产生重复有效块。
- 仅记录最新处理版本：否决，混合代际诊断会误报旧数据已升级。

### D03：文字投影采用 NFKC + 空白规则，全程保留 UTF-16 原文映射

**选择**：新增共享 `SnapshotTextProjector`，只读取 Reader 实际呈现的 Heading、Paragraph、ListBlock、Quote 和可降级 Unknown 文字，排除链接目标、Image/Video 全部字段。原始文字按结构段保存；每个扩展 grapheme cluster 使用已评审 ICU4J 做 NFKC，CRLF/CR 统一为 LF，水平空白 run 合并为一个空格，连续 LF 按固定规则合并。每个输出区间保留到原始结构段的映射；一个码点展开、多个字符兼容合并及空白压缩均可回映射到完整原始区间。

**所有持久化原文坐标统一为 UTF-16 code unit、起始包含、结束不包含**：`startUtf16/endUtf16` 是原始 TextContent 字符串内偏移，并同时携带 blockKey、blockOrdinal 和可选 listItemIndex。quote 必须从原始字符串该区间逐字截取，不使用规范化文本代替。与 Reader 的码点/字符锚点之间只能经 `SnapshotCoordinateCodec` 显式转换，禁止混用字节数、码点数和 UTF-16 单元数。

**理由**：Kotlin/Android 文本 API 以 UTF-16 为基础，明确单位可覆盖代理对、组合字符和兼容展开；逐簇规范化配合映射比规范化后猜测位置更可靠。

**备选与否决**：

- 只保存规范化字符串偏移：否决，NFKC 和空白压缩后无法保证原文回跳。
- 使用 UTF-8 字节坐标：否决，Android UI 直接适配成本高；跨实现 fixtures 可明确换算，但内部不得混用。
- 按单个 UTF-16 code unit 独立规范化：否决，会拆坏代理对和组合序列。
- 用摘要或相似匹配定位 quote：否决，规格要求连续逐字一致。
- 把所有文字和媒体描述拼接：否决，会产生媒体虚假命中。

### D04：结构段内确定性分块，块覆盖和 identity 由跨实现 golden fixtures 冻结

**选择**：分块不跨标题、段落、列表项或引用等原始文字结构段；超长结构按句边界再按 grapheme 安全点细分，无法细分的最小单元允许超过软上限并记录原因，绝不切断代理对或丢弃文字。每块保存规范化区间、SourceSpan、原始精确 quote、规范化文本和 ordinal。构建器输出“目标正文覆盖报告”，验证所有非规范空白文字均按顺序覆盖且无重复有效区间；规范化被移除的空白通过映射表解释，不以简单拼接原文代替规范化等价校验。

fixtures 至少包含 CRLF/CR、连续空行、NFKC 展开/合并、代理对、组合字符、零宽字符、中英文、长段、列表和图文混排，固定输入快照、规范化文本、映射、哈希、chunk_id、quote 和 UTF-16 坐标。算法或阈值变化提升 normalizer/chunker 版本并新增 fixture，不覆盖旧期望。

**理由**：结构段内分块让 quote 始终对应真实连续原文，fixtures 将隐式文本差异变成可执行契约。

**备选与否决**：

- 为减少块数跨段拼接：否决，连续原文 quote 和 Reader 回跳复杂化。
- 仅按固定字符数硬切：否决，会破坏语义结构和 Unicode 边界。
- 只校验总字符数：否决，无法发现错序、替换或重复区间。
- 无版本更新直接修改 fixtures：否决，会把行为变化伪装成兼容。

### D05：五种文档状态与任务状态分离，READY 只表示当前启用的适用能力完整

**选择**：`AiDocumentState` 严格为 READY、METADATA_ONLY、STALE、FAILED、DELETED；构建 QUEUED/RUNNING/CANCELLED 等放在 AiBuildJob，不增加第六种文档状态。无可用正文或用户清除正文索引后仅元数据可检索时为 METADATA_ONLY，并用 reason 区分 NO_SNAPSHOT/USER_CLEARED；正文、来源映射或必需处理版本不兼容时为 STALE；当前目标失败为 FAILED；正式墓碑生效为 DELETED。

READY 的判定基于当前 source/content/metadata 代际以及当前启用的 parser/chunker/tokenizer/embedding 能力，不表示未安装或未启用的可选模型也已运行。FAILED 可保留旧代际数据供诊断，但不得作为最新证据；DELETED 不参与任何候选。状态页按范围统计 READY/METADATA_ONLY/STALE/FAILED，并单独显示删除不纳入资料数。

**理由**：任务进行中不等于内容可用；状态与 capability/reason 组合能表达真实覆盖而不夸大 READY。

**备选与否决**：

- 用布尔 indexed 替代状态机：否决，无法区分无正文、过期、失败和删除。
- 把 RUNNING 当文档内容状态：否决，会混淆任务进度与索引可用性。
- 用户清除索引标 DELETED：否决，会与正式 Bookmark 删除混淆；应为 METADATA_ONLY/USER_CLEARED。
- READY 要求所有可能模型都存在：否决，可选 Provider 不应阻塞已验证能力。

### D06：索引按 document+generation 原子换代，旧任务提交必须全部守卫匹配

**选择**：每次正文/来源/不兼容处理版本变化分配单调 generation，并记录目标 source_hash/content_hash/processingVersions。解析、分块、嵌入在事务外执行；提交时在一个 Room 事务内核对 documentId、generation、任务 ID、目标哈希、正式 Bookmark 存在性和当前快照版本，全部匹配才删除旧有效块、插入新块并转 READY。任何新任务、取消、删除或新正文都会使旧提交失败且无副作用。

全量重建逐篇提交，已 READY 且代际相同的文档跳过；AiBuildJob 持久化待处理 ID/代际，中断后续跑，单篇 FAILED 不阻塞其他篇。正式删除事务只追加 PURGED 日志；正式范围立即排除该对象，AI 消费后标 DELETED 并取消任务，物理清块可延迟。清理后旧任务因正式身份、日志水位与代际守卫不能复活。

**理由**：计算不持数据库事务，提交全条件守卫同时解决长任务、乱序完成和崩溃续跑。

**备选与否决**：

- 先删旧索引再异步计算新索引：否决，失败会扩大不可用窗口并留下半成品。
- 只检查 taskId：否决，进程恢复或任务重用不能充分防止内容错代。
- 全库重建一个长事务：否决，会阻塞正式收藏和阅读。
- 删除时必须同步等待所有媒体/向量文件清理：否决，候选先失效，物理清理可安全补偿。

### D07：元数据、正文和删除走不同失效路径，AI 永不生成远端写入

**选择**：标题/备注/Folder/Tag 变化由正式事务追加 METADATA 日志，AI 消费后只更新 AiMetadataProjection、范围过滤和 lexical metadata 字段，保留 content_hash、正文 chunk 和向量；正文快照缺失与 source/content 变化分别追加 SNAPSHOT_REMOVED/CONTENT_CHANGED 日志，消费前即由水位把旧证据限制为不可用或 STALE，消费后转 METADATA_ONLY/STALE。彻底删除追加 PURGED 日志，消费后转 DELETED。软删、恢复和范围变化始终通过实时正式范围投影生效，不等待 AI 消费；恢复后按当前哈希决定 READY/STALE，不伪造正文变化。

所有 AI 写入使用独立本地事务且 `WriteOrigin=AI_DERIVED`，该来源不进入收藏 outbox。AI 消费游标与状态更新在同一 AI 事务提交；启动对账检查正式 Bookmark/快照/Tombstone、FactChangeJournal 与 AI 代际，弥补异常退出。另一设备只接收正式事实并自行构建 AI 数据。

**理由**：分路径减少无谓嵌入，同时保证范围变化、删除和同步不会复活或泄露派生内容。

**备选与否决**：

- 任何 Bookmark 更新都重算向量：否决，移动文件夹不应产生正文嵌入成本。
- 依赖同步传输索引以保持两端一致：否决，规格明确禁止且模型版本可能不同。
- 软删后继续全文问答：否决，回收站对象不能进入普通用户范围。
- 仅靠启动对账而非即时失效：否决，运行期间会返回已删除或过期结果。

### D08：整理建议以真实体系快照为约束，冷启动允许零候选

**选择**：`OrganizationProvider` 输入只读 `OrganizationContext`：有效 FolderId/父子/名称、个人 TagId/nameKey、Bookmark 元数据版本及可用 EvidenceRef。文件夹候选分 `ExistingFolder(folderId)` 或 `ProposedFolder(name,parentId)`，标签同理；Existing 必须在生成时真实存在，Proposed 必须显著标为“新建”。无文件夹/个人标签时不自动建立默认分类，可仅返回“暂无可信建议”；模型输出中的未知 ID、已删目标和不合层级名称直接丢弃并记录无效候选数。

规则/关键词基线与 AI Provider 使用同一上下文和输出类型。建议理由必须指向实际标题/元数据字段或精确 EvidenceRef；无正文时明确“仅元数据”，不显示虚假数值置信度或“已阅读全文”。

**理由**：结构化候选把模型自由文本约束为可审查对象，冷启动零候选比伪造个人偏好更安全。

**备选与否决**：

- 让模型自由返回文件夹路径字符串：否决，无法可靠对应真实 ID 且易制造重名。
- 为全新库提供通用分类树：否决，违反不强行建立体系。
- 无正文也生成原文理由：否决，证据不存在。
- 直接显示未经校准的模型置信度：否决，数值不代表真实准确性。

### D09：建议只写草稿，确认时重验目标并复用正式写入；新收与既有记录分路径

**选择**：生成/刷新建议只保存 SuggestionSet，不改正式数据。用户逐项接受、修改、拒绝后，`ConfirmSuggestionUseCase` 再读 Folder/Tag/Bookmark 当前版本：已删除、合并、移动或同名冲突的候选标 EXPIRED，禁止写入；用户可返回修改，不自动换到根级或新建同名结构。

新收书签在 IntakeViewModel 中把已确认的初始 Folder/Tag 加入 IntakeDraft，ConfirmIntake 的同一 Bookmark 事务保存归属和关联，失败不留下孤立建议。既有记录通过 CollectionRepository 执行已授权本地写入；是否产生远端 outbox 完全服从 B-04 的既有字段回写决定，未确认时只显示本地结果，模型和 Provider 均无 SyncEngine/WebDavClient 依赖。批量建议只把用户勾选的 suggestionId 集合传给确认用例，不扩展为全库应用。

**理由**：草稿与正式命令隔离保证取消零写入；确认重验解决生成后目标变化，统一 Repository 保持同步边界。

**备选与否决**：

- Provider 直接调用 Repository：否决，模型生成与正式写入失去用户确认边界。
- 目标失效时自动创建同名目标：否决，可能违反同父唯一并覆盖用户意图。
- 新收初始建议先保存 Bookmark 再异步加标签：否决，会留下用户已确认但只部分生效的首次收藏。
- 单篇确认按钮复用全库命令：否决，违反批量审查范围。

### D10：个人纠正仅作为本机可删除权重，关闭建议立即停止新生成

**选择**：OrganizationFeedback 记录建议 ID、原候选、最终候选、ACCEPT/MODIFY/REJECT、时间和正式目标版本；个人排序只统计已确认/修改偏好，被拒绝项不进入个人词表。清除反馈后推荐器不得再读取其权重，正式 Folder/Tag 不变。建议历史、纠正和问答历史均只存本机，默认无上传/同步/训练接口。

`AiOrganizationSettings.enabled=false` 时取消建议任务、停止新收提示和后台新建议，保留既有正式整理与手工功能；历史是否保留由用户另行选择。`AiDataManager` 按 INDEX、MODEL_CACHE、SUGGESTION_HISTORY、ORGANIZATION_FEEDBACK、QA_HISTORY 分类预览、删除和验证，不用“清空全部”代替分类授权。

**理由**：可删除的反馈权重而非暗中训练，能让用户纠正真正可撤回；开关与数据删除解耦避免误伤正式数据。

**备选与否决**：

- 拒绝建议也加入个人词表：否决，违背用户纠正意图。
- 删除反馈只隐藏 UI 而保留排序权重：否决，后续推荐仍依赖已删除记录。
- 关闭建议即删除正式标签：否决，开关不得影响既有整理。
- 把纠正用于通用模型训练：否决，超出本机个人推荐边界。

### D11：检索和问答共用不可变 ScopeSnapshot，范围在候选、融合、分页和回跳全程硬过滤

**选择**：`AiScope` 仅支持 CurrentArticle(documentId)、Folder(folderId) 和 SelectedDocuments(documentIds)；问答只开放 CurrentArticle 与受上限约束的 SelectedDocuments。发起前由 `ScopeResolver` 从正式事实源生成 ScopeSnapshot，包含 scopeGeneration、允许 documentId、各文档内容/元数据版本、状态与正文覆盖统计。空集合直接显示范围空态，不执行查询。

LIKE、BM25、向量和元数据候选都必须带允许 ID 谓词；RRF 后、每页返回前和 EvidenceTarget 点击前再次用当前正式范围复核。Folder 是否含后代、问答小范围上限、查询长度由 B-05 冻结；范围外高分文档不能作为推荐补入。历史问答只展示原记录，不把历史 scope 注入新问题。

**理由**：单一不可变范围快照防止各 Provider 各自解释范围，末次复核覆盖查询期间移动/删除竞态。

**备选与否决**：

- 向量服务先全库搜索再 UI 过滤：否决，范围外数据已参与候选且可能泄露分数/存在性。
- 空选定集合自动代表全库：否决，违反明确范围。
- 只在查询开始时检查范围：否决，长任务返回前对象可能已移出。
- 历史记录自动继承资料授权：否决，会扩大后续问答范围。

### D12：LIKE 保留精确子串，BM25 使用本地显式倒排索引和版本化 tokenizer

**选择**：LIKE 是精确子串和非 AI 基线，不受向量分数影响。BM25 通过 `AiTerm/AiPosting` 本地倒排表、文档长度和全局统计计算；tokenizer 使用已评审 ICU4J 的词边界与明确的 CJK n-gram 规则，记录 tokenizerVersion、参数和规范化版本。候选计算按 ScopeSnapshot 过滤，统计快照随索引代际提交，避免混合新旧的 DF/长度。纯 Kotlin BM25  scorer 可用 fixtures 验证分数和同分顺序。

元数据与正文分别标识来源；METADATA_ONLY 只进入元数据 lexical 分支，不宣称全文语义命中。索引未完成或失败时返回真实覆盖和错误，不将失败当空结果。

**理由**：显式倒排和 scorer 在不同设备上可控，能同场比较 LIKE/BM25 且避免依赖设备 SQLite 分词和排序差异。

**备选与否决**：

- 以 LIKE 代替全部 BM25：否决，无法提供词频/逆文档频率基线和排序对比。
- 依赖设备 FTS 扩展的默认 BM25：否决，可用性、tokenizer 和版本差异需要额外适配；可作为后续优化但须过 fixtures。
- 用向量低分过滤精确 LIKE 命中：否决，违反精确命中可见性。
- 为 BM25 启动网络服务：否决，千条本地规模和隐私边界不需要。

### D13：EmbeddingProvider 与 VectorStore 双端口可替换，千条采用本地精确向量扫描而非微服务

**选择**：EmbeddingProvider 负责实际模型描述、就绪检查和有界批量嵌入；VectorStore 负责按 document/content/modelVersion/dimension 存取和范围搜索。向量使用明确维度、float32 序列化、字节序和 L2 规范化约定，查询与文档的 provider/modelVersion/dimension 不一致时禁止混算。模型版本变化使对应向量 STALE；文本索引可继续服务。

千条基线使用 Room 中按代际存储的向量，在 ScopeSnapshot 候选内做有界批量读取和精确 cosine 扫描，不引入向量微服务或常驻服务。VectorStore 接口允许以后替换为本地 ANN 实现，但必须证明范围过滤、版本隔离、质量和 P95 不退化。向量资源缺失/内存不足时只降级 LIKE/BM25，并显示未使用语义向量。

**理由**：Provider 与存储分离使模型探针不污染查询流程；千条精确扫描更容易验证正确性和资源成本。

**备选与否决**：

- 首版部署向量微服务：否决，增加运维、网络、隐私和成本，千条规模无依据。
- 把某个推理框架直接写进 ViewModel：否决，模型替换和 fake 测试困难。
- 不同模型向量拼接或混排：否决，分数空间不可比较。
- 为向量能力伪装固定结果：否决，必须真实降级。

### D14：RRF 融合保留各分支来源，稳定游标分页并完整披露降级

**选择**：`FusionPolicy` 版本化记录实际能力档位、RRF 常数、分支权重、候选上限和分页大小，具体数值由 B-05/B-06 的评测冻结。`HYBRID_AVAILABLE` 只在向量资源通过且质量胜过适用基线后开放，LIKE、BM25、可用向量分别产生带真实 rank 的候选并按 RRF 融合；`LEXICAL_ONLY` 只融合 LIKE/BM25，不要求单向量或混合结果。两种档位的 LIKE 精确候选始终进入完整融合集，分页逐页可达，不因向量低分被静默删除。同分按命中类型优先级、documentId、chunkId 固定排序，HitExplanation 只展示实际分支、rank、内容/模型版本和范围。

向量缺失、资源未过门禁或质量未胜基线时 FusionPolicy 明确为 LEXICAL_ONLY，不显示混合或向量成功。范围或索引代际变化使 queryGeneration 失效；游标携带 scopeGeneration/queryGeneration/能力档位和融合决胜字段，旧页不得拼入新结果。无结果与索引异常分别映射 EMPTY_RESULT/SEARCH_FAILED。

**理由**：RRF 不需要把异构分数伪装成可比较概率；完整融合集和稳定游标保证精确命中、分页和可复现性。

**备选与否决**：

- 直接相加未经校准的 cosine/BM25 分数：否决，尺度不可比且容易误导。
- 只融合向量 topK 而忽略 LIKE 独有项：否决，精确命中可能消失。
- 用随机或完成顺序破同分：否决，重复查询顺序不稳定。
- 向量失败后仍标 HYBRID：否决，违反真实降级。

### D15：检索页实时展示覆盖、过期和对象变化，离线只使用本地就绪能力

**选择**：SemanticSearchViewModel 同时观察 ScopeSnapshot 与 AiDocument 状态，显示资料数、READY/METADATA_ONLY/STALE/FAILED 数量和本次实际检索覆盖。STALE 默认不作为最新正文证据；如展示旧结果必须显著标过期且提供重建，不能用于当前 Claim。查询执行中 Folder 移动、取消选择或墓碑使 scopeGeneration 递增，旧任务结果丢弃并刷新范围。

空白查询不执行；超过 B-05 声明长度保留输入并提示，不静默截断。无网络不扩大范围，只根据本地 ProviderAvailability 选择 LIKE/BM25/向量；模型需要下载时先进入资源和授权流程，不把下载失败伪装为离线结果。

**理由**：覆盖和版本是结果语义的一部分，必须与命中列表同状态而不是另开诊断页隐藏。

**备选与否决**：

- 总收藏数代替正文覆盖数：否决，会夸大检索范围。
- STALE 命中不标版本：否决，旧证据会冒充当前正文。
- 查询失败显示空结果：否决，用户无法区分重试与修改查询。
- 离线自动请求外部嵌入：否决，违反本地优先与默认不外发。

### D16：问答以检索证据卡和抽取式回答为主线，生成不是前置依赖

**选择**：GroundedQaUseCase 先执行同一 ScopeSnapshot 检索，再由 ExtractiveAnswerProvider 在有效原文中定位句/段级直接答案。无生成资源时仍返回精确原文摘录和证据卡；只有证据策略通过时才显示直接回答，否则 EVIDENCE_ONLY 或 INSUFFICIENT。抽取文本必须是 quote 的连续子区间，不改写数字、因果或结论。

结果状态为 ANSWERED、EVIDENCE_ONLY、INSUFFICIENT、FAILED、STALE；正文缺失只能展示可核验元数据和获取正文路径。问题、范围和覆盖限制始终保留供修改/重试，不用流畅文本掩盖无候选或检索失败。

**理由**：直接原文是最小可信回答形态，能在零模型或模型失败时独立交付，并自然满足逐项引用。

**备选与否决**：

- 必须等待生成模型才允许提问：否决，证据卡可独立提供价值。
- 用模型常识补足缺失正文：否决，违反范围事实边界。
- 为每个问题返回预设范文：否决，属于伪造能力。
- 证据不足仍给确定结论：否决，必须拒答或降级。

### D17：CitationVerifier 在展示与回跳前重新校验身份、版本、坐标和逐字 quote

**选择**：EvidenceRef 包含 documentId、sourceHash、contentHash、chunkId、SourceSpan、quote 和处理版本。`CitationVerifier` 从当前 SnapshotDocument 读取对应原始结构段，依次校验 Bookmark 身份、scope、source/content 代际、UTF-16 区间边界和 quote 逐字相等。Answer 展示前执行校验；历史回答在版本变化后标 CITATION_STALE；点击时再次校验并生成 `ReaderRoute.Evidence(...)`。

ReaderViewModel 扩展接收 EvidenceTarget，定位相同 blockKey 和精确 UTF-16 转换后的文字区间并高亮；失败时保留证据页并提示，不得跳到文章顶部。旧快照已被替换时历史引用只供查看原记录和重新检索，不声称可回跳到当前正文。

**理由**：模型给出的 citationId 只是声明，只有从真实快照重算的证据才能支撑 Claim 和原文回跳。

**备选与否决**：

- 只检查 documentId：否决，版本或坐标变化会跳到错误内容。
- 用 fuzzy match 失败后自动定位相似句：否决，不能把非逐字区间标为已验证。
- 引用失效时跳文章顶部：否决，规格明确禁止。
- 为历史引用永久保留全部旧快照：否决为默认方案，增加敏感副本与存储；历史应标过期。

### D18：Answer 由逐项 Claim 组成，证据策略不足即撤回；冲突资料并列而非折中

**选择**：`Claim(claimId,text,citations)` 中每条事实 Claim 至少一条已验证 EvidenceRef，引用必须对应该陈述而非笼统列在答案末尾。`EvidencePolicy` 按 Provider/内容版本记录经标注集确定的最低相关度、分差、覆盖和可回答条件；未达标则只展示有限证据或资料不足，不显示伪造置信度。生成草稿若某 Claim 引用校验失败，撤回该 Claim；无剩余可信 Claim 时降级。

`ConflictDetector` 首版至少对同一主体/时间/单位的数字与明确相反表述建立冲突组，冲突时展示双方原文、文章和版本，不计算折中值。无法可靠判断的一般语义冲突不得宣称“资料一致”；生成式综合只有在冲突检测和引用质量门禁通过后才能处理该问题类型。

**理由**：Claim 级绑定和证据策略把“有来源”细化为“每条事实有可核验支持”；冲突展示避免静默选择一方。

**备选与否决**：

- 答案末尾一个总来源支撑全部句子：否决，无法逐项验证。
- 用生成模型自评分数作为证据门槛：否决，未校准置信度不能替代标注评测。
- 引用失败只隐藏警告但保留 Claim：否决，必须撤回事实陈述。
- 冲突时采用更新时间较新者自动判定正确：否决，资料时间不等于事实真实性。

### D19：生成式 RAG 默认不启用，经统一 Provider 门禁后才注册能力

**选择**：GenerationProvider 只接受已验证 ScopeSnapshot、问题和 EvidenceRef 集合，输出结构化 `GeneratedClaimDraft(text,citationIds)`；不得生成新证据 ID。ProviderRegistry 只有在 B-03 的资源存在性、长期零预算/已有资源证明、许可、模型资产完整性、质量、模型大小、内存、能耗、成本和目标真机时延全部通过后注册 GENERATIVE。流式 token 在最终逐项 Claim 校验前不得显示为可信完整答案；中断时回退证据卡。

本地和外部 Provider 使用相同 Claim/Citation 契约，但外部 Provider 还须 D20 授权。页面来源说明读取 ProviderDescriptor 的实际 name/version/license/source；规则和抽取结果标为对应方式，不能冒称另一模型生成。

**理由**：能力注册由可验证证据驱动，可在没有生成资源时保持完整检索/抽取交付而不虚构资源。

**备选与否决**：

- 先开放生成入口再补许可/性能：否决，规格要求门禁前置。
- 默认接入付费云服务：否决，违反零预算边界。
- 接受原始自由文本和模型自报引用：否决，逐项结构化校验无法实现。
- 加载失败显示预录答案：否决，必须真实降级。

### D20：外部发送采用逐请求 payload 预览和授权，本地默认零外传

**选择**：所有 Provider 默认 LOCAL；Embedding、检索、点击和个人纠正不发送外部。任何外部 Generation 请求先生成 `OutboundPreview`，列出问题、资料身份、实际正文 EvidenceRef 范围、Provider 和数据目的，用户逐请求确认后生成 `ConsentGrant(payloadHash,scopeGeneration,providerId,expiry)`。传输层发送前重算实际 payload hash 并校验范围，任何变化都需重新授权；拒绝/过期/离线不发出请求，仍保留本地证据结果。

ConsentGrant 不允许作为长期全库授权，也不自动包含历史对话。外部响应只按返回 Claim 草稿处理，仍需引用校验。日志记录授权结果和错误类别，不记录正文、查询、payload 或凭据。

**理由**：把授权绑定到实际内容和范围可防止预览后被扩大，逐请求授权避免历史权限扩散。

**备选与否决**：

- 一次性“始终允许全库外发”：否决，无法保证每次实际发送范围可知。
- 只预览资料标题而隐藏正文片段：否决，未展示实际发送范围。
- 本地处理也要求外部账号：否决，本地证据能力不应被阻断。
- 授权后自动重试扩大上下文：否决，payload 变化必须重新确认。

### D21：ProviderDescriptor、可用性和封闭错误统一驱动 UI，禁止伪造模型来源

**选择**：所有 Provider 通过 `ProviderDescriptor(id,kind,source,name,version,license,assetHash?)` 和 `ProviderAvailability(READY,NOT_INSTALLED,LOAD_FAILED,RESOURCE_EXHAUSTED,DISABLED,UNSUPPORTED)` 报告实际状态。ProviderRegistry 只暴露当前通过门禁的接口；UI 根据 kind 显示规则、BM25、向量、抽取或生成，不把规则结果包装为模型输出。

增量错误使用 AI_DISABLED、MODEL_NOT_READY、MODEL_RESOURCE_EXHAUSTED、INDEX_STALE、INDEX_FAILED、SCOPE_EMPTY、SCOPE_CHANGED、QUERY_TOO_LONG、SEARCH_FAILED、EVIDENCE_INSUFFICIENT、CITATION_STALE、CITATION_INVALID、CONFLICTING_EVIDENCE、GENERATION_NOT_ENABLED、EXTERNAL_CONSENT_REQUIRED 和 EXTERNAL_SEND_DENIED。每个错误规定是否可重试、是否保留问题/范围及是否允许非 AI 降级。

**理由**：统一描述和错误模型让页面、评测和 Provider 替换共享真实语义，避免加载失败和空结果混淆。

**备选与否决**：

- UI 直接读取模型文件或异常 message：否决，来源/版本容易不一致且可能泄露敏感信息。
- 所有不可用统一显示“无结果”：否决，用户无法采取正确恢复动作。
- 用字符串任意注册 Provider：否决，能力、许可和错误无法形成稳定契约。

### D22：四类页面通过 ViewModel 用例接入，统一 generation 防止旧任务覆盖新范围

**选择**：新增 AiIndexManagerScreen、OrganizationSuggestionSheet、SemanticSearchScreen、GroundedQaScreen 和 AiDataSettingsScreen；收笺/详情只通过 IntakeViewModel/DetailViewModel 调用 Organization 用例，Reader 只接收 EvidenceTarget。对应 ViewModel 为 AiIndexViewModel、OrganizationViewModel、SemanticSearchViewModel、GroundedQaViewModel、AiDataViewModel。

所有 ViewModel 保存 scopeGeneration/queryGeneration/suggestionGeneration 和最小恢复状态，使用 flatMapLatest 观察正式事实与 AI 状态；onStop 停止新生成/嵌入派发和外部流，持久化任务按代际续跑，onStart 不自动重发外部请求或确认建议。AI 不可用、离线和权限拒绝只关闭对应增强，笺流、阅读、手工整理和 LIKE 基线保持可用。

**理由**：复用前序变更验收后的页面作为入口可减少导航分裂；代次状态统一覆盖正文更新、资料移动、删除和进程恢复。

**备选与否决**：

- 为每类 AI 建独立顶级目的地：否决，会削弱当前文章/选定资料上下文。
- Provider 在 Composable 中直接启动：否决，重组会导致重复任务且无法恢复。
- 回到前台自动重发已拒绝外部请求：否决，必须重新取得授权。
- AI 错误覆盖正文阅读：否决，增强失败不能阻断正式功能。

### D23：本地 AI 数据管理按类别预览、删除和验证，关闭功能与清理数据分离

**选择**：AiDataManager 提供索引、模型缓存、建议历史、个人纠正、问答历史的数量/大小预览和分类删除。删除索引只清 ai_* 派生表并重置 AI 消费 cursor，使正式文档进入 METADATA_ONLY/USER_CLEARED 或可重建状态；不得删除正式 FactChangeJournal，日志已压缩时通过正式事实全量对账重建。删除模型缓存使相关 Provider NOT_INSTALLED，但 lexical 能力继续；删除历史不影响 Bookmark/Folder/Tag/快照/ReadingPosition。全量本地数据清理由既有 LocalDataWiper 调用 AI 分类清理，正式收藏清空边界仍由原用例负责。

关闭索引、整理建议或问答建议只停止对应新任务和入口；用户主动删除才移除记录。清理过程用 AiDataWipeJournal 记录剩余类别，失败不得显示全部完成，重启可续作；AI 清理不产生同步写入。

**理由**：类别化控制满足“只清所选”并让用户明确资源回收范围；journal 解决表与模型文件的跨资源中断。

**备选与否决**：

- 清空整个应用私有目录：否决，会误删正式快照、设置和阅读位置。
- 关闭功能即不可撤销地删除全部历史：否决，开关与删除应分开确认。
- 删除 AI 数据后同步给其他设备执行同样删除：否决，派生数据不参与同步。
- 清理失败只重启应用隐藏错误：否决，残留必须可见可重试。

### D24：分类建议以规则/关键词为基线，质量未增益不得宣称提升

**选择**：固定经授权和标注的语料，按既有体系覆盖、冷启动、新目标、批量和失效目标分组。比较规则/关键词基线与 AI Provider 的候选准确率、采纳率、修改率、拒绝率、零候选率和无效 ID 数；同时记录单篇/批量时延、资源峰值和失败。个人纠正评测使用独立时间切分，避免把待评样本泄露进推荐权重。未优于基线时报告无增益，可保留用户可用的受约束建议但不作质量宣传。

**理由**：采纳和纠正直接反映个人体系适配，单一模型置信度无法证明实际价值。

**备选与否决**：

- 只测模型输出格式合法率：否决，合法候选不等于有用建议。
- 只挑有正文或个人体系完整的样本：否决，会隐藏冷启动和覆盖不足。
- 用参与训练的同一批纠正记录评估：否决，产生数据泄露和虚高结果。

### D25：检索评估按 LEXICAL_ONLY/HYBRID_AVAILABLE 分档，失败降级计入实际报告

**选择**：所有交付都必须执行 LIKE/BM25 的词法基线、正文覆盖、范围、分页、离线和失败测试，并在 1000 篇已覆盖正文资料及确认设备上重复测量词法首屏 P95 ≤2 秒。只有 B-02/B-05/B-06/B-08 证明向量资源存在、许可合格、设备可承受且向量/混合质量胜过适用基线时，才增加单向量与混合检索的 Recall@K、MRR 和混合首屏 P95 ≤2 秒验收。未开放向量时不要求伪造单向量或混合结果，RC 只验收实际开放档位；探索性未通过结果仍可保留，但不得计作已通过。

各档均在相同语料、查询、范围、内容版本和截断深度下报告 Recall@K、MRR、正文覆盖率、无结果率、失败数和降级数；固定查询集包含精确词、模糊语义、无正文、过期、范围外高分和空范围。连续分页检查范围/重复/遗漏；失败和超时样本保留在实际时延及质量报告中，不从分位数剔除。

资源报告包含模型/索引磁盘大小、内存峰值、构建耗时、查询耗时、可用能耗或功耗代理及外部实际货币成本。能耗测量方法由 B-07 设备能力确认；不支持精确功耗时明确测量限制，不能把零网络成本写成零能耗。

**理由**：词法档位有独立可完成的交付门禁，混合档位必须用同场基线证明增益；两档均保留完整失败样本，避免用未获得的可选资源制造不可执行任务。

**备选与否决**：

- 无论向量是否开放都无条件要求混合评测：否决，会使词法降级分支在零资源时无法验收。
- 只报告混合检索结果：否决，无法判断增益来源。
- 超时/降级样本排除：否决，会夸大质量和时延。
- 以桌面机器结果替代目标设备：否决，规格要求确认设备。
- 把本地能力的边际货币成本与能耗都写成零：否决，二者含义不同。

### D26：问答按 Claim/引用评估正确性、拒答和成本，并验证 AI 不同步的一致性

**选择**：固定问题集包含可直接回答、需多条证据、正文缺失、无候选、过期引用、冲突数字和需资料外知识的问题。报告首证据/完整回答 P50/P95、Claim 级引用通过率、quote/坐标精确率、证据覆盖、正确拒答率、降级率、冲突并列召回、模型大小、内存、能耗和单次成本；生成式与纯抽取/证据基线分开统计。任何超限或未过质量门禁均阻止生成能力开放。

同步一致性测试在两个 Android 测试端使用相同正式资料和不同本地 AI 代际：同步只传正式数据，AI 状态各自重建；向量、历史、纠正、点击和 ConsentGrant 不出本机，正式删除后两端各自 AI 候选消失，迟到任务不复活。所有 AI 指标附非 AI LIKE/BM25/人工证据卡基线。

**理由**：可信问答需要 Claim 级而非整体感觉评估；同步测试防止派生状态成为隐性共享事实。

**备选与否决**：

- 只评完整答案流畅度：否决，无法验证引用与拒答安全性。
- 只统计能生成答案的问题：否决，会隐藏不当回答和低证据场景。
- 把两端 AI 索引相同当作同步目标：否决，本地模型/代际允许不同，正式事实一致才是目标。

### D27：A 主实现 / B 质量验收，先共享纯契约和 fixtures

**选择**：成员A 承担全部生产代码（AI 页面/ViewModel、Reader/Intake 衔接、隐私确认和证据 UI、文本投影/分块、索引事务、BM25/向量、Provider、问答校验）；成员B 承担全部测试代码、评审、评测工具、真机/资源评测、能力档位证据与报告。双方共同拥有 SourceSpan、EvidenceRef、ProviderDescriptor、错误码及 golden fixtures（成员A 起草、成员B 评审）。先提交纯契约和 fake，成员A 实现全部状态、成员B 独立验证算法；Provider 未批准时使用真实不可用 fake，不用成功假数据冒充能力。

测试文档分为 `ai-index.md`、`ai-organization.md`、`semantic-search.md`、`grounded-qa.md`，汇总报告 `ai-evaluation.md`；每个 case 关联需求场景、fixture、正式事实预期、隐私/同步断言、设备资源证据和双方签字。契约合并后再并行实现，每日集成先跑纯 fixtures/状态机，再跑设备和真机评测。

**理由**：算法与 UI 可并行，但证据坐标和 Provider 语义必须共同评审；测试文档直接成为能力开放门禁。

**备选与否决**：

- A 等所有模型确定后再做页面：否决，可用真实状态 fake 先行。
- B 独立修改 fixture 期望让实现通过：否决，契约变化需双方审查和版本升级。
- 只做自动化而无人工标注/设备报告：否决，质量、能耗和真机门槛无法证明。

### D28：按“文本契约→本地索引→基线检索→建议/抽取问答→可选模型”分阶段交付并支持前向回滚

**选择**：先交付无模型的文本投影、分块、代际状态、LIKE/BM25 和证据卡，再开放受约束建议；EmbeddingProvider 仅在向量质量/资源门禁后启用，GenerationProvider 最后且可独立不交付。AI 表采用 additive migration，处理版本升级只标 STALE 并保留实际版本，不能通过改标签伪装重建。回滚优先关闭建议、向量或生成入口，保留正式数据和可重建索引；模型文件可在用户确认后清理。

**理由**：每个阶段都有独立可用价值，模型不确定性不会阻塞非 AI 基线和证据能力；回滚无需破坏正式库。

**备选与否决**：

- 等生成模型齐全后一次性交付：否决，扩大集成风险并延误可验证能力。
- 模型升级直接覆盖旧向量并沿用原状态：否决，会混用不同向量空间。
- 回滚 AI 功能时删除正式收藏或同步远端删除：否决，派生能力回滚不得扩大损失。
- 所有 AI 能力一个不可拆开关：否决，无法单独降级故障 Provider。

## Architecture and Contracts

### 2.1 组件视图

```plantuml
@startuml
package "前序变更验收后的 Android 页面" {
  [Intake / Detail] as Intake
  [ReaderViewModel] as Reader
}
package "AI Android 增量" {
  [OrganizationViewModel] as OrgVm
  [SemanticSearchViewModel] as SearchVm
  [GroundedQaViewModel] as QaVm
  [AiIndex / AiData ViewModels] as IndexVm
  [SnapshotTextProjector + Chunker] as Text
  [AiIndexRepository] as Index
  [ScopeResolver] as Scope
  [LIKE + BM25] as Lexical
  [EmbeddingProvider / VectorStore] as Vector
  [RRF Fusion] as Fusion
  [OrganizationProvider] as Org
  [Extractive / Generation Provider] as Answer
  [EvidencePolicy + CitationVerifier] as Verify
}
[SnapshotDocument / ArticleBlock] as Snapshot
[CollectionRepository / Writer] as Formal
[FactChangeJournal] as Journal
[Room ai_* tables] as AiDb
[Local model assets] as Assets

Snapshot --> Text
Text --> Index
Index --> AiDb
Formal --> Journal : 正式事务内追加
Journal --> Index : 提交后按水位消费
Intake --> OrgVm
OrgVm --> Org
Org --> Index : 只读上下文/证据
OrgVm --> Formal : 仅确认后的正式命令
SearchVm --> Scope
Scope --> Formal : 当前范围事实
Scope --> Lexical
Scope --> Vector
Lexical --> Fusion
Vector --> Fusion
Fusion --> SearchVm
QaVm --> Scope
QaVm --> Answer
Answer --> Verify
Verify --> Snapshot
Verify --> Reader : EvidenceTarget
Vector --> Assets
Answer --> Assets
IndexVm --> Index
@enduml
```

Provider 只能在用例层经接口注入；ViewModel 不直接加载模型文件、读取原生内存或发起外部请求。正式 Writer 只在正式事务内追加 FactChangeJournal，AI 消费器在提交后读取日志并改变 AI 状态；AI 方向没有回到正式 Writer 的隐式依赖。

### 2.2 文档状态机与原子代际

```plantuml
@startuml
[*] --> METADATA_ONLY : 新收藏无正文
[*] --> STALE : 新正文等待首次构建
METADATA_ONLY --> STALE : 正文到达/用户请求重建
METADATA_ONLY --> METADATA_ONLY : 仅元数据更新
STALE --> READY : 当前 generation 原子提交
STALE --> FAILED : 当前目标构建失败
FAILED --> STALE : 以当前版本重试
READY --> STALE : source/content/必需处理版本变化
READY --> READY : 仅 Folder/Tag/标题等元数据更新
READY --> METADATA_ONLY : 快照缺失/用户清除正文索引
FAILED --> METADATA_ONLY : 快照缺失/用户清除正文索引
METADATA_ONLY --> DELETED : 正式墓碑
STALE --> DELETED : 正式墓碑
READY --> DELETED : 正式墓碑
FAILED --> DELETED : 正式墓碑
DELETED --> [*] : 派生内容安全清理，ID 不复用
@enduml
```

任何状态都可有独立 AiBuildJob；RUNNING 不改变文档可用状态。状态迁移和有效块替换在同一 Room 事务内发生；物理模型/媒体文件清理由 journal 补偿，但查询先通过状态和正式范围排除。

### 2.3 索引与 Provider 接口

```kotlin
interface AiIndexRepository {
    fun observeDocument(documentId: DocumentId): Flow<AiDocumentIndex>
    fun observeCoverage(scope: AiScope): Flow<AiCoverage>
    suspend fun requestRebuild(request: RebuildRequest): AppResult<BuildJobSummary>
    suspend fun cancel(documentId: DocumentId, generation: Long): AppResult<Unit>
    suspend fun deleteIndexes(request: DeleteAiIndexRequest): AppResult<AiDataOutcome>
}

interface FactChangeJournalReader {
    suspend fun readAfter(changeSequence: Long, limit: Int): List<FactChange>
}

interface AiFactChangeConsumer {
    suspend fun processPending(limit: Int): AppResult<JournalProgress>
}

interface AiIndexBuilder {
    suspend fun prepare(documentId: DocumentId): AppResult<IndexPreparation>
    suspend fun build(task: AiBuildTask): AppResult<IndexBuildResult>
}

interface EmbeddingProvider {
    val descriptor: ProviderDescriptor
    suspend fun availability(): ProviderAvailability
    suspend fun embed(request: EmbeddingRequest): AppResult<EmbeddingBatch>
}

interface VectorStore {
    suspend fun replaceGeneration(entries: List<VectorEntry>, generation: Long): AppResult<Unit>
    suspend fun search(request: VectorSearchRequest): AppResult<List<VectorCandidate>>
    suspend fun deleteDocuments(documentIds: Set<DocumentId>): AppResult<Unit>
}

interface OrganizationProvider {
    val descriptor: ProviderDescriptor
    suspend fun suggest(context: OrganizationContext): AppResult<OrganizationSuggestionSet>
}

interface ExtractiveAnswerProvider {
    val descriptor: ProviderDescriptor
    suspend fun extract(request: ExtractionAnswerRequest): AppResult<AnswerDraft>
}

interface GenerationProvider {
    val descriptor: ProviderDescriptor
    suspend fun availability(): ProviderAvailability
    fun generate(request: GenerationRequest): Flow<GenerationEvent>
}

interface ProviderRegistry {
    fun descriptor(providerId: ProviderId): ProviderDescriptor?
    fun embedding(): EmbeddingProvider?
    fun organization(): OrganizationProvider?
    fun extractive(): ExtractiveAnswerProvider?
    fun generation(): GenerationProvider?
}
```

`AiIndexBuilder.build` 的计算结果只有传给 AiIndexRepository 的当前代际提交端口后才有效；Provider 不持有该提交端口的公开 UI 入口。EmbeddingBatch 必须带实际 descriptor、维度、规范化和输入 contentHash 列表，VectorStore 拒绝混合不同向量空间。ProviderRegistry 返回 null 表示未开放，不是加载中成功。

`FactChangeJournalReader` 是 AI 侧只读端口；正式侧使用包内 `FactChangeAppender` 在正式事务中追加事件，AI 实现不得获得该写端口。`AiFactChangeConsumer` 每批在独立 AI 事务中完成事件处理、ai_* 状态与 AiJournalCursor 推进，重复 changeSequence 直接跳过。查询侧读取正式日志最大 changeSequence 和 cursor；二者不同则按 D01 限制相应正文证据，正式范围与删除状态始终直接读正式事实。

### 2.4 检索、问答、证据和隐私接口

```kotlin
interface ScopeResolver {
    suspend fun resolve(scope: AiScope): AppResult<ScopeSnapshot>
    suspend fun revalidate(snapshot: ScopeSnapshot): AppResult<ScopeSnapshot>
}

interface SemanticSearchUseCase {
    fun search(request: SemanticSearchRequest): Flow<SearchProgress>
}

interface GroundedQaUseCase {
    fun ask(request: GroundedQuestionRequest): Flow<QaProgress>
}

interface CitationVerifier {
    suspend fun verify(reference: EvidenceRef, scope: ScopeSnapshot): AppResult<VerifiedEvidence>
    suspend fun resolveTarget(reference: EvidenceRef): AppResult<EvidenceTarget>
}

interface OrganizationSuggestionUseCase {
    suspend fun suggest(request: SuggestionRequest): AppResult<OrganizationSuggestionSet>
    suspend fun confirm(command: ConfirmSuggestionCommand): AppResult<SuggestionConfirmation>
}

interface OutboundConsentManager {
    fun preview(request: GenerationRequest): OutboundPreview
    suspend fun authorize(preview: OutboundPreview): AppResult<ConsentGrant>
    fun verify(grant: ConsentGrant, actualPayload: OutboundPayload): AppResult<Unit>
}

interface AiDataManager {
    suspend fun preview(): AppResult<AiDataInventory>
    suspend fun delete(selection: Set<AiDataCategory>): AppResult<AiDataOutcome>
    suspend fun resumeIncomplete(): AppResult<AiDataOutcome>
}
```

`GroundedQaUseCase` 必须先用 ScopeResolver 和 SemanticSearchUseCase 得到有效证据，再选择 Extractive/Generation Provider。OutboundConsentManager 只由外部 Provider 的传输适配器调用；本地 Provider 无此依赖。CitationVerifier 是 Answer 展示与 Reader 回跳的共同前置条件。

### 2.5 页面和用例集成

| 页面/既有入口 | ViewModel / 用例 | 可见状态与动作 |
|---|---|---|
| 收笺预览 | IntakeViewModel → OrganizationSuggestionUseCase | 仅显示真实建议；初始 Folder/Tag 随 Bookmark 同事务确认；取消零写入 |
| 既有详情/整理 | DetailViewModel → OrganizationViewModel | 建议接受/修改/拒绝、目标失效、授权内本地回写；无远端假成功 |
| 当前文章/文件夹/选定资料 | SemanticSearchViewModel → ScopeResolver/SemanticSearchUseCase | 范围、篇数、覆盖、查询、命中类型、版本、分页、降级与重建 |
| 当前文章/小范围资料问答 | GroundedQaViewModel → GroundedQaUseCase | 证据卡、抽取回答、逐项 Claim、拒答、冲突、生成实际来源和逐请求授权 |
| Reader 证据回跳 | ReaderViewModel ← CitationVerifier/EvidenceTarget | 校验成功定位并高亮；过期/失败停留证据页，不回文章顶部冒充 |
| AI 索引管理 | AiIndexViewModel → AiIndexRepository | 五状态、处理版本、覆盖、单篇/全部重建、取消、失败重试 |
| AI 设置与数据管理 | AiDataViewModel → ProviderRegistry/AiDataManager | 开关、模型来源/许可/大小、分类数据量、删除和残留状态 |
| 内部评测入口 | EvaluationRunner（不出现在普通用户功能入口） | 固定语料、非 AI 基线、报告导出前的敏感内容检查 |

所有页面使用封闭 UiState，不将资源不足、外部未授权或无证据显示为空白/成功。问题、查询和范围可保存在本机恢复状态中；外部请求在恢复后必须重新预览授权。

## Data Model and Coordinates

### 3.1 文本投影、坐标与身份契约

```kotlin
data class SourceSegment(
    val documentId: DocumentId,
    val blockKey: String,
    val blockOrdinal: Int,
    val listItemIndex: Int?,
    val rawText: String
)

data class SourceSpan(
    val blockKey: String,
    val blockOrdinal: Int,
    val listItemIndex: Int?,
    val startUtf16: Int,
    val endUtf16: Int
)

data class NormalizedRangeMap(
    val normalizedStartUtf16: Int,
    val normalizedEndUtf16: Int,
    val source: SourceSpan
)

data class TextProjection(
    val documentId: DocumentId,
    val sourceHash: String,
    val normalizedText: String,
    val rangeMaps: List<NormalizedRangeMap>,
    val normalizerVersion: String
)
```

共享 fixtures 使用字段名 `document_id`、`source_hash`、`content_hash`、`chunk_id`、`block_key`、`block_ordinal`、`list_item_index`、`start_utf16`、`end_utf16`、`normalized_start_utf16`、`normalized_end_utf16` 和 `quote`。这些名称是本设计提交的契约草案，需 B-01 签字后冻结。

坐标规则：

1. 所有 `start/end` 都是 UTF-16 code unit、零基、左闭右开；`end-start` 可对应代理对两个单元，禁止按 code point 数解释。
2. `SourceSpan` 的偏移属于指定原始 SourceSegment；normalized 偏移属于完整规范化文档。两套偏移通过 rangeMaps 转换，不得直接比较。
3. `quote` 是 SourceSpan 在 rawText 中的精确 substring；规范化文本只用于 contentHash、检索和嵌入。quote 可以包含被规范化合并的原始空白，但不得替换为摘要或模型改写。
4. NFKC 一对多展开时，展开输出共同映射到原始 grapheme；多字符兼容合并/空白压缩映射到整个原始 run。映射区间必须按 normalizedText 单调、不重叠并覆盖全部输出。
5. Reader 若使用码点或其他锚点，由 SnapshotCoordinateCodec 在同一 rawText 上换算；代理对、组合字符和链接区间均须 fixture 验证。
6. 空文字段不产生 chunk，但仍计入覆盖报告；媒体块只计为明确排除项，不生成正文坐标。

### 3.2 索引与版本模型

| 模型 | 字段 | 身份、代际与约束 |
|---|---|---|
| `FactChange` / `FactChangeJournal` | changeSequence、eventId、kind、documentId?、scopeGeneration?、sourceHash?、contentHash?、schemaVersion、occurredAt | 与正式写同一事务；changeSequence 单调、eventId 唯一；只含身份/版本/哈希，不含内容或凭据；不同步；确认消费后才压缩，压缩前未消费则进入 REBUILD_REQUIRED |
| `AiJournalCursor` | consumerId、lastChangeSequence、updatedAt | 与 ai_* 状态同一 AI 事务提交；消费按序且幂等；不得由 UI 直接推进 |
| `AiDocumentIndex` | documentId、generation、state、stateReason、sourceHash?、contentHash?、metadataVersion、appliedChangeSequence、ProcessingVersions、coverage、updatedAt、lastError? | documentId=BookmarkId 且永不复用；五状态封闭；当前代际唯一有效；元数据版本与正文版本分开；查询比较正式日志水位和 appliedChangeSequence |
| `ProcessingVersions` | normalizer、parser、chunker、tokenizer、embeddingProviderId?、embeddingModelVersion?、fusionPolicyVersion? | 记录实际处理值而非当前期望值；任一不兼容变化触发 STALE，不改变旧记录历史 |
| `AiChunk` | chunkId、documentId、generation、sourceHash、contentHash、ordinal、SourceSpan、normalizedStart/End、normalizedText、quote、textLengthUtf16 | `(documentId,generation,chunkId)` 唯一；quote 原文精确；normalizedText 供检索；同 content 重建身份稳定 |
| `AiBuildJob` | jobId、documentId、targetGeneration、targetSourceHash、targetContentHash、targetVersions、status、completed/total、errorCategory? | jobId 不代替代际；提交需全字段匹配；取消/删除/新任务使旧结果不可提交 |
| `AiMetadataProjection` | documentId、metadataVersion、title、summary、note、domain、folderId、tagIds、可用状态 | 仅从正式事实生成；Folder/Tag 变化更新范围但保留正文 contentHash 和向量 |
| `AiTerm` / `AiPosting` | tokenizerVersion、term、documentId、generation、chunkId、termFrequency、documentLength | 当前代际倒排；BM25 DF/统计快照一致；范围外 posting 不参与候选或统计 |
| `VectorEntry` | documentId、chunkId、generation、providerId、modelVersion、dimension、normalization、float32LittleEndianValues | 向量空间键完整；不同 provider/version/dimension 禁止混算；删除文档即不可检索 |
| `AiCoverage` | scopeGeneration、总资料数、READY/METADATA_ONLY/STALE/FAILED 数、本次实际正文覆盖数、限制原因 | 总数来自正式范围；不得用总收藏数冒充已覆盖正文；DELETED 不在可选资料数 |

`AiDocumentIndex.coverage` 记录实际结构段、块数和限制，不以“生成过若干 chunk”推定全文覆盖。用户清空 AI 表后，正式 Bookmark/快照仍在；重建从当前事实重新生成 documentId 对应代际，历史 AI 引用不自动恢复为有效。

### 3.3 范围与检索模型

| 模型 | 字段 | 不变量 |
|---|---|---|
| `AiScope` | CurrentArticle(documentId) / Folder(folderId) / SelectedDocuments(documentIds) | sealed 类型；空集合不查询；Folder 后代规则待 B-05；历史不隐式扩大 |
| `ScopeSnapshot` | scopeId、scopeGeneration、allowedDocuments、状态计数、创建时间 | allowedDocuments 含 documentId、source/content/metadataVersion；候选/融合/分页/回跳共用 |
| `RetrievalPolicy` | policyVersion、查询长度上限、分支候选数、分页大小、RRF k/权重、精确命中规则 | 参数经 B-05/B-06 评测冻结；运行报告记录实际 policyVersion |
| `SearchCandidate` | documentId、chunkId?、branch=LIKE/BM25/VECTOR/METADATA、rank、rawScore?、EvidenceRef? | 只含 scope 内资料；metadata-only 无正文 EvidenceRef；rawScore 不伪装成概率 |
| `SearchHit` | documentId、chunkId?、quote?、SourceSpan?、contentHash?、matchTypes、fusionScore、各分支 rank、stale/coverage | 同分稳定决胜；正文结果可回跳；过期不得标最新；范围复核后才发射 |
| `SearchCursor` | scopeGeneration、queryGeneration、policyVersion、fusionScore、documentId、chunkId | 任一代次不符即拒绝拼接旧页；不得只用 offset |

### 3.4 整理建议模型

| 模型 | 字段 | 不变量 |
|---|---|---|
| `OrganizationSuggestionSet` | suggestionSetId、bookmarkId、source/content/metadataVersion、scopeGeneration、folderCandidates、tagCandidates、coverage、providerDescriptor | 生成时只读；确认前零正式写入；版本变化整组或相关项 EXPIRED |
| `FolderCandidate` | ExistingFolder(folderId) / ProposedFolder(name,parentId)、reason、EvidenceRef?、decision | Existing 必须真实有效；Proposed 明示新建且名称/父级可编辑；无数值假置信度 |
| `TagCandidate` | ExistingTag(tagId) / ProposedTag(name)、reason、EvidenceRef?、decision | 优先个人词表；拒绝不进入词表；新标签仅明确确认创建 |
| `OrganizationFeedback` | feedbackId、suggestionSetId、原候选、最终候选、action、正式目标版本、本机时间 | 仅本机个人排序；可删除且删除后权重失效；不同步、不上传、不训练 |
| `ConfirmSuggestionCommand` | suggestionSetId、勾选 suggestionIds、用户修改候选、expectedBookmarkVersion、operationId | 确认重读事实；新收走 Intake 事务，既有走 CollectionRepository；无全库扩展 |

### 3.5 证据、回答和 Provider 模型

```kotlin
data class EvidenceRef(
    val documentId: DocumentId,
    val sourceHash: String,
    val contentHash: String,
    val chunkId: String,
    val sourceSpan: SourceSpan,
    val quote: String,
    val processingVersions: ProcessingVersions
)

data class Claim(
    val claimId: String,
    val text: String,
    val citations: List<EvidenceRef>
)

data class GroundedAnswer(
    val answerId: String,
    val status: AnswerStatus,
    val claims: List<Claim>,
    val limitedEvidence: List<EvidenceRef>,
    val scopeGeneration: Long,
    val coverage: AiCoverage,
    val provider: ProviderDescriptor,
    val limitation: String?
)

data class ProviderDescriptor(
    val id: ProviderId,
    val kind: ProviderKind,
    val source: ProviderSource,
    val name: String,
    val version: String,
    val license: String,
    val assetHash: String?
)

data class ConsentGrant(
    val grantId: String,
    val providerId: ProviderId,
    val payloadHash: String,
    val scopeGeneration: Long,
    val expiresAt: Long
)
```

- AnswerStatus 为 ANSWERED/EVIDENCE_ONLY/INSUFFICIENT/FAILED/STALE；ANSWERED 的每个 Claim 至少一条 VerifiedEvidence，limitedEvidence 不得自动转成事实 Claim。
- GeneratedClaimDraft 只能引用请求中已有 EvidenceRef ID；生成文本、引用数组和信心声明均需校验，Provider 不得直接构造“已验证”对象。
- QaHistory 保存原 ScopeSnapshot 的只读描述、Answer、ProviderDescriptor 和本机时间；打开历史只按当前版本标记有效/过期，不授权下一次提问复用 scope。
- OutboundPreview 保存将向外部发送的实际问题、资料 ID 和 EvidenceRef 片段；ConsentGrant 只对相同 payloadHash 和 scopeGeneration 有效，不含长期全库权限。
- ConflictGroup 保存相互冲突的 Claim/ EvidenceRef、检测器版本和原因；并列展示，不生成折中 Claim。

### 3.6 错误模型与恢复

| 错误码 | 触发条件 | UI / 恢复 / 数据边界 |
|---|---|---|
| `AI_DISABLED` | 用户关闭对应 AI 功能 | 隐藏增强动作；正式功能和 LIKE 保留，不删除数据 |
| `MODEL_NOT_READY` / `MODEL_RESOURCE_EXHAUSTED` | 模型未安装、加载失败、内存不足 | 明示未使用对应能力；lexical/证据降级；不无限加载 |
| `INDEX_STALE` / `INDEX_FAILED` | 内容/版本过期、当前代际失败 | 保留实际旧版本说明；重建当前代际；不冒充 READY |
| `SCOPE_EMPTY` / `SCOPE_CHANGED` | 空范围、查询中移动/删除 | 空范围禁用；变化后取消旧任务并要求复核，不扩大范围 |
| `QUERY_TOO_LONG` | 超过已声明查询上限 | 保留完整输入，不执行截断查询 |
| `SEARCH_FAILED` | 本地索引读取/计算失败 | 与无结果区分，保留查询和范围可重试 |
| `EVIDENCE_INSUFFICIENT` | 无候选或证据策略未通过 | 资料不足或仅证据卡，不产生事实 Claim |
| `CITATION_STALE` / `CITATION_INVALID` | 版本变化或身份/坐标/quote 校验失败 | 撤回 Claim；不回跳顶部；可重新检索 |
| `CONFLICTING_EVIDENCE` | 有效证据存在冲突 | 作为非成功综合的结果类别并列展示，不自动裁决 |
| `GENERATION_NOT_ENABLED` | 任一生成门禁未通过 | 不显示可用生成入口；抽取与证据继续 |
| `EXTERNAL_CONSENT_REQUIRED` / `EXTERNAL_SEND_DENIED` | 未授权、授权过期或用户拒绝 | 零外部请求；保留本地结果，payload 改变需重新授权 |
| `AI_DATA_WIPE_INCOMPLETE` | 表或模型文件清理残留 | 显示剩余类别并可重试；不影响正式收藏或伪报完成 |

## External Dependencies

| 依赖/资源 | 当前用途与状态 | 准入与退出边界 |
|---|---|---|
| 现有 Room、Kotlin coroutines/Flow、Compose、DataStore | 复用本地派生表、任务、页面和设置，无新框架 | 保持现有版本治理；AI 不另建数据库或后台服务 |
| ICU4J | 复用收藏阅读已提议的文本转换，用于 NFKC、grapheme 和 tokenizer | 必须通过 B-00/B-08 许可、包体和设备 fixtures；若未批准，暂停对应算法而不是改用未评审库 |
| Embedding 模型与推理运行时 | 可选向量 Provider，当前未选定、未宣称可用 | 需 B-02/B-08 探针；不可用时 LIKE/BM25 继续，移除 Provider 不影响正文索引 |
| 向量运行组件 | 当前不引入微服务或额外向量数据库，VectorStore 默认 Room + 本地精确扫描 | 后续 ANN 只能通过同一 VectorStore 端口，并重验范围、质量和资源 |
| Extractive Provider | 优先使用有界文本定位/规则或经评审的本地抽取实现，当前不假定模型 | 必须输出原文子区间；无法达到证据门槛则只显示检索证据卡 |
| Generation 模型与运行时 | 可选，当前没有已确认零预算生成资源 | B-03/B-08 全部门禁通过才注册；否则无生成依赖、无生成入口 |
| 外部模型服务 | 非默认依赖，本变更不承诺交付 | 只有已有资源、许可/成本和逐请求外部授权通过才可适配；拒绝时零请求 |
| Perfetto/FrameMetrics 与经确认的能耗测量手段 | 测试和真机资源评测 | 测试工具不进入生产；无法测得能耗时如实报告限制，不虚构零能耗 |

新增任何模型或运行时都要记录来源、名称、实际版本、许可、资产 hash、下载大小、ABI/系统兼容、磁盘/内存峰值、能耗和移除方式。不得在清单中预填未经探针的版本或模型名称。

## Verification and Evaluation

### 5.1 Golden fixtures 与状态/事务测试

`android/docs/verification/ai-index.md` 至少覆盖：

| 测试组 | 必测案例 | 通过条件 |
|---|---|---|
| 文字投影 | 标题/段落/列表/引用/Unknown、链接、图片/视频混排 | 仅 Reader 可见文字进入；顺序一致；媒体字段、URL 和卡面简介零混入 |
| Unicode | NFKC 展开/合并、CRLF/CR、空白 run、代理对、组合字符、零宽字符、非 ASCII | 与 golden normalizedText、rangeMaps、UTF-16 起止和 quote 完全一致 |
| 分块 | 结构边界、长段、长列表、不可分 grapheme、重复构建 | 无文字遗漏/错序；chunk_id 稳定；quote 为原文连续逐字区间 |
| 哈希 | 同文重复、仅元数据变化、仅原始排版变化、规范化正文变化 | documentId 不变；source/content hash 按 D02 变化；无误重嵌或漏失效 |
| 状态机 | 无正文、READY、STALE、FAILED、DELETED、USER_CLEARED | 五状态及 reason 真实；任务 RUNNING 不冒充 READY；覆盖计数准确 |
| 代际事务 | 两次正文更新乱序完成、任务取消、删除后旧任务成功、进程中断 | 只有当前全守卫匹配结果提交；旧任务零副作用；无复活/半成品 |
| 重建续跑 | 1000 篇部分完成、单篇失败、应用退出后继续 | 当前 READY 跳过；失败隔离；剩余续跑；有效块无重复，计数守恒 |
| 数据隔离 | 删除单篇/全部 AI 索引、模型缓存、正式 Bookmark | AI 清理不改正式数据；正式删除即时退出候选；同步无 AI 记录 |

跨实现 fixtures 只保存批准的非敏感文本、明确版本、输入/输出和期望哈希；实现不得为通过测试修改期望。fixture 变化需要双方评审、版本升级和变更说明。

### 5.2 整理、检索和问答测试文档

| 文档 | 核心场景 | 必须附带的证据 |
|---|---|---|
| `android/docs/verification/ai-organization.md` | 既有体系、冷启动零候选、新标签/文件夹确认、理由证据、修改/拒绝、目标失效、新收同事务、批量勾选、关闭/清除纠正 | 正式事实 diff、无静默 outbox、个人词表变化、基线对比和标注覆盖 |
| `android/docs/verification/semantic-search.md` | 当前文章/文件夹/选定资料、空范围、范围外高分、LIKE/BM25/可选向量/RRF、同分、分页、离线降级、移动/删除竞态 | 词法档位结果与指标；混合档位另附单向量/混合结果；候选范围审计、FusionPolicy 版本、离线零请求、实际档位 P95/资源报告 |
| `android/docs/verification/grounded-qa.md` | 抽取回答、逐项 Claim、回跳、低证据拒答、无正文、检索失败、引用过期/错误、数字冲突、历史权限、外部拒绝、生成中断 | 每 Claim 校验轨迹、EvidenceTarget 坐标、拒答/降级统计、实际 ProviderDescriptor、外部网络零请求/授权 hash 证据 |
| `android/docs/verification/ai-evaluation.md` | 汇总分类、检索、问答、资源和同步一致性 | 语料/标注版本、设备、样本数、全部失败/降级、非 AI 基线、门禁结论和双方签字 |

每条记录包含 caseId、fixture/corpusVersion、设备与系统、应用构建、ProviderDescriptor、实际处理版本、范围/覆盖、结果、时延、内存/模型大小/能耗/成本、截图或 trace、失败原因和复核人。公开演示材料只能使用 B-06 批准语料；内部查询文本和用户内容不得因评测默认进入匿名诊断。

### 5.3 质量、时延、资源与非 AI 基线

| 能力 | 同场基线 | 质量指标 | 时延/资源与门槛 |
|---|---|---|---|
| 整理建议 | 规则/关键词候选、纯手工整理 | 候选准确率、采纳/修改/拒绝率、零候选、无效 ID、冷启动覆盖 | 单篇/批量时延和内存；质量阈值由 B-06 确认，未增益不得宣传 |
| 检索 | 词法档比较 LIKE/BM25；混合档另比较单向量/混合 | Recall@K、MRR、正文覆盖率、失败/降级/无结果、分页正确性 | 两档各自千条首屏 P95 ≤2s；向量/混合仅在开放档位验收；样本数/K 由 B-06 冻结，失败超时不得剔除 |
| 抽取问答 | LIKE/BM25 检索 + 人工阅读证据卡 | 直接答案命中、证据覆盖、精确 quote/坐标、正确拒答 | 首证据与完整回答 P50/P95；无生成模型也必须可交付 |
| 生成问答 | 抽取式回答和证据卡 | Claim 级引用通过率、事实支持、拒答、冲突并列、撤回率 | 除通用指标外，模型大小/内存/能耗/单次成本均须 B-03/B-06 达标 |
| 同步一致性 | 仅正式收藏同步 | 两端正式事实一致、AI 代际独立、删除不复活、敏感记录零传输 | 检查同步请求/outbox/远端 fixtures；AI 重建不产生远端写 |

能耗优先使用确认设备支持的功耗轨或经批准的外部测量；只能取得代理指标时同时报告方法和限制。本地生成不得简单把“无网络费用”写成“零资源成本”。外部实际单次成本按已确认资源计算，未接入外部资源时不虚构价格。

### 5.4 两人接口衔接与评审

| 工作流 | A 交付 | B 交付 | 共同门禁 |
|---|---|---|---|
| 索引 | 覆盖/状态/重建/删除 UI，真实任务进度和恢复 | Projector/Chunker、哈希、五状态、代际事务、续跑和清理 | SourceSpan/fixtures 双方批准；正式事实零变化证明 |
| 整理 | Intake/Detail 建议卡、修改拒绝、批量勾选、开关 | 约束 Provider、个人反馈、目标重验、正式命令适配 | 生成零正式写、确认只写勾选范围、回写授权一致 |
| 检索 | 范围选择、覆盖、命中类型、稳定分页、降级 UI | ScopeResolver、LIKE/BM25/可选 VectorStore、RRF、范围竞态 | 范围外零候选；词法基线与 P95 完整报告，混合开放时增加四路对比 |
| 问答 | 证据卡、Claim、拒答/冲突、历史、外部授权和来源说明 | Extractive/Generation 适配、EvidencePolicy、CitationVerifier、Reader 定位 | 每项 Claim 可校验；生成门禁；拒绝外部发送零请求 |

成员A 用真实状态 fake 驱动全部 UI 分支并提交实现；成员B 对每个实现 PR 校验 fixtures、故障注入和非 AI 基线，并出具设备评测证据。每日集成先跑纯文本/状态机/RRF/引用 fixtures，再跑 Room 与 UI；模型资产变动必须由成员B 重跑目标设备评测。任一 M 场景证据缺失即保持入口关闭，生成能力始终可独立回退。

## Risks / Trade-offs

- **[NFKC 与空白压缩产生一对多/多对一映射]** → 以 grapheme/run 为最小映射单元、UTF-16 左闭右开和跨实现 golden fixtures；无法映射的结果不得作为证据。
- **[同库 ai_* 表可能被误用为事实源]** → DAO 可见性、包依赖评审和“清 AI 表正式数据不变”测试；AI 只能读取 FactChangeJournal，正式事务只经正式 FactChangeAppender 追加日志。
- **[日志消费滞后或 AI 消费失败]** → 正式日志与 AI cursor 的水位差立即限制旧正文证据，正式范围/删除实时生效；前台重试和启动对账保留事件，AI 异常不回滚已成功正式收藏。
- **[长文结构段内分块可能产生过多小块]** → 记录软上限与不可分原因，通过覆盖/性能评测调整版本化 Chunker；不跨段牺牲 quote 精度。
- **[本地 BM25 倒排统计增加索引大小和构建成本]** → 有界批量、代际提交和千条资源报告；不为省空间删除处理版本或范围约束。
- **[向量精确扫描在千条以上可能达不到 P95]** → 千条先验证；需要 ANN 时替换 VectorStore 并重验 Recall/范围/内存，不提前引入微服务。
- **[RRF 分数容易被误解为事实置信度]** → UI 只展示真实分支/rank/版本，证据是否可答由独立评测策略决定。
- **[Folder 移动和墓碑在查询期间造成范围竞态]** → ScopeSnapshot 开始过滤、返回前复核、EvidenceTarget 点击再校验；旧 generation 结果丢弃。
- **[个人纠正会强化历史偏差]** → 反馈本机可清除、时间切分评测、拒绝项不入词表；不训练通用模型。
- **[抽取式回答只能覆盖原文明确表述]** → 接受可拒答的覆盖取舍；证据不足时提供证据卡而不是生成补充。
- **[一般语义冲突难以完全自动识别]** → 首版强制覆盖数字/单位/明确相反表述 fixtures，披露检测范围；不能确认一致时保持证据并列。
- **[历史引用对应旧快照已被替换]** → 标 CITATION_STALE 并重新检索；不保存无限旧副本，不跳到当前文章顶部。
- **[生成模型可能产生无证据 Claim 或伪造引用]** → 结构化 citationIds、展示前逐 Claim 校验、失败撤回；门禁未过不注册。
- **[外部预览后 payload 被扩大]** → ConsentGrant 绑定 payloadHash/scopeGeneration，实际发送前重算；变化必须重新确认。
- **[模型许可、能耗和长期成本难以证明]** → 将来源/版本/许可和实测资源列为发布门禁；未知即不开放生成，不虚构零成本。
- **[AI 清理跨 Room 和模型文件可能中断]** → 分类 AiDataWipeJournal、残留状态和重启续作；正式收藏与阅读位置不纳入 AI 清理。
- **[非 AI 基线可能优于模型]** → 如实报告无增益并保留更简单的可用基线；不得为证明 AI 而排除失败样本。

## Migration Plan

1. **关闭当前阶段阻塞项**：B-00 的现有快照/身份/设备契约先落实；B-01 固定文本、坐标和哈希 fixtures。生成资源 B-03 未关闭不阻塞前五阶段，但永远阻塞生成入口。
2. **建立共享契约和 fake**：提交 SourceSpan、AiChunk、ProviderDescriptor、ScopeSnapshot、EvidenceRef、Claim 和错误码；四组测试文档及非敏感 fixtures 由双方批准。
3. **AI 表 additive migration**：新增 ai_* 表、索引、代际和清理 journal，不修改正式 Bookmark 内容；执行底座及收藏阅读每个已发布 schema 到当前版本的迁移与回滚测试。
4. **交付文本与状态基线**：上线 Projector/Chunker、五状态、FactChangeJournal 消费与水位推导、LIKE/BM25、覆盖页和可恢复重建；验证 AI 消费失败不影响正式保存，清 AI 数据不影响正式库，同步无 AI outbox。
5. **交付受约束整理与抽取问答**：先建议草稿/确认/纠正删除，再证据卡、抽取回答、Claim 校验和 Reader 回跳；所有既有记录回写服从 B-04。
6. **可选向量**：只有 B-02/B-05/B-06/B-08 通过后注册 EmbeddingProvider；先构建兼容代际，再开放 RRF，旧模型不兼容时标 STALE，lexical 始终可回退。
7. **可选生成**：只有 B-03/B-06/B-07/B-08 全部通过才注册 GenerationProvider；本地与外部使用相同 Claim 校验，外部额外执行逐请求授权。
8. **验收与开放**：完成分类/检索/问答质量、P95/P50、模型大小、内存、能耗、成本和双端同步一致性报告；M 项证据不全不开放，生成未达标不影响已验证证据能力。

**回滚策略**：

- 文本或索引缺陷：停止新构建并关闭增强结果，保留正式 Bookmark/快照；修复后按当前代际重建，不通过修改 contentHash 或版本标签掩盖错误。
- Provider 升级/回退：按实际 provider/modelVersion 隔离向量，禁止旧查询读取新空间；无法兼容时标 STALE，lexical/证据卡继续。
- 建议缺陷：关闭新建议并保留既有正式整理；用户可清除建议/纠正，不能回滚成删除 Folder/Tag。
- 问答缺陷：撤回不可信 Claim、关闭生成或问答入口，保留本地证据和原文阅读；不得自动向外部发送重试。
- 模型或许可问题：撤销 Provider 注册并由用户确认清理资产；不产生远端删除，不影响其他本地 Provider。
- AI schema 已升级时采用前向修复和更高 versionCode，旧应用不得破坏性读取；派生表可在用户确认后删除重建，正式表不得随 AI 回滚清库。
- 同步回滚只停止 AI 产生的错误正式命令；AI 派生数据从未进入同步，不通过远端广播 AI 清理或模型版本。

## 实施前阻塞项

以下未知项会改变范围、算法、接口、任务或验收，不能由实现者自行假设。可降级的模型项只阻塞对应 Provider，不得被解释为可以虚构能力；其余 M 能力未关闭前不得宣告完整交付。

| ID | 必须确认的内容 | 阻塞点与未确认边界 |
|---|---|---|
| B-00 | 底座与收藏阅读既有阻塞：SDK/设备、SnapshotDocument 线格式和 contentHash 语义、Reader 精确锚点、正式写入/远端回写边界、测试基准与依赖治理 | 共享快照和页面生产接线前；不得为 AI 另建绕过正式事实的快照/阅读路径 |
| B-01 | document_id/source_hash/content_hash/chunk_id 正式算法；NFKC/空白/grapheme/结构分隔规则；UTF-16 fixtures、chunk 容量、覆盖报告和版本升级责任人 | Projector/Chunker/EvidenceRef 生产实现前；所有跨实现 golden fixtures 必须签字冻结 |
| B-02 | 向量 Provider 的实际本地模型/运行时、资产来源/hash/许可、维度、模型大小、最低内存、目标设备和质量/时延是否达标 | EmbeddingProvider 与混合向量入口前；没有合格资源时只交付 LIKE/BM25 和真实降级 |
| B-03 | 是否存在可长期零预算使用的生成模型或已有资源；其所有人、许可、运行时、质量、模型大小、内存、能耗、成本和真机门禁值 | GenerationProvider 注册前；未确认即不交付生成，不虚构资源或成本 |
| B-04 | 既有 Bookmark 的 AI 整理哪些字段允许本地/远端回写；新 Folder/Tag 的允许范围、个人词表规则、批量上限及新收初始整理事务契约 | 建议确认生产接线前；未授权既有字段只本地可用且不显示已同步 |
| B-05 | Folder 范围是否含后代、问答“小范围”篇数、查询/资料长度上限；RRF k/权重/候选/分页、EvidencePolicy 阈值、支持的问题与冲突类型 | ScopeResolver、FusionPolicy、EvidencePolicy 和任务拆分冻结前；不得临时用任意数值宣称验收 |
| B-06 | 授权试用语料、公开演示数据、人工标注责任人、K/样本数、分类质量增益、拒答/引用质量、索引构建、P50/P95、模型/内存/能耗/成本门禁 | 质量评测、性能验收和能力宣传前；失败/降级样本必须保留 |
| B-07 | 本地索引/建议/问答初始开关与保留策略、模型下载网络/大小授权、AI 数据类别保留期限；外部 Provider 数据处理与逐请求授权文案 | 数据管理、模型下载和外部适配前；默认不外发，历史不扩大范围 |
| B-08 | ICU4J 复用及新增模型/推理/能耗工具的许可、包体、ABI/系统兼容、启动/内存预算、分发与测评设备支持 | 新依赖合入前；不指定未验证版本，不以未经批准替代品绕过门禁 |

## Open Questions

无可安全推迟且会改变范围或验收的问题，均列入阻塞表。非关键视觉色值、证据卡排版和文案润色可在不改变 Claim/Evidence/范围语义的前提下评审，不需要另开范围问题。