# Proposal

## Why

列表搜索只覆盖元数据（标题/摘要/站点/URL/备注/摘录/标签），快照正文不进搜索索引——收过的内容里写了什么，搜索框找不到。竞品（Raindrop Pro / Cubox / Pinboard）均把全文检索作为核心能力，而本应用的正文快照已全部落在本机（`filesDir/snapshots/`），补索引即可对齐，纯本地工程、无隐私代价（TODO.md 高优先级第 1 条）。

## What Changes

- 新增 RDB 侧表 `bookmark_body`，持久存储从快照提取的正文纯文本（只取文字块，图片/视频块按既有语义不计入），随快照写入/清理同步维护。
- 关键词搜索从「仅元数据」扩展为「元数据 OR 正文」子串匹配，沿用现有排序、分页与防抖，不引入相关性排序。
- 正文命中的书签行在结果列表显示「正文命中」徽标，并以命中处前后片段替换原摘要行展示（片段内关键词高亮沿用现有 `Highlight` 工具）。
- 应用启动后在后台对存量快照做幂等回填：逐篇解码入库、可中断续跑，不阻塞首屏。
- 不引入 FTS、不新增权限、不新增第三方依赖。

## Capabilities

### New Capabilities
- `body-search`: 快照正文索引的维护契约（写入/清理/回填生命周期）与正文搜索的结果呈现契约（命中、片段、徽标、性能边界）。

### Modified Capabilities

（无——列表搜索、快照生命周期均不在既有任何规格的 REQUIREMENTS 覆盖内；本变更全部为新增能力。）

## Impact

- 数据库：`entry/src/main/ets/core/db/Database.ets` 新表 `bookmark_body`（`CREATE TABLE IF NOT EXISTS`，无列迁移）。
- 数据访问：新增 `BodyIndexDao`；`BookmarkDao.buildWhere` 关键词子句扩展为 OR 子查询。
- 仓库层：`FlowRepository` 在 `applyMetadata` / `applyWebExtract`（快照仅有的两个写入点）upsert 索引，在 `purgeOne` / `purgeFromRemote` / `clearAll`（三个清理点）删行；`init` 后新增后台回填。
- 离线程：复用 `TaskRunner.runString` 模式的 taskpool 解码任务（`ArticleCodec.decode` + `plainText()`，仅传字符串，`ArticleDocument` 不跨线程）。
- UI：`components/BookmarkRow.ets` 新增徽标与片段渲染（`@Param` 缺省空值，非搜索态零变化）；`components/StreamHome.ets` 为当前页补查片段。
- 测试：设备端覆盖 DAO 检索与回填幂等；纯函数片段提取入设备端套件。
- 代价：磁盘增长约等于快照文本量（图片不入库），量级为几十 MB；索引常开，不设设置开关。
