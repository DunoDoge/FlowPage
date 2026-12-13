# Design

## Context

见 `proposal.md - Why`。现状事实：

- 列表搜索 = `BookmarkDao.buildWhere` 里的 `search_text LIKE ? ESCAPE '\'`（`core/db/BookmarkDao.ets:291-295`），`search_text` 只由元数据拼接（`model/Bookmark.ets:54-57`）。
- 快照内容全仓库仅两个写入点：`FlowRepository.applyMetadata`（`repository/FlowRepository.ets:864`）与 `applyWebExtract`（`:900`）；清理点三个：`purgeOne` / `purgeFromRemote` / `clearAll`。软删/恢复不动快照文件。
- 正文纯文本的规范提取器已存在：`ArticleCodec.decode` + `ArticleDocument.plainText()`（跳过图片/视频块），解码约 12–15 ms/648 块。
- taskpool 先例：`TaskRunner.runString`（只传 string，2–4 s 超时 + 同步回退），`ArticleDocument` 非 Sendable 不可跨线程。
- 数据库迁移模式：新表用 `CREATE TABLE IF NOT EXISTS`（幂等），无版本号框架。
- 规模基准：单篇快照文本上限 204,800 字符；设备实测 10,000 行 `search_text LIKE` < 200 ms（`Query.test.ets`）；`Limits.searchLimit`（10,000）为未使用死常量。

## Goals / Non-Goals

**Goals:**

- 正文索引与快照生命周期严格同步（两写入点、三清理点全覆盖），含回填与增量写入竞态的安全收敛。
- 关键词检索语义 = 既有元数据子串匹配的扩展（`OR 正文`），排序、分页、防抖、高亮全部沿用。
- 存量快照启动后台幂等回填，不阻塞 `libraryReady` 与首屏。
- 命中呈现：徽标 + 首个命中处片段，非搜索态 UI 零变化。

**Non-Goals:**

- 不做相关性排序/评分（结果沿用列表既有排序）。
- 不引入 FTS/分词/n-gram；不做跨字段短语查询。
- 不索引图片/视频块字段（沿用「媒体块不计搜索」语义）。
- 不设索引开关、不做索引体积管理（超阈值评估留给后续变更）。

## Decisions

### 决策 1：正文文本存 RDB 侧表 `bookmark_body`，而非 bookmark 加列、FTS 虚拟表或运行时扫描

表结构 `bookmark_id TEXT PRIMARY KEY, body TEXT NOT NULL, snapshot_at INTEGER NOT NULL`。`snapshot_at` 是竞态收敛的关键（见决策 4）。备选否决：

- **bookmark 加列**：`queryPage` 等全部 `SELECT *` 路径会把数十 KB 的 body 拖进每一行，列表/同步/批量读全被放大；侧表让 bookmark 表读路径零变化。
- **运行时扫快照文件**：千篇规模每次按键全量解码 ≈ 15 s，不可交互。
- **FTS5**：即便设备 SQLite 编译了它，tokenization 对中文是死穴——unicode61 把连续汉字当一个 token（子串查询全不命中），trigram 要求 ≥3 字符（中文双字词极常见）；且与既有元数据搜索的子串语义不一致。应用层 LIKE 保持语义统一，规模内性能可接受（见风险）。

### 决策 2：检索 = 关键词子句扩展为 `(search_text LIKE ? OR id IN (SELECT bookmark_id FROM bookmark_body WHERE body LIKE ?))`

子查询内外沿用 `escapeLike` 与 `ESCAPE '\'`；`body` 入库时统一小写（与 `search_text` 同构），查询侧 keyword 既有 toLowerCase 不变。备选否决：**JOIN 返回 body 全文**——50 行 × 30 KB 无谓搬运，行渲染只需片段（片段按决策 5 单独取）。

### 决策 3：索引常开，无设置开关

磁盘增长 ≈ 快照文本量 ×1（几十 MB 量级），相对快照目录已占空间可接受；开关会把「搜不到」变成用户配置错误。备选否决：**设置开关默认关**——违背「补齐基线检索能力」的动机，增加一个几乎不该关的开关。

