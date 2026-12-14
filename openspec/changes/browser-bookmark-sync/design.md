# Design

## Context

现状见 `proposal.md`。与本设计直接相关的代码事实：

- 远端合同是逐实体 JSON：`FlowPage/v1/items/<id>.json`（`SyncRecord` schema 3）、`folders/<id>.json`（`FolderSyncRecord` schema 2）、`tombstones/<id>.json`；传输层 `core/sync/WebDavTransport.ets` 已内置重试、节流、熔断（`WebDavRetryPlanner` / `WebDavPacer`）。
- 本地 `bookmark.url_key` 有唯一索引（`Database.ets:105`）；`SyncRecord` 不存 `url_key`，下载时由 `normalizeUrl` 现算（`SyncRecord.ets:93`）。`FlowRepository.upsertFromRemote` 对同 `id` 走 LWW，对「不同 id 同 URL」会执行 `dao.insert` 并撞唯一约束。
- 收笺路径 `FlowRepository.saveUrl` 的身份链路是 `PlatformLinkResolver.expand → canonicalize → normalizeUrl`（`FlowRepository.ets:788-792`），比同步下载多出平台展开/清洗。
- 文件夹以 `parentId + position + kind` 建模，`kind` 已承载 `toolbar` / `unfiled` 语义标记（`Folder.ets:10`、`FolderSyncRecord.ets`），HTML 导入导出已复用。
- 主 App 是 ArkTS 严格子集、零第三方运行时依赖；扩展是独立的 JS/TS 工程，不能直接 import ArkTS 代码。

## Goals / Non-Goals

**Goals:**

- 一个可配置镜像根的 Chrome/Edge MV3 扩展，作为 WebDAV 的第三个对端，双向镜像书签与文件夹。
- 两侧共享同一 URL 身份与去重语义，且用可执行向量钉住，不靠人肉对齐。
- App 侧对「不同 id 同 `url_key`」做收敛而不是同步失败。
- 接管可回退，且回退不泄漏成对流笺的删除。

**Non-Goals:**

- 不把扩展并入 HAP 构建，不在 HAP 引入第三方依赖。
- 不同步正文快照、不改动阅读器/抓取链路。
- 不在浏览器侧表达阅读状态/星标/标签等流笺语义（纯书签树镜像）。
- 不做 Firefox/Safari 适配（本次仅 Chromium MV3）。

## Decisions

### D1 扩展形态：完整同步对端（而非收件箱 / HTML 往返）

**决策**：扩展直接读写 `FlowPage/v1` 合同，自带一轮同步循环，与手机端平级。

- 备选 A：**收件箱模式**（扩展只往 `inbox/` 追加 URL，手机 drain 后 `saveUrl`）。否决：只能收、不能下行，也拿不到「改名/删除/移动回传」，不满足用户选定的完全双向。
- 备选 B：**HTML 往返**（扩展导出 Netscape HTML，用户导入）。否决：手工、非实时，且删除/移动无法表达。
- 备选 C：**本地伴生进程 / Native Messaging**。否决：多一个安装与运维面，且手机端可能不在线，最终仍要落到 WebDAV；直接让扩展说合同更短。

### D2 镜像根：用户可选 + 接管前备份

**决策**：首次配置让用户选浏览器文件夹为根（书签栏 / 其他书签 / 任意文件夹）；接管前导出该子树为本地备份，并提供一键回退。

- 备选 A：**固定只在专用「流笺」文件夹内镜像**。否决：用户明确要能拿书签栏/既有文件夹当根，专用夹会让存量书签无法纳入。
- 备选 B：**整个浏览器书签库全量纳入**。否决：首次会把庞杂存量全部涌入流笺，且误删面最大。
- 根映射：若用户选的是书签栏 / 其他书签，写入 `folder.kind = 'toolbar' / 'unfiled'`，与既有 HTML round-trip 语义一致；选普通文件夹则 `kind=''`。
- 备份只存在扩展本地（IndexedDB），不上行，避免污染 WebDAV 与流笺库。

