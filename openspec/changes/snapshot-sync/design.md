# snapshot-sync 设计

## Context

- ADR-0003（`docs/adr/0003-snapshot-local-never-synced.md`）将快照与阅读位置一并定为永不同步；本变更推翻其快照半部分、保留位置半部分（用户已确认：opt-in 快照同步，位置维持本地）。
- 同步引擎 `entry/src/main/ets/core/sync/SyncEngine.ets`：同轮顺序 文件夹 → 书签 → 墓碑（墓碑两处阶段 ：315-332 / :454-475，负责远端 `items/<id>.json` 删除）；`SyncReport` 汇总各阶段成败；实体走 `EntityHooks` 抽象。
- 传输层 `entry/src/main/ets/core/sync/WebDavTransport.ets`：远端布局 `FlowPage/v1/{items,folders,tombstones}` 硬编码；内建瞬时失败重试（429/502/503/504 与 `NET_*`）、`WebDavPacer` 限流节流与熔断早停——快照上传直接继承，不另造重试。
- `sync_state` 表（`entry/src/main/ets/core/db/Database.ets` :80-84，key/value TEXT）建表即有、从未使用——现成宿主。
- 快照 IO 收口在 `entry/src/main/ets/core/service/SnapshotStore.ets`（`filesDir/snapshots/<id>.txt`，`FLOWPAGE-ARTICLE-4` 格式，本地写入点仅 `FlowRepository.applyMetadata` :864 与 `applyWebExtract` :900，清理点 `purgeOne` :1058 / `purgeFromRemote` :1103 / `clearAll` :1465）。
- 打开链路：`FlowRepository.loadArticle`（:925）被 `DetailContent`（:111 / :214 / :222 / :595）与 `ReadingShell`（:351）调用，本地快照缺失时返回 null，UI 回落抓取/提取 CTA。
- `SyncRecord.toBookmark()` 强制 `snapshotStatus=PENDING`（`SyncRecord.ets` :115）——拉取触发不能依赖 `snapshotStatus`，必须靠独立的远端索引。
- 交叉依赖：若 `body-search` 已落地，快照拉取落盘是**第三个快照写入点**，须同挂 `bookmark_body` 索引维护。

## Goals / Non-Goals

- Goals：开关开启后，快照随同步增量上行、新设备按需取回、墓碑清理远端快照；关闭时零快照流量。
- Non-Goals：阅读位置同步（位置半部分维持 ADR-0003）；快照 LWW 精确排序（见 D4 已声明限制）；同步轮全量下载快照（按需拉取）；开关关闭后的远端孤儿清理。

## Decisions

### D1. 远端布局：一文件一快照 `FlowPage/v1/snapshots/<id>.txt`

每书签一个文件，内容与本地快照字节一致（同 `FLOWPAGE-ARTICLE-4` 格式，无需转码层）。逐文件 PUT/DELETE 使增量天然成立，墓碑清理为单文件删除，目录 PROPFIND 即全量清单。

**备选与否决**：单档案文件（全部快照打一个包——任何一条变化都要整包重传，且 ETag 粒度失效）；快照内容内嵌进 `items/<id>.json`（记录体积暴涨至数百 KB，破坏既有记录语义与 `SyncRecord` 迁移）。

### D2. 上传增量按本地台账（size + mtime），不碰书签表 schema

`sync_state` 存 `snap_ledger:<id>` = `size:mtime`。每轮（开关开）扫 `snapshots/` 目录 stat 各文件，与台账 diff：有变化或无记录 → PUT → 成功才写台账（沿用「成功后回写」的既有上传竞态守卫风格）。快照文件不可变（写入即定稿），size+mtime 足以判变。

**备选与否决**：书签表加 `snapshot_dirty` 列（动 schema 与 `SyncRecord`，收益不比文件 stat 大）；每轮逐文件 HEAD 比对 ETag（N 次请求对账，坚果云等限流服务商不可承受）。

### D3. 拉取 lazy：每轮一次 PROPFIND 维护远端索引，打开时才 GET

同步轮只 PROPFIND `snapshots/` 一次，把「远端存在哪些快照」写进 `sync_state`（`snap_remote:<id>` = etag/size），**不下载内容**。打开链路（`loadArticle` 读本地快照未果）查索引：命中且开关开 → 异步 GET → 经 `SnapshotStore` 落盘 → 更新台账（防下一轮回传）→ `notify()` 重载进入阅读；未命中/失败回落现状路径。下载期间 UI 复用既有 loading 态。

**备选与否决**：同步轮全量下载快照（首同步即 N×200KB 流量与时长，限流服务商直接熔断；按需覆盖 90% 场景——用户不会打开全部收藏）；打开时实时 HEAD 探测（每次打开多一跳延迟，且无离线清单）。

### D4. 冲突规则：本地优先，不拉取覆盖

本地已有快照的书签永不因远端存在快照而覆盖本地。理由：快照是**派生数据**（可重新抓取），两台设备对同一 URL 的抓取差异无对错之分；阅读位置按块索引锚在本地快照上，覆盖即漂移。主场景（换机/清数据，本地全无）不受该规则影响。

