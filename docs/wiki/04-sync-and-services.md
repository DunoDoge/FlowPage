# 同步与服务

本篇说明 WebDAV 协议实现、同步算法、合并/墓碑语义、凭据加密，以及元数据抓取与服务卡片数据。

## 1. 远端布局

同步只使用标准 WebDAV 方法，远端根为用户配置的 URL，目录固定为：

```
<base>/
└── FlowPage/
    └── v1/
        ├── items/<bookmark-id>.json       # 一条书签一个文件
        ├── folders/<folder-id>.json       # 一个文件夹一个文件
        ├── snapshots/<bookmark-id>.txt    # opt-in 正文快照，一笺一文件（默认不同步）
        └── tombstones/<entity-id>.json    # 彻底删除的墓碑（书签与文件夹共用）
```

`ensureBase()` 依次 MKCOL `FlowPage/v1` 与 items/folders/tombstones；`405` 视为已存在。`snapshots/`
目录只在「同步正文快照」开启且有文件待传时按需 MKCOL（关闭态零快照请求）。文件名使用
`encodeURIComponent(id)`。标签表结构、冲突记录始终不在远端；`SyncRecord` / `FolderSyncRecord` 为 JSON，
快照文件与本地字节一致（`FLOWPAGE-ARTICLE-4`）。

## 2. WebDavTransport

[WebDavTransport.ets](../../entry/src/main/ets/core/sync/WebDavTransport.ets) 实现
[SyncTransport](../../entry/src/main/ets/core/sync/SyncTransport.ets) 接口：

| 方法 | HTTP | 约定 |
|---|---|---|
| `test()` | `PROPFIND` Depth 0 | 接受 207/200；401/403/404 转成明确错误 |
| `ensureBase()` | `MKCOL` ×5 | 201/200/405 成功；409 → `PARENT_MISSING` |
| `listItems()` | `PROPFIND` Depth 1 | `WebDavXml.parseItems()`，只收 `.json` |
| `listFolders()` | `PROPFIND` Depth 1 | 同上，目录为 `folders/` |
| `listTombstones()` | `PROPFIND` Depth 1 | 404 视为空列表 |
| `put(name, json, etag)` | `PUT` | 已知 ETag 时带 `If-Match`；新文件不带条件头 |
| `get(name)` | `GET` | 返回状态、正文、ETag |
| `remove(name)` | `DELETE` | 404 视为删除成功，便于重试 |
| `getFolder/putFolder/removeFolder` | `GET` / `PUT` / `DELETE` | 与书签同名方法语义一致，目录为 `folders/` |
| `putTombstone(id)` | `PUT` | JSON `{schema,id,purgedAt}` |

- 认证是 `Authorization: Basic base64(user:password)`；日志用 `safeUrl()` 隐藏 URL 中内嵌的凭据。
- PUT 成功后优先读响应头 `ETag`（大小写不敏感）；缺失时补一次 `PROPFIND Depth: 0` 读取并写回。
- 上传使用本次目录列表返回的远端 ETag，而不是本地可能过期的 `remote_etag`；远端不存在时不带 `If-Match`，
  这是避免 409/412 的关键。
- [WebDavXml.ets](../../entry/src/main/ets/core/sync/WebDavXml.ets) 是正则解析：href 末尾 `/` 跳过，
  去 query、URL 解码、只保留 `.json`；ETag 支持弱 ETag 与实体转义。
- 所有请求超时：连接 10s / 读取 30s；网络异常统一抛 `NET_<code>`。

## 3. 配置与凭据

[SyncConfigStore.ets](../../entry/src/main/ets/core/sync/SyncConfigStore.ets) 把配置存在 preferences
`flowpage_sync` 的单个 `webdav_config` JSON 中（避免多键写入不一致）：

```json
{ "url": "...", "user": "...", "passwordEnc": "<nonce>:<cipher>", "fingerprint": "url|user" }
```

- `fingerprintOf(url, user)` 去掉 URL 尾部 `/`、user 去空格转小写；保存时返回“是否变化”。
  `SyncPage` 在变化时调用 `clearRemoteEtags()`，只清 ETag、不清 `dirty`。
