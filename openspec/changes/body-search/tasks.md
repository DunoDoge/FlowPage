# Tasks

## 1. 正文索引基建（表、DAO、解码服务）

- [ ] 1.1 在 `entry/src/main/ets/core/db/Database.ets` 新增 `bookmark_body` 建表 SQL（`bookmark_id TEXT PRIMARY KEY, body TEXT NOT NULL, snapshot_at INTEGER NOT NULL`）并在 `applySchema` 执行；验证：设备端迁移用例（沿用 `SyncStoreTest.appliesSchemaToLegacyBookmarkTable` 模式）断言旧库 `init` 后 `bookmark_body` 表存在，`hvigorw assembleHap` 通过。
- [ ] 1.2 新建 `entry/src/main/ets/core/db/BodyIndexDao.ets`：`upsertGuardedBySnapshotAt`（旧 `snapshot_at` 不得覆盖新值）、`deleteById` / `deleteMany`、`clearAll`、`listSnapshottedRows`（id+path+snapshot_at 的候选集）、`listIndexedIds`、`searchBodies(ids, keyword)`（IN 查询返回 id+body）；验证：设备端 DAO 用例覆盖守卫 upsert（新时间戳可覆盖、旧时间戳被拒）、删除、按 ids 检索。
- [ ] 1.3 新建 taskpool 解码任务 `entry/src/main/ets/core/parser/BodyTextTask.ets`（`@Concurrent`，入参快照文件内容 string，`ArticleCodec.decode` + `plainText()` + 小写化，出参 string）并接入 `TaskRunner.runString`（4 s 超时 + 同步回退）；验证：设备端用例喂含文字/图片/视频块的 `FLOWPAGE-ARTICLE-4` 样本，断言出参只含文字块文本且已小写。

## 2. 索引生命周期接线（挂钩与回填）

- [ ] 2.1 `entry/src/main/ets/repository/FlowRepository.ets`：`applyMetadata` 与 `applyWebExtract` 在快照写入成功后用内存中的 `ArticleDocument.plainText().toLowerCase()` 走 `upsertGuardedBySnapshotAt`（增量路径无需重读文件）；验证：设备端 Repository 用例断言 `applyWebExtract` 成功后 `bookmark_body` 行存在且正文可搜，`snapshotStatus=OFF` 早退路径不写行。
- [ ] 2.2 `entry/src/main/ets/repository/FlowRepository.ets`：`purgeOne` / `purgeFromRemote` / `clearAll` 同步删除索引行（软删/恢复不触碰）；验证：设备端用例断言彻底删除后行消失、软删除后行保留。
- [ ] 2.3 `entry/src/main/ets/repository/FlowRepository.ets`：新增 `scheduleBodyBackfill()`（`init()` 尾部调用、不 await）：`listSnapshottedRows` 减 `listIndexedIds` 得缺失集 → 逐篇读文件 → 任务 1.3 解码 → 攒批 100 单事务 upsert，循环至清空，进程退出即中断、下次启动续跑；验证：设备端用例预置两个快照文件与空索引，触发回填后 2 行入库且重跑不重复、不阻塞 `init` 返回。
- [ ] 2.4 组内收尾门禁：对 1.1–2.3 涉及的 `.ets` 跑 `check_ets_files` 与 `hvigorw assembleHap`；验证：两条命令零 error。

## 3. 检索与呈现（查询子句、片段、行渲染）

- [ ] 3.1 `entry/src/main/ets/core/db/BookmarkDao.ets`：`buildWhere` 关键词子句扩展为 `(search_text LIKE ? OR id IN (SELECT bookmark_id FROM bookmark_body WHERE body LIKE ?))`（两侧沿用 `escapeLike` 与 `ESCAPE '\'`，子查询不做 view/filter 合并）；验证：设备端 Query 用例覆盖「正文独有词命中」「仅元数据命中结果与排序不变」「空关键词保持无过滤」。
- [ ] 3.2 新建 `entry/src/main/ets/common/Snippet.ets` 纯函数 `extractSnippet(body, keyword, radius=30)`：大小写不敏感首个命中、前后各约 30 字符、按码点边界切片（不产生半个 surrogate）、无命中返回空串；验证：设备端用例覆盖中文命中、emoji 边界、大小写混合、无命中。
- [ ] 3.3 `entry/src/main/ets/model/BookmarkQuery.ets` 的 `BookmarkPage` 增 `bodyHits: Map<string, string>`（id → 片段，键存在即命中，空串表示命中但无片段）；`entry/src/main/ets/repository/FlowRepository.ets` 的 `queryPage` 在 keyword 非空时为当前页 ids 单次 `searchBodies` 查询并用 3.2 切片填充 `bodyHits`；验证：设备端用例断言正文命中行的 `bodyHits` 键存在、片段含关键词、纯元数据命中行无键。
- [ ] 3.4 `entry/src/main/ets/components/BookmarkRow.ets`：新增 `@Param bodyHit: boolean = false` 与 `@Param bodySnippet: string = ''`，命中时显示「正文命中」徽标并以片段行（复用 `highlightSegments` 高亮）替换 `DescriptionText` 渲染位，片段为空回落原摘要；缺省值保证非搜索态零变化；验证：`check_ets_files` + `hvigorw assembleHap` 通过，代码走查确认缺省路径渲染与改动前一致。
- [ ] 3.5 `entry/src/main/ets/components/StreamHome.ets`：`load()` 把 `BookmarkPage.bodyHits` 映射为行参数传入 `BookmarkRow`；验证：`hvigorw assembleHap` 通过，真机/模拟器搜索正文独有词可见徽标与片段。
- [ ] 3.6 组内收尾门禁：对第 3 组涉及的 `.ets` 跑 `check_ets_files` 与 `hvigorw assembleHap`；验证：两条命令零 error。

## 4. 集成验证与文档

- [ ] 4.1 全量门禁：`check_ets_files`（本变更全部改动 `.ets`）+ `hvigorw assembleHap` + `codelinter -c code-linter.json5`；验证：error 为 0。
- [ ] 4.2 设备端套件回归：`hvigorw --mode module -p module=entry@ohosTest -p product=default -p buildMode=debug assembleHap` 后真机/模拟器跑 `aa test -m entry_test`，新增用例与既有套件全绿；验证：测试运行结果全部通过。
- [ ] 4.3 文档收口：`TODO.md` 勾选高优先级第 1 条并注明日期，`docs/wiki/03-data-layer.md` 补 `bookmark_body` 事实；验证：全量内链 grep 校对（纯文档任务）。

## Workflow follow-up

- 项目评审满足后归档该变更并校验归档结果；归档时把「正文索引两写入点/三清理点/回填」速查事实吸收进 AGENTS.md。
- 若后续做 snapshot-sync（快照按需拉取成为第三个快照写入点），需在拉取路径补挂本索引维护。