**备选与否决**：LWW by 抓取时间戳（快照无跨设备可信时钟，需扩 `SyncRecord` schema 3→4 携带快照 hash/时间——正确但重，留作后续增强，本变更不承诺）；remote-wins（破坏本地位置锚点，违背本地优先架构原则）。

### D5. 状态宿主：复用现成未用的 `sync_state` KV 表

台账与远端索引各按 id 一行，墓碑/清理时随行删除。无新表、无书签表迁移、无 `SyncRecord` 字段变更。

**备选与否决**：新表 `snapshot_sync_state`（schema 面积无谓膨胀——KV 语义现表已覆盖）；preferences（同步状态属 RDB 事实源域，且卡片/preferences 跨进程缓存陷阱在前）。

### D6. 引擎接入：专用轻量阶段，不复用 EntityHooks

`SyncEngine.run()` 在书签阶段后、墓碑阶段前插「快照上传阶段」（内部：目录扫描 → 台账 diff → 逐文件 PUT → 台账回写），墓碑两处阶段在同轮删除 `snapshots/<id>.txt`。快照无行级 dirty/rev/ETag-if-match 语义，与书签/文件夹/墓碑的实体 hooks 形状不同，硬套 `EntityHooks`（row/etag/lastModified 三元组）只会造出假实体。

**备选与否决**：复用 `EntityHooks` 走通用实体通道（上述形状不匹配）；独立第二引擎（割裂同轮报告/节流/熔断共享）。

### D7. 传输层新增五个 snapshots 方法，继承重试与节流

`SyncTransport` 接口与 `WebDavTransport` 新增：`ensureSnapshotsDir`（MKCOL，405 已存在视为成功）、`putSnapshot(id, content)`、`getSnapshot(id)`、`deleteSnapshot(id)`、`propfindSnapshots()`。全部走 `WebDavTransport.request()` 既有重试/Pacer/熔断路径，快照 PUT 计入同轮限流预算。远端布局常量与 items/folders/tombstones 并列。

**备选与否决**：引擎直调泛型 `request()` 自拼动词与路径（远端布局常量泄漏出传输层，接口失去按方法桩的测试替身接缝）；单一 `rawRequest(verb, path, body)` 门面（同泄漏，且五个动词的失败面无法按方法约束）。

### D8. 开关：同步页 WebDAV 配置区内，preferences 键 `sync_snapshots`，默认关

同步页（`pages` 页签域）连接配置区新增 Toggle，持久化本机 preferences（与 `auto_snapshot` 同模式：`SettingsPage.ets` :14 的 `AUTO_SNAPSHOT_KEY` 先例），默认 false。引擎每轮开始读一次。存储体积提示文案随开关展示。

**备选与否决**：设置页全局开关（快照同步语义依附于 WebDAV 连接，与连接配置分置两头易脱节）；默认开（快照流量大，opt-in 是用户确认的方向）。

### D9. 拉取落盘沿用 `SnapshotStore`，挂 body-search 索引（若已落地）

按需拉取的内容经 `SnapshotStore.writeById` 落盘（路径/格式/校验单点收口）；若 `body-search` 已合入，落盘后同挂 `bookmark_body` 守卫 upsert（拉取内容即第三写入点）；未合入则留 TODO 标注。`purgeFromRemote`（同步侧删除）清理本地时已覆盖索引清理（body-search 任务 2.2），本变更不重复。

**备选与否决**：绕过 `SnapshotStore` 直写 `filesDir/snapshots/<id>.txt`（路径/格式/校验失去单点收口，凭空多出第三套写法）；落盘前重解析校验内容（远端文件即本机 `FLOWPAGE-ARTICLE-4` 定稿格式，重解析无决策价值、白付解析成本）。

### D10. ADR-0009 supersede ADR-0003 快照半部分

append-only：新增 `docs/adr/0009-snapshot-opt-in-sync.md`，状态 Superseded-by 链指向 ADR-0003（位置半部分继续有效，ADR 内注明分界），ADR-0003 头部加 superseded-by 链接。`docs/adr/README.md` 索引更新。

**备选与否决**：原地改写 ADR-0003 删除快照半部分（违反 `docs/adr/` append-only、推翻走 Superseded 链的仓库约定）；不落 ADR 只留变更记录（「快照永不同步」的旧结论仍留在 ADR 索引里误导后续决策）。

## Risks / Trade-offs

- 快照 PUT 体量大（≤204,800 字符/篇）：限流服务商（坚果云 ~1 req/s）下首同步上传阶段耗时长——Pacer 节流兜底、熔断早停防雪崩、报告如实呈现；可分多轮完成。
- 本地优先规则使双设备快照分歧永久保留（互不覆盖）——已声明限制，派生数据语义下接受。
- PROPFIND 清单与逐文件台账可能短暂不一致（同步间隙远端被他机改动）——按需 GET 失败回落现状路径，自愈。
- 开关关闭遗留远端孤儿文件——已声明行为，不做清理（避免关闭态产生快照请求，破坏「零快照流量」承诺）。

## Migration Plan

无 schema 迁移（`sync_state` 已建表）。开关默认关 = 现状行为零变化；开启后首轮自动 MKCOL + 增量上传。`SyncStoreTest` 既有旧结构用例不受影响。

## Open Questions

（无）