- `CredentialCipher` 使用 HUKS 中别名 `flowpage_sync_credential_key` 的 AES-256 密钥，GCM 模式、
  12 字节随机 nonce、AAD `flowpage-sync-credential`；输出 `base64(nonce):base64(cipher+tag)`。
- 解密失败或缺少密文时 `credentialInvalid=true`、密码为空，同步页要求重新输入。磁盘上不落明文密码；
  明文只存在于内存和密码输入框。
- `last_sync` 记录上次成功同步时间；`SyncConfigStore.clear()` 同时清旧版兼容键。

## 4. 同步引擎

[SyncEngine.ets](../../entry/src/main/ets/core/sync/SyncEngine.ets) 的 `sync()` 负责读配置和并发保护
（静态 `running`，重复进入抛 `BUSY`）；`run(transport, context)` 接受任意 `SyncTransport`，测试用 FakeTransport
直接跑这一层。

### 4.1 执行阶段

```
test → ensureBase → listItems / listFolders / listTombstones
  → 处理远端墓碑（书签与文件夹同一张墓碑表，uuid 不会撞）
  → syncCollection(文件夹)：同一套三阶段循环，经 EntityHooks 注入差异
  → syncCollection(书签)：缺失则下载；存在则规划；仅本地则上传
  → 快照阶段（开关开启）：PROPFIND snapshots/ 维护远端索引 → 台账 diff → 逐文件 PUT
  → 发布本地墓碑并删除远端对应文件（items / folders / snapshots 都查）
  → setLastSync + FlowRepository.afterSync() → 中文汇总
```

- **开关**：`flowpage_settings.sync_snapshots`，默认 `false`；每轮开始时读一次，关闭时本轮完全不碰
  `snapshots/`（零请求、零索引写入）。开关位于同步页 WebDAV 配置区。
- **快照上传**：扫 `filesDir/snapshots/*.txt`，以 `size:mtime` 与 `sync_state.snap_ledger:<id>` 比对，
  变化/新增项才 PUT；成功即时回写台账与 `snap_remote:<id>`（同轮索引可用），失败计数、下一轮重试。
- **远端索引**：每轮一次 `PROPFIND snapshots/`，把远端存在的快照写入 `sync_state.snap_remote:<id>`
  （新增/变更覆盖、远端消失删行）；**只记清单不下载内容**。
- **按需拉取**：打开一个本地无可读快照的书签且索引命中时，才 GET → `SnapshotStore` 落盘 →
  回写台账（避免下一轮回传）→ 写 `bookmark_body` 正文索引 → `notify()` 进入阅读。本地已有快照
  （或在盘文件存在）永不因远端而覆盖（本地优先）；失败回落现状并提示，可重试。
- **墓碑清理**：开关开启时，墓碑阶段删除远端 `items` / `folders` 的同时删除 `snapshots/<id>.txt`
  （仅对我们上传过的快照 id 发 DELETE），并清 `snap_ledger:` / `snap_remote:` 行；关闭时保留孤儿。
- 阅读位置 `flowpage_reader` 始终只存本机，不参与任何上传。

- **远端墓碑**：本地同 id 存在书签则 `purgeFromRemote()`、存在文件夹则 `purgeFolderFromRemote()`
  （删本地、快照、本地墓碑）；本地有同 id 墓碑则移除；远端 `items/` 或 `folders/` 仍有对应文件则 DELETE。
- **远端条目**：两端任一有同 id 墓碑就直接跳过，防止复活。本地缺失则 GET + `upsertFromRemote()` /
  `upsertFolderFromRemote()`。本地存在则按 §4.2 规划。
- **仅本地条目**：远端从未出现且本地不 dirty 时也上传（首次全量）；有远端记录且不 dirty 时跳过。
- **本地墓碑**：远端墓碑不存在时先 `putTombstone()`，再删远端 `items/` 与 `folders/` 里的对应文件，
  最后删本地墓碑。PUT 或 DELETE 失败会 `markTombstoneFailed()`，保留墓碑并计入失败，下一轮重试。
- 汇总 `SyncReport`：`uploaded / downloaded / skipped / deleted / failed / firstFailure`，最后生成
  `上传 x · 下载 y · 跳过 z[ · 删除 n][ · 失败 m（首个原因）]`。

### 4.2 规划规则

[SyncPlanner.ets](../../entry/src/main/ets/core/sync/SyncPlanner.ets) 是纯函数：