### D3 回退必须是「本地重认领」，不能变成删除风暴

**决策**：回退时先暂停同步，恢复备份树，然后**清空扩展的镜像台账并重新全量认领**；同步恢复后按「远端存在但台账无记录」走新增/匹配，而不是按「台账有、浏览器没有」判定删除。

- 备选 A：回退后照常按台账做 diff。否决：回退把书签删掉会被解释成浏览器侧删除，进而向流笺上传墓碑，误删用户数据。
- 备选 B：回退时直接删远端。否决：回退是浏览器侧操作，不应反噬流笺。

### D4 扩展本地状态：IndexedDB，而不是 chrome.storage.local

**决策**：镜像台账（`flowpageId ↔ browserId`、`rev`、`updatedAt`、`remoteEtag`、上次同步的 `url/title/folderId`、folder 映射、`deviceId`）放 IndexedDB。

- 备选 A：`chrome.storage.local` + `unlimitedStorage`。否决：面向数千条时全量读写成本高、无索引，diff 与按 etag 查找会退化成全表扫描。
- 备选 B：每轮全量重扫浏览器树 + 全量 PROPFIND 远端、不存台账。否决：网络与解析成本随库增长线性放大，且无法区分「本地未变」与「远端未变」。
- 说明：不引入第三方存储库；用原生 IndexedDB 封装即可。

### D5 身份契约：手写移植 + 共享黄金向量

**决策**：把 `UrlUtil.normalizeUrl` 与 `PlatformLink`（`detectPlatform/canonicalize/platformKeyOf`，及短链展开）移植到扩展；两侧各自跑同一份 `contracts/url-key-vectors.json` 断言一致。

- 备选 A：扩展只用 `normalizeUrl`，平台清洗交给手机。否决：手机同步下载只做 `normalizeUrl`，不会展开短链/清洗平台参数；扩展若原样写短链，会与收笺路径产生的条目产生不同 `url_key`，制造重复。且对同一条目两侧身份不一致，LWW 也会错判。
- 备选 B：让 App 在同步下载时也走 `expand/canonicalize`。否决：会改写历史数据 `url_key` 语义，波及既有全库，风险远高于收益。
- 备选 C：抽出一个共享 npm 包给两侧。否决：ArkTS 无法消费 npm 运行时；共享的应是「行为向量」而非代码。
- 短链展开：扩展沿用同一 rcp/HTTP 展开语义（2s 超时、失败按原链接），并把展开结果作为 `url`/`url_key` 基准。

### D6 App 侧收敛：不同 id 同 url_key 的 LWW 合并

**决策**：`upsertFromRemote` 在插入前先按 `url_key` 查本地；命中不同 id 时按 `updatedAt` 选胜者，败者写墓碑（并保留既有冲突记录），而不是撞唯一索引。

- 备选 A：让扩展创建前先 PROPFIND 全库算 `url_key` 去重。否决：成本高且有竞态窗口，仍可能双写。
- 备选 B：放宽 `url_key` 唯一索引。否决：会破坏收笺去重这一核心不变量。
- 墓碑败者：败者若在远端仍有文件，下一轮墓碑上传会删除它，完成双侧收敛。

### D7 浏览器侧字段投影：deviceId 命名空间 + App 保留本地字段

**决策**：扩展上行记录只带 `url/title/folderId/createdAt/updatedAt/rev/deviceId`，`deviceId` 固定为 `ext:<uuid>` 前缀；App 在 `upsertFromRemote` 识别该前缀时，对既有条目保留 `readState/starred/archived/tags/note/excerpt/snapshot*`。

- 备选 A：给 `SyncRecord` 加 schema 字段区分客户端。否决：需要 schema 升版与迁移，收益与 `deviceId` 前缀重叠。
- 备选 B：扩展把拉取到的只读字段原样回传。否决：扩展按需求不承载这些字段，回传等于把语义塞进浏览器存储，且浏览器书签无法承载。
- 效果：下行不丢流笺阅读态，上行不污染流笺标签/摘录。