### 决策 4：维护走「带 snapshot_at 守卫的 upsert」，回填与增量写入共用同一入口

`INSERT ... ON CONFLICT(bookmark_id) DO UPDATE SET body, snapshot_at WHERE excluded.snapshot_at >= bookmark_body.snapshot_at`（或等价的先查后写）：快照写入路径与回填路径并发时，旧文本永远无法覆盖新文本，竞态窗口自然闭合。回填只处理「索引缺失的快照 id」（`SELECT` 有文件无行的 id 列表），天然幂等、可中断续跑。备选否决：**回填期间加互斥锁**——回填是分钟级后台任务，锁住快照写入路径得不偿失；**只信回填、写入路径不更新索引**——新抓的正文要等下次启动才可搜，违反 spec 的即时可搜要求。

### 决策 5：片段在仓库层为「当前页」补查，一次 IN 查询取回命中行 body 后切片

`queryPage` 返回后，若 keyword 非空，用当前页 ids 单次 `SELECT bookmark_id, body FROM bookmark_body WHERE bookmark_id IN (...) AND body LIKE ?`，纯函数切片：大小写不敏感找首个命中，取前后约 30 字符，返回 `Map<id, snippet>`（ArkTS `Map` 可用）。`BookmarkRow` 新增 `@Param bodySnippet: string = ''` 与 `@Param bodyHit: boolean = false`，缺省空值保证非搜索态零变化；片段行复用 `highlightSegments` 高亮、替换 `DescriptionText` 的渲染位。备选否决：**片段进 SQL（instr/substr）**——SQLite 字符函数对中文字节/字符歧义大且难测；**行内异步逐行查**——50 行 50 次查询，抖动无收益。

### 决策 6：回填挂 `init()` 尾部 fire-and-forget，taskpool 单篇解码 + 分批事务

`FlowRepository.init` 在 `purgeExpired()` 与 `scheduleCardSnapshot()` 之后调用 `scheduleBodyBackfill()`（不 await）：循环「查缺失 ids → 逐篇读文件 → taskpool 解码+plainText → 攒批 upsert」，批大小 100，单批一事务。解码任务复用 `TaskRunner.runString` 形态（入参文件内容 string，出参纯文本 string，超时 4 s 同步回退）。备选否决：**阻塞 init 等回填完成**——首屏退化，违反 spec；**首个搜索时懒回填**——首次搜索卡分钟级，交互不可接受。

## Risks / Trade-offs

- [超大库 LIKE 全表扫描变慢（万条 × 30 KB 级）] → 查询经 RDB 内部线程异步执行 + 既有 120 ms 防抖，UI 不卡；设备基准 10k 行 < 200 ms，正文列放大后仍在数百 ms 内；实测超阈值再立项评估 FTS/trigram（记入 Non-Goals，不在本变更内自纠）。
- [RDB 体积增长 ≈ 快照文本量] → 常开决策已接受（proposal）；`clearAll`/清理路径同步删行，不留死数据。
- [回填与快照写入竞态] → 决策 4 的 snapshot_at 守卫 upsert，旧文本不可覆盖新文本。
- [taskpool 不可用或超时] → 与既有 `ArticleExtractService` 同款同步回退，回填吞吐降级但不失败。
- [片段切在中文 surrogate 对中间] → 切片纯函数按码点边界收敛（避开 lone surrogate），设备端用例覆盖 emoji。

## Migration Plan

无列迁移：`bookmark_body` 以 `CREATE TABLE IF NOT EXISTS` 建表，旧库升级即建即用。存量数据迁移 = 启动后台回填，无需用户动作。回滚 = 停止维护并 `DROP TABLE`（或仅停用查询子句），列表搜索退回纯元数据，无数据损失——快照文件始终是事实源，索引是纯派生物。

## Open Questions

- 片段宽度与徽标视觉细节（±30 字、徽标文案样式）——实现期按真机观感微调，不影响 spec 口径。
- 回填批大小（100）与单篇超时——实现期按真机吞吐实测微调。