| 函数 | 条件 | 动作 |
|---|---|---|
| `planForExisting` | 远端无 ETag 或 ETag 相同 | dirty ? UPLOAD : SKIP |
| | ETag 不同 | FETCH |
| `planAfterFetch` | `remoteUpdatedAt > localUpdatedAt` | DOWNLOAD |
| | 否则本地 dirty | UPLOAD |
| | 否则本地 ETag 为空 | ADOPT_ETAG |
| | 其余 | UPLOAD |
| `planForLocalOnly` | 不 dirty 且远端已知 | SKIP |
| | 其余 | UPLOAD |

`ADOPT_ETAG` 用条件更新写入远端 ETag；若期间本地被修改导致条件不匹配，则改为上传。

LWW 比较的是 `updatedAt`，`rev` 只用于并发写入检测与记录版本，**不参与新旧判断**。

### 4.3 上传竞态

上传前记录 `expectedRev = rev` 与 `expectedUpdatedAt = updatedAt`；PUT 成功后调用
`setRemoteEtagIfUnchanged()`。仅当两列仍匹配才写 `remote_etag`、清 `dirty`。同步期间用户又编辑时条件失败，
记录保持 dirty，下一轮继续上传新版本。这一情形不计入 `uploaded`，而计入 `skipped`，因为本轮上传的内容
没有成为最新版本；`uploaded` 只统计 ETag 已回填、`dirty` 已清除的条目。

### 4.4 失败语义

单条 PUT/GET/DELETE 失败只累加 `failed` 并记录首个错误，不中断整轮；整轮仍会写 `last_sync`，
但 `SyncPage` 会在 `failed > 0` 时提示“同步完成，但有 N 条失败”，不会误报完全成功。

## 5. 合并与冲突

[SyncRecord.ets](../../entry/src/main/ets/core/sync/SyncRecord.ets) 是书签远端 JSON 的字段白名单（schema 3）：
id、url、标题/摘要/站点/图标/封面、备注/摘录、标签、`folderId`、`source`、时间戳、阅读状态、
星标/归档/删除、rev、deviceId、链接状态。不含 `snapshotPath`、`searchText`、`remoteEtag`、`dirty`。
解析兼容旧 schema：schema 1 无 `folderId/source`，schema 2 无 `folderId`，缺的字段按空值读取并在合并时
保留本地值（对端升级后自然收敛）。

[FolderSyncRecord.ets](../../entry/src/main/ets/core/sync/FolderSyncRecord.ets) 是文件夹远端 JSON（schema 2）：
id、parentId、name、position、kind、createdAt、updatedAt、rev；同样不带本地专有列。

`FlowRepository.upsertFromRemote(record, etag)`：

1. 本地存在同 id 墓碑 → 拒绝，避免已彻底删除的条目复活。
2. `normalizeUrl(record.url)` 为空 → 拒绝。
3. 本地已有记录且 `dirty=true` → 把本地与远端 JSON 写入 `conflict`（`reason='lww-remote-wins'`），
   然后仍以远端版本覆盖（LWW 远端优先）。
4. `carryLocalFields()`：正文快照字段（`snapshotPath/snapshotStatus/snapshotAt`）始终保留本地值；
   `source` 仅当远端 schema < 2、`folderId` 仅当 schema < 3 时保留本地值；若远端 `linkStatus=0` 而本地
   已有检查结果，则保留本地链接状态。
5. 已有记录 `rev = 本地 rev + 1`，写入 `remoteEtag`，`dirty=false`；新记录直接插入。
6. 落库后若书签存活且带 `folderId`，`restoreChain()` 复活其文件夹祖先链——否则对端恢复的书签会
   藏在软删除文件夹下不可见。

`upsertFolderFromRemote(record, etag)`：同样先查墓碑、拒绝空名；同名兄弟落地时
`dedupedName()` 给后来者改名（两台设备或两次导入可能产生同名不同 id 的兄弟），其余 LWW 覆盖。
**文件夹不写 conflict 表**——冲突 UI 没有文件夹形态，输掉的改名再改一次即可恢复。