### D8 文件夹语义：同名兄弟合并 + position 映射

**决策**：浏览器树映射到流笺文件夹时，同一父下同名文件夹合并（复用 HTML 导入的 find-or-create 语义），`index → position`，书签 `dateAdded → createdAt`。下载方向同样合并：流笺里遗留的同父同名文件夹（例如旧版误接管产生的重复「学习」）共享已映射的浏览器文件夹（别名），不再创建第二个浏览器文件夹；其子项通过别名解析父节点。

- 备选 A：对重名文件夹加后缀去重。否决：破坏用户可见树形，且与 HTML 导入语义不一致。
- 备选 B：靠 position 强排序书签。否决：浏览器书签没有稳定的显式 order 字段，`index` 会随拖动变化；书签顺序按 `createdAt` 近似（与导出规则一致）。

### D9 传输语义复用

**决策**：扩展实现与 `WebDavTransport` 等价的请求包装：`If-Match` 条件写、412 留待下轮、429/502/503/504 与网络错误退避（最多 3 次）、`Retry-After > 5s` 快速失败；不额外实现熔断 UI，只在连续限流时暂停本轮。

- 备选 A：裸 `fetch` 最小实现。否决：坚果云等 ~1 req/s 服务商下，首次全量镜像会大面积失败。
- 备选 B：完整移植 Pacer 熔断。否决：扩展是长驻后台、无「一轮同步报告」概念，熔断早停收益有限；重试 + 退避已够用。

### D10 代码落点：仓库内 `extension/` 目录

**决策**：扩展工程放在仓库根 `extension/`，与 `entry/` 平行，不参与 hvigor 构建；黄金向量放 `contracts/url-key-vectors.json`，由 App 的 ohosTest 与扩展测试共同读取。

- 备选 A：独立仓库。否决：身份向量与合同最容易漂移，同仓更易在 CI 里同时跑两侧断言。
- 备选 B：放进 `entry/` 子目录。否决：会被 hvigor 当模块扫描，且语义上不属于 HAP。

### D11 镜像根发现：多信号识别，华为浏览器回退到合成根

**决策**：默认根从 `chrome.bookmarks.getTree()` 推导，信号优先级为：
1. 旧版 Chrome/Edge 固定 id `'1'`（书签栏）与 `'2'`（其他书签）；
2. 两个顶层文件夹的标题命中默认根名称（书签栏/收藏夹栏/Bookmarks bar 等，需成对命中）；
3. 都没有时（华为浏览器 6.11.2.300 实测：合成根下直接是「学习/开发/安全…」用户文件夹，不存在默认文件夹节点），把合成根本身作为「书签栏（全部书签）」候选，用户顶层文件夹只作为自定义选项。

绝不能仅按「根下前两个文件夹」判定默认根——华为浏览器会把用户的前两个文件夹误标为书签栏/其他书签，这正是 2026-12-13 实机备份根为「学习」GUID 的根因。`kind` 由识别结果写入 `mirror` 元数据；保存时若 `kind` 变化则重新接管。

- 备选 A：继续硬编码 `'1'/'2'`。否决：华为浏览器默认根 id 为 GUID，硬编码导致「书签栏」不在列表、`kind` 丢失，并可能把失效占位项当真根。
- 备选 B：只按标题匹配。否决：标题随语言变化；需与 id 信号组合并成对命中，避免把同名的用户文件夹当真根。
- 说明：合成根作为镜像根时，`kind` 记为 `toolbar`，流笺侧根文件夹名用浏览器标题或「书签栏」。

### D12 失效根与失效父节点：源头校验 + 回落镜像根

**决策**：保存/接管前用 `getSubTree(id)` 校验所选根存在、id 匹配且无 `url`；失败则阻止接管并提示重选，不再生成备份。同步中创建/移动遇到「父节点不存在」时，重试到镜像根并计入状态；浏览器位置越界（`Index out of bounds`）视为追加（省略 index）重试；镜像根自身失效必须中断本轮并给出明确错误。

- 备选 A：让错误直接抛出整轮失败。否决：一两条脏远端记录会打挂整轮，且错误文案对用户不可操作。
- 备选 B：静默丢弃该条。否决：不可观测的数据丢失。
- 备份根 id 为 GUID 的现场表明：失效根必须先于备份被拒绝，否则会留下无法恢复的备份。

### D13 设置页任务模型：后台任务 + 状态轮询

**决策**：保存/同步/回退消息只做校验与入队，立即返回；真正的接管、同步、回退作为后台任务执行，设置页通过 `status` 轮询 `syncing/job/lastError/lastSync`。MV3 消息通道在长任务里可能被关闭（实测报错 `A listener indicated an asynchronous response by returning true, but the message channel closed`），因此不能把一轮同步放在消息处理器的 await 里。

- 备选 A：在消息处理器里 `await` 整轮同步。否决：华为浏览器/ArkWeb 下通道提前关闭，页面只看到错误、看不到结果。
- 备选 B：用长连接端口（`chrome.runtime.connect`）。否决：仍需处理 SW 休眠与端口断开，轮询状态更简单可恢复。
- 说明：任务中断不丢数据——台账逐实体写入，下一轮/下一次同步续跑；回退中断可重试（备份保留）。

### D14 品牌与设置页：应用图标 + 三段式设置页

**决策**：扩展图标由 `AppScope/resources/base/media/foreground.png` 派生 16/32/48/128（透明背景），写入 `icons` 与 `action.default_icon`。设置页分「连接 / 镜像根 / 同步与备份」三段：默认根与自定义文件夹选择、连接测试、状态与备份时间、中文化错误、可复制的书签树诊断。仍为纯 HTML/CSS/JS，无第三方依赖。

- 备选 A：保留单列表单。否决：默认根缺失与失效根占位无法解释清楚，用户已实际踩坑。
- 备选 B：引入前端框架。否决：与扩展零依赖、短构建链的约束冲突。

## Risks / Trade-offs

- **身份漂移**（最高风险）→ 黄金向量 + 两侧测试同时跑；向量变更必须双侧同 PR。
- **首次全量镜像触发限流** → 复用退避与批处理；允许分多轮完成，台账记录进度。
- **回退被误读成删除** → D3 的「暂停 + 清台账 + 重认领」；回退后强制人工确认再恢复同步。
- **重名兄弟文件夹合并** → 树形可能与浏览器原样不同；在扩展设置里如实说明，并保留接管备份可回退。
- **收敛丢数据** → 合并前写冲突记录（沿用 App 现成 conflict 表），可追溯败者内容。
- **多浏览器 profile** → 每个 profile 使用独立 `ext:<uuid>` deviceId；同一 profile 重装视为新设备，靠 LWW 收敛。
- **MV3 后台休眠** → 同步由 `alarms` 周期触发 + 书签事件唤醒；事件只置脏，不在事件里跑完整同步。

## Migration Plan

1. **契约先行**：落 `contracts/url-key-vectors.json`，App ohosTest 与扩展测试接入。
2. **App 收敛与投影**：改 `upsertFromRemote`（url_key 冲突合并 + `ext:` 前缀保留本地字段），先上后端兼容层；无扩展时行为不变，可单独回滚。
3. **扩展实现**：台账、同步循环、镜像根接管与回退、设置页（WebDAV 凭据 + 根选择 + 回退）。
4. **灰度**：先内测 profile，验证首次全量、删除传导、回退。
5. **文档收口**：更新 PRD §7.4、`TODO.md`、AGENTS.md 的「无浏览器扩展」事实。

回滚：停用扩展不会破坏流笺；App 侧收敛仅在冲突时触发，可独立回滚。

## Open Questions

- 扩展凭据是否加密存储（如用 WebCrypto 包一层）——不改变合同与任务拆分，可在实现阶段定。
- 扩展是否提供「仅收不下行」的简化开关——属于产品增强，不影响本次镜像契约。
- Chrome Web Store / Edge Add-ons 的审核与隐私声明文案——发布阶段事项。