冲突表在同步页可见：显示数量与列表，可展开查看本地/远端 JSON，并选择「恢复本地」或「采用远端」。
恢复会写回 bookmark、`rev+1`、`dirty=1`，并删除对应 conflict 记录；采用远端时快照三字段保留本地，
`source/folderId` 按记录 schema 处理。未做字段级合并，极端同时修改仍可能丢失败方字段。

## 6. 服务卡片

卡片数据由 [CardSnapshot.ets](../../entry/src/main/ets/core/service/CardSnapshot.ets) 和
[CardPublisher.ets](../../entry/src/main/ets/core/service/CardPublisher.ets) 维护：

- `FlowRepository.writeCardSnapshot()`：
  - **灰池**（今日笺候选）：`BookmarkDao.listDustPool(50)` 取最老的至多 50 条 `read_state=0 AND archived=0 AND deleted=0`；
    灰池为空时回落「最近收下」（`listForCard(10)`，现行为），库空则今日笺为空态「纸还空着」。
  - **今日笺**：`common/DailyPick.ets` 的 `resolvePick(poolIds, pick_id, pick_date, now)` 日期种子确定性选笺——
    同日且上次选中仍在池中则保持，否则按 `dayOrdinal % poolSize` 轮换；应用进程与卡片进程共用同一纯函数。
  - 最近：仍取 `listForCard(10)` 前 3 条，序列化为「标题 \u0001 域名 \u0001 id」换行串（标题压单行）；
  - 统计：未归档总数。
- 写入 preferences `flowpage_card` 的 `today_title/today_domain/today_id/today_pick_id/pick_date/recent_lines/total_count/today_candidates`。
- `CardPublisher.publish()` 先用 `formProvider.getPublishedRunningFormInfos()` 获取运行中的卡片并刷新
  持久化 ID 列表；失败时回退到 `flowpage_card_forms.form_ids`，逐个 `updateForm()`。
- **跨进程陷阱**：卡片 Ability 与应用不在同一进程。`CardSnapshot.open()` 在读取前必须调用
  `preferences.removePreferencesFromCacheSync()`，否则会读到旧快照。
- [TodayCardAbility.ets](../../entry/src/main/ets/formability/TodayCardAbility.ets) 处理 `onAddForm`（登记 ID）、
  `onUpdateForm` / `onFormEvent`（刷新）、`onRemoveForm`（移除 ID）。`onUpdateForm` 调
  `CardSnapshot.recomputePick()`：日期键非今日时仅凭持久化灰池重算并写回 `today_pick_id/pick_date`（有变更才
  `updateForm`），**不开数据库、不拉起应用进程**；同日不写。候选池缺失/损坏时返回 false、回落既有快照字段。
- 卡片 UI 使用 V1 `@Component` + `@LocalStorageProp`：`today_pick_id` 对应候选作为默认位（`indexOf`，未命中回落 0）；
  「换一笺」只本地循环 `index`、不写 preferences，池不足两条不显示入口。点击 `postCardAction` 以 `router` 拉起 `EntryAbility`。
- `FlowRepository.notify()` 已把“写快照 + 推送”串行合并，多个连续写入不会并发打架。

## 7. 元数据与正文快照

[MetadataService.ets](../../entry/src/main/ets/core/service/MetadataService.ets)：

- `fetch(url)`：GET，8s 连接/读取超时，限制 512 KiB；按响应头 `charset` 或 `<meta charset>` 解码，
  失败回退 UTF-8。抓取 `og:title`（回退 `<title>`）、`og:description`（回退 `description`，再回退正文前 160 字）、
  `og:site_name`、`og:image`、`rel=icon`（回退 `/favicon.ico`），相对地址用 `URL` 解析。
- 正文由 [ArticleExtractor.ets](../../entry/src/main/ets/core/parser/ArticleExtractor.ets) 提取：剔除
  script/style/nav/aside/form 等噪声，只移除 `<article>` / `<main>` 外的 header/footer（保留正文容器内
  header 导语）。**选容器前先对 `<body>` 做一次 junk 清理**（包括 `<article class="comments">` 等），再按清理后的
  body 计分，避免评论/导航体量把真实正文挤成“teaser”。优先 `<article>` → `<main>` → 正文 class/id 容器 →
  `<body>`，所有候选都需覆盖 body 至少 50%；junk 命名按 class/id 的 `[\s_-]+` token 精确匹配（不再用裸子串，
  因此 `downloads` / `uploads` / `threads` / `unavailable` / `commentary` 不会被误删）。`teaser` / `recommend` /
  `related` / `promo` 为强 teaser，`card` / `summary` 为弱 teaser；强弱 teaser 都**只在存在另一个非 teaser 的
  `<article>` 竞争正文且删除后仍剩至少 200 字非 teaser 文本时**才删除；`<main>` 与正文 class/id 包装可能只是把
  teaser 和未命名评论包在一起，不算竞争容器；未被命名的 `<div>`（如评论）同样不算，此时保守保留 teaser，
  宁可留下 teaser 也不丢唯一正文。`post-meta` / `entry-meta` / `post-header` 等元信息
  命名同样按 token 当噪声删除，候选过小时回退 `<body>`；用标签栈输出 heading / paragraph / quote / listItem /
  code 块，保留段落边界、换行与代码换行。标题去重会先剥离 ` - ` / ` | ` / ` · ` / ` — ` / ` – ` 等站点后缀，
  支持 CJK 短标题前缀匹配，并可跳过首个日期/作者行；总文本（含空块 fallback）截断到 204800 字符
  （`Limits.snapshotBytes`）。
  标题截 200 字符、描述截 400 字符。
- `checkLink(url)`：HEAD，405/403 时 GET 兜底；2xx/3xx 可用（1），404/410/5xx 可能失效（2），其余未知（0）。
- 小红书走专用 SSR 解析（`common/XhsNote.ets` + `core/service/XhsExtractService.ets`，taskpool + 同步回退）：
  从 `"data":{"noteData":{…}}` 取 `title`/`desc`/`imageList`，正文 = `desc` 清洗 + 图片块；抓取地址
  `discovery/item/<id>?xsec_token=…`（`explore` 仅落库/打开），`xhslink` 短链用 GET 跟随后解析首个 noteData；
  无 noteData/安全页不写快照；自动抓取与阅读层「阅读」都不再走通用 `ArticleExtractor`。
- `FlowRepository.applyMetadata()` 只在标题为空或等于域名兜底时用抓取标题覆盖，避免覆盖用户手改标题；
  小红书另对 `小红书`/` - 小红书` 等泛化标题用 `noteData.title` 修复。结构化快照落盘后
  `snapshotStatus=DONE`；抓取失败保留原快照状态，不覆盖已有正文。
- 设置页「自动保存正文快照」关闭后（preferences `flowpage_settings.auto_snapshot=false`），
  `MetadataService.fetch(url, false)` 仍抓取标题/摘要，但不返回正文；没有可读旧快照时写 `OFF`，
  已有可读快照保持 `DONE`，仍可阅读。
- [SnapshotStore.ets](../../entry/src/main/ets/core/service/SnapshotStore.ets)：仍写
  `filesDir/snapshots/<id>.txt`，内容是带 `FLOWPAGE-ARTICLE-2` 版本头的结构化文本
  （`core/service/ArticleCodec.ets` 编解码），块行第三字段携带链接区间；旧
  `FLOWPAGE-ARTICLE-1`/纯文本快照读取时降级为无链接段落，同步仍不包含正文。
- 链接页的临时阅读由 `ReaderPageLoader` 原生抓取，不写 RDB/快照；浏览器「阅读」用
  `WebviewController.runJavaScriptExt('document.body.innerHTML')` 取实时 DOM 后复用 `ArticleExtractor`。
- 提取规则更新后，详情页“重新抓取”在提取到有效正文时覆盖旧快照；抓取失败或正文为空时保留旧快照。

## 8. 错误文案

[SyncErrorText.ets](../../entry/src/main/ets/core/sync/SyncErrorText.ets) 把内部错误串映射为中文：
`AUTH_401`（坚果云需应用密码）、`AUTH_403`、`NOT_FOUND`、`NO_CONFIG`、`NO_CREDENTIAL`、`BUSY`、
`PARENT_MISSING`、`NET_*`（2300006/2300007 不可达、2300028 超时）、`PUT_*`（401/403/409/412）、
`DELETE_*`、`GET_*`、`MKCOL_*`、`PROPFIND_*`、`STATUS_*`。新增错误码应同时补这里，避免 UI 直接显示内部串。
