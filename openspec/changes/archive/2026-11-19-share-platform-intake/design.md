# Design

## Context

见 proposal.md - Why。实现上需要落地的既有事实：

- 分享收笺走独立 `SharePage`（`main_pages.json` 路由页），落库调用 `FlowRepository.saveUrl`，来源固定 `BookmarkSource.SHARE`；已存在的链接返回 `created=false` 并静默关闭。
- `SharePage.close()` 经 `AppState.shareContext` 调 `UIExtensionContext.terminateSelf()` 销毁扩展收口，全程未向分享面板上报会话结果码；`getSharedData` 失败时仍加载空表单（官方详情页样例为 `session.terminateSelf()` 中止）。
- `AppState.toast()` 只置 `toastText` 由 `Index` 渲染；`SharePage` 是扩展会话内独立 `@Entry`，主应用 toast 不可见，保存失败反馈会静默丢失。
- `Bookmark.create` 存 `url = rawUrl.trim()`、`urlKey = normalizeUrl(rawUrl)`；`normalizeUrl`（`common/UrlUtil.ets`）做补 scheme、host 小写、去 fragment、跟踪参数剔除、query 排序。其跟踪表只精确匹配 `spm`/`from`/`source` 等，**不含 `spm_id_from`/`vd_source`/`share_medium`**。
- `SyncRecord.fromRemote` 用 `normalizeUrl(url)` 重算 `urlKey`，`url_key` 不跨端传输；唯一索引只在本地生效。
- 文件夹 `kind` 是自由字符串（`'' | toolbar | unfiled`），随 `FolderSyncRecord` 同步；HTML 导出只识别 `toolbar`/`unfiled`（`FlowRepository.emitFolder`）。
- `FolderDao.findOrCreate` 按 `(parentId, name)` 复用，同父同名唯一；`setKind` 幂等，kind 不变不写。
- 外跳已有统一形态：`startAbility({ action: 'ohos.want.action.viewData', uri })`（`DetailContent.openOriginal`、`ReadingShell.openSystemBrowser`）。
- 设置页已有 preferences 开关模式（autoSnapshot）。
- 纯文本分享记录由 `ShareAbility` 对 `record.content` 跑 `extractFirstUrl` 提取首个 URL，抖音「文案+短链」式纯文本分享无需新增入口。

## Goals / Non-Goals

**Goals:**

- 平台识别、规范化、短链展开、归类、回跳全部收敛在一处可单测的纯函数模块，UI 与数据层只做接线。
- 不改既有 `normalizeUrl` 语义、不新增表/列、不触碰 WebDAV 协议与 HTML 导入导出契约。
- 归类策略不打扰手工分类：只复用已有平台文件夹，首次创建由用户开关决定。
- 分享详情页会话收口符合 Share Kit 详情页契约：结束会话必经 `UIExtensionContentSession` 上报结果码，失败可感知、可诊断，不触发面板等待超时。

**Non-Goals:**

- 不做平台登录态、不做收藏夹全量/增量采集、不解析平台页面 DOM。
- 不自动派生标签，不改 `bookmark-transfer` 契约。
- 不改变分享面板的多记录限制，不支持批量分享。

## Decisions

### D1 平台规则放在归一化之前，不改全局跟踪参数表

新增 `common/PlatformLink.ets` 纯函数：`detectPlatform(url)`、`canonicalize(url)`、`platformKeyOf(url)`、`folderNameOf(platform)`、`appUriOf(platform, url)`。`saveUrl` 在调用 `normalizeUrl` 之前先过 `canonicalize`，非平台链接原样返回。

- 备选 A：把 `spm_id_from`/`vd_source` 等加进 `UrlUtil.isTrackingParam`。否决：会改变所有站点与历史数据的 `url_key` 语义，旧库条目无法命中，且 `from`/`source` 这类通用参数在很多站点有真实语义。
- 备选 B：只在 `SharePage` 里做规范化。否决：收笺面板、拖入、HTML 导入同样会收到平台链接，规则分散会长期漂移。
- 结论：平台规则按 Host 白名单生效，全局归一化保持不动。

### D2 平台稳定标识兜底查重，不给 Bookmark 加列

`saveUrl` 在 `findByUrlKey` 未命中时，再调用新增的 `BookmarkDao.findByPlatformKey(domain, pathToken)` 做一次兜底：B站按 `/video/{BV...}` 与 `p` 参数、知乎按 `/answer/{id}` 或 `/p/{id}` 构造比较串，只在 `url` 上做参数化 `LIKE` 匹配，命中即按已存在处理。分P不同不合并。

- 备选 A：加 `platform_id` 列并扩展同步记录。否决：P1 收益不匹配成本，且同步 schema 升级会牵动 `SyncStoreTest` 的旧表迁移用例。
- 备选 B：全量重算历史 `url_key`。否决：唯一索引冲突风险、需要迁移窗口，跨版本设备还会各自算出不同 key。
- 备选 C：不兜底，接受旧库重复一次。否决：用户会看到两条同视频，属于肉眼可见的回归。

### D3 短链展开：域名集合 + rcp HEAD 跟随跳转读 effectiveUrl（2026-11-17 修订）

修订原因（模拟器诊断实测）：`@ohos.net.http` 的 `maxRedirects: 0` 收到 3xx 会直接抛 2300047（"The number of redirections reaches the maximum allowed"）而非返回响应——原「HEAD + 不跟随读 `Location`」从未展开过任何 302 短链，用户实测 `v.douyin`/`xhslink` 均以原链落库。修订后：短链域名集合（`b23.tv`、`xhslink.com`、`xhslink.cn`、`v.douyin.com`）用 rcp（RemoteCommunicationKit）`createSession` + `HEAD` + `autoRedirect` 跟随跳转，读 `Response.effectiveUrl` 最终地址（query 完整保留，B站 `p`/`t` 不丢）；HEAD 不下载正文；`connectMs`/`transferMs` 各 2s，失败按原链接收下。JS 跳转型短链（200 + 脚本重定向）不救，按原链接收下。`headNeedsGetFallback` 已随旧机制删除。

- 备选 A（原方案）：HEAD + `maxRedirects: 0` 只读 `Location`，405/501 降级 GET。否决：3xx 即抛 2300047，`Location` 不可读，机制不可用（见修订原因）。
- 备选 B：Web 组件预加载读地址。否决：拉起内核成本高，且与"收一条链接"的轻量语义不符。
- 约束：短链展开只在 `SharePage` 落库前触发一次，不放进 `saveUrl` 的通用路径，避免批量入口 N 次网络请求（与既有"批量不抓元数据"一致）。

### D4 归类只复用，不擅自创建

规则：平台文件夹（按 `kind` 匹配）已存在 → 自动归入；不存在 → 仅当设置项「首次分享时自动创建平台文件夹」开启才创建，默认关闭。同名但 `kind` 为空的普通文件夹可以承接，但不改写其 `kind`。

- 备选 A：无条件自动建「B站/知乎」。否决：会凭空多出目录，稀释用户手工分类。
- 备选 B：每次分享弹文件夹选择。否决：增加一次交互，违背入口"无缝"。
- 备选 C：按平台名 find-or-create 但忽略 kind。否决：会把用户手工建的「B站」误标为平台文件夹，后续无法区分。

### D5 平台文件夹身份用 `folder.kind` 新取值

写入 `platform:bilibili` / `platform:zhihu`。`kind` 已是自由字符串、随同步透传、导出只识别 `toolbar`/`unfiled`，因此平台值天然不进 HTML 标记。

- 备选 A：新增 `platform` 列。否决：加列 + 同步 schema 升级，收益与成本倒挂。
- 备选 B：用文件夹名判断。否决：改名即失效，且无法与手工同名目录区分。

### D6 反向深链：scheme 优先，https 回落

`appUriOf` 产出 `bilibili://video/{bvid}`、`zhihu://answers/{id}`（专栏用 `zhihu://article/{id}`）。`openOriginal` / `openSystemBrowser` 先尝试 scheme，`startAbility` 失败再走既有 `https` want；两次都失败保留现有 toast。小红书候选 `xhsdiscover://item/{noteId}`、抖音候选 `snssdk1128://aweme/detail/{awemeId}`（鸿蒙版实测后定去留，失败回落不变）；公众号文章无原生深链，`appUriOf` 返回空串、调用方直接走 https（空串是既有支持路径，不触发 startAbility）。

- 备选 A：`openLink`（App Linking）。否决：该 API 面向已发布的 https 域名，不管辖平台私有 scheme。
- 备选 B：只改 https 走系统选择器。否决：多数设备会落到浏览器，回到"网页版收藏"的老问题。

### D7 元数据按平台分策：B站走 `view` 接口，知乎不额外抓取，公众号复用 OG，小红书与抖音 fail-open

新建的 B站条目在 `applyMetadata` 前优先调用 `x/web-interface/view?bvid=` 补标题/UP/封面；失败静默回落既有 OG 抓取。知乎沿用分享带入的标题，不做抓取（匿名 403）。公众号文章 `og:title/og:description` 常备，既有 `MetadataService` 直接出标题，不新增抓取器；偶发反爬验证页时按元数据失败回落现状。小红书匿名访问大概率命中登录墙、抖音详情接口需请求签名（X-Bogus 类），两者均不做平台抓取器，元数据失败回落现状（快照 OFF、标题缺失可接受），平台价值在归类与干净链接。

- 备选 A：统一复用 `MetadataService`。否决：B站页面 OG 可用但不稳定，`view` 接口一次给全且更轻。
- 备选 B：知乎也抓。否决：匿名 403，带登录态抓取属于后续采集变更的范围。
- 备选 C：小红书/抖音抓页提取。否决：登录墙与签名风控拦截率高，抓取成功率配不上网络成本与风控风险。

2026-11-18 取证终局（抖音标题）：`douyin.com/video/{id}` 匿名 GET 返回空 body + 72.9KB `_$jsvmprt` 混淆 JS 挑战壳（字节签名引擎，无 `<title>`/og/`ROUTE_DATA` 任何标记）；`iesdouyin.com/share`、`m.douyin.com/share` 同口径——`_ROUTER_DATA` 仅回显 UA、`video_layout:null`，`<title>` 为当日口号。结论：作品标题经任何匿名网页 HTML 不可得，jsvmp 签名对抗维持不进本变更，口号标题为终局行为；内置浏览器中 JS 渲染后的 DOM 提取属 D14 机制的可选延伸，未验证、不作承诺。

### D8 重复反馈扩展 `SaveOutcome`

`SaveOutcome` 增加 `folderName`（未归类为空串），`saveUrl` 在返回已存在条目时填充。`SharePage` 据此提示「已在库中 · 位于 X」或「已在库中 · 未归类」，不再静默关闭。

- 备选 A：抛异常让 UI 处理。否决：会把正常业务结果当错误，破坏既有调用方。
- 备选 B：分享页跳详情。否决：`SharePage` 是独立 Ability，跳转要跨 Ability 传参，收益不抵成本。

### D9 分享详情页会话收口契约（修复 system share result time out）

`ShareAbility` 持有 `UIExtensionContentSession`（`AppState` 存会话引用，替换 `shareContext` 上下文引用），`SharePage` 收口一律走会话结果码：保存成功 `terminateSelfWithResult({ resultCode: ShareAbilityResultCode.CLOSE })`，取消与系统返回上报 `BACK`；`getSharedData` 失败按官方样例 `session.terminateSelf()` 中止，不加载空表单。保存失败反馈页内化（复用「已在库中」同款 hint 位，按钮恢复可点），失败路径补 hilog（错误码 + 消息）。

- 备选 A：保留 `UIExtensionContext.terminateSelf()` 不报结果码。否决：面板收不到分享结果，真机实测出现「system share result time out」。
- 备选 B：保存失败上报 ERROR 让面板提示。否决：详情页已有页内反馈位，双提示冗余；ERROR 语义留给会话级异常。
- 约束：结果码只经会话上报，`SharePage` 不再接触 `UIExtensionContext`；`general.html` 文件分享仍走 `EntryAbility` 既有路径（真机实测 ShareAbility 中转 HTML 预览不出现，勿回流）。

### D10 公众号双形态：身份参数白名单，不承诺跨形态查重

`mp.weixin.qq.com` 有两形态：`/s/<token>`（永久短链，剥光 query）与 `/s?__biz=…&mid=…&idx=…&sn=…`（长链，保留身份四参 `__biz/mid/idx/sn`，剥 `scene/sessionid/clicktime/subscene/enterid` 等会话与跟踪参数）。两形态互不可离线推导：token 与 `sn` 无映射关系，`findByPlatformKey` 的 LIKE 兜底只在同形态内生效（短链按 token、长链按 `sn`）。

- 备选 A：抓文章页读规范链接把长链归一成短链。否决：多一次网络请求且引入验证页风险，收益只有跨形态去重。
- 备选 B：长链也剥光参数。否决：身份四参是长链的内容定位，剥掉后 URL 不可用。

### D11 小红书双路径由平台键统一，不归一成单一路径

同一笔记存在 `/explore/{id}` 与 `/discovery/item/{id}` 两个可访问路径。`canonicalize` 只剥 query 不改路径；`platformKeyOf` 对两路径统一产出 `xiaohongshu:note:{id}`，`findByPlatformKey` 按笔记 id 兜底，跨路径重复由平台键吸收。

- 备选 A：规范化时把 `/discovery/item/` 重写成 `/explore/`。否决：两路径都是平台正式入口，重写引入平台改版脆弱点，收益与平台键重叠。

### D12 抖音双域名/双路径由平台键统一

同一作品存在 `douyin.com/video/{id}`、`douyin.com/note/{id}` 与 `iesdouyin.com/share/video/{id}` 等入口。`canonicalize` 只剥 query，不改 host 与路径；`platformKeyOf` 统一产出 `douyin:aweme:{id}`，`findByPlatformKey` 按作品 id 兜底。短链 `v.douyin.com/{code}` 的 code 与作品 id 无映射：展开成功落长链形态参与 id 判重；未展开按短链文本判重，与长链之间不跨形态查重（同公众号 D10 口径）。

- 备选 A：把 `iesdouyin.com` 重写成 `douyin.com`。否决：两个域名都是平台正式入口，重写引入改版脆弱点，收益与平台键重叠。

### D13 抓取 UA 按平台分策：知乎诚实 UA，其余真浏览器 UA（2026-11-17）

`MetadataService.userAgentFor()` 按平台选 UA：知乎 → `HttpHeaders.CLIENT_UA`（诚实自称客户端，即修复轮前的原 UA），其余 → `BROWSER_UA`（真移动 Chrome）。证据是两轮真机 A/B：诚实 UA 下知乎 200 + 标题正常（第一轮，512KB 窗）；换成裸移动 Chrome 后知乎 fetch 级 FAILED（无 client hints/cookie 的浏览器 UA 是知乎 WAF 的机器人特征，诚实客户端反而放行）。fetch/checkLink 同时补 `Accept-Language: zh-CN,zh;q=0.9`。宿主与模拟器对知乎均为 IP 级 403，本地不可验证，收敛依赖真机重验。

- 备选 A：知乎用桌面 Chrome UA（赌 SEO SSR 全量正文）。否决：同样是无 client hints 的「裸装浏览器」，被拦风险与移动 Chrome 同源，且无真机证据。
- 备选 B：全部平台回退诚实 UA。否决：公众号/小红书已在本轮真机验证 BROWSER_UA 可用，不动已验证路径。

2026-11-18 深挖补充：知乎页面边缘对宿主/模拟器为 IP 级 403（全 UA），`web.archive.org`/`archive.ph` 自本机不可达，真实页面结构无法离线取证；API 边缘 `www.zhihu.com/api/v4/articles/{id}` 可达但拒绝未签名请求（403，`code:10003`「请求参数异常」，需 x-zse-96 签名——arms race，维持 D7 否决口径）。**v3 复验（诚实 UA）在用户真机仍为 fetch 级「抓取失败」**——UA 分策不足以恢复知乎抓取，第一轮 200 与本轮 FAILED 之间无法归因到单一变量（IP 信誉衰减/WAF 收紧/v3 新增 Accept-Language 头均有可能）。抓取层手段用尽：先补可观测性拿 responseCode（tasks 14.2），再按 tasks 14.4 分叉；知乎正文主路径转 D14。v4（2026-11-18，含 14.2 可观测性构建）真机直抓仍 fetch 级「抓取失败」（responseCode 未取）；对比轮 1 成功与 v3/v4 失败的知乎 fetch 线上形状，唯一差异为 v3 新增的 Accept-Language 头——已按 14.4 预案实施去 Accept-Language 复刻第一轮形状的最后一轮 A/B（v5：仅知乎 fetch/checkLink 去头，其余平台头集不变）。**v5 真机复验收尾（2026-11-18 20:56，用户 hilog）：复刻第一轮形状仍 `metadata fetch rejected code=403`——请求头变量全部排除（诚实 UA 与去 Accept-Language 均已 A/B），403 与请求形状无关，拦截在 IP/WAF 层面（轮 1 的 200 系 IP 信誉/WAF 时窗），知乎直抓终局不可达；D14 回填为正文唯一路径，fetchBytes 4MB 备选不启动（无「200 但截断」证据），知乎去 Accept-Language 形状保留为代码常量（历史唯一成功形状，复验无害）。**

2026-11-18 深挖根因终局（23:30 模拟器当场取证，修正「IP/WAF 层面」表述）：403 的响应体不是拦截页，是知乎边缘（腾讯 EdgeOne，响应头 `eo-*`/`x-secng-response`）对裸 HTTP 客户端下发的 **JS 质询壳**——650 字节：`<meta id="zh-zse-ck">` 质询 token + `static.zhihu.com/zse-ck/v4/*.js` 解题脚本 + `Set-Cookie: _xsrf`，真浏览器执行 JS 解题后放行，裸 HTTP 客户端永远只拿到壳（无正文无 OG）。决定性对比：同一台模拟器（用户测试环境 127.0.0.1:37565）同一时刻，`@ohos.net.http` fetch 收质询壳 403，ArkWeb 完整渲染文章 DOM（标题/作者/正文块全在）——拦截按**客户端辨别**（能否执行 JS），非 IP 封禁（同 IP 浏览器可过）、非请求头（质询在 JS 层，任何头组合都过不了，v3/v5 全部 A/B 失败是必然）。轮 1 的 200 系质询覆盖时窗：11-17 起宿主机侧已全量质询（当日旧取证文件全部是 650B 壳），用户环境在轮 1 之后被覆盖。当晚当场对该文（p/2103075665159386819）全链路验证 D14 成功：打开原文（应用内浏览器）→ ArkWeb 渲染 → 「阅读」提取 → `applyWebExtract` 回填 → 详情栏「正文」直接可读（快照落盘）。

### D14 知乎正文主路径：浏览模式「阅读」DOM 提取回填快照，不对抗 WAF

知乎抓取层已证不可达（D13 补充：v3 诚实 UA 真机仍 fetch 级失败，签名对抗维持否决），与其在抓取层继续对抗，不如复用设备侧已有的完整浏览器栈：内置浏览器（ArkWeb，JS/cookie/真实 TLS 栈）在用户设备上加载知乎页面的成功率远高于裸 HTTP 抓取，而阅读层「阅读」已有从实时 DOM 提取正文的机制（`runJavaScriptExt('document.body.innerHTML')` → `ArticleExtractor`）。将该机制从「临时页不落库」扩展为「书签 URL 提取成功即回填快照、`snapshotStatus=DONE`，标题沿用 applyMetadata 同款规则（空/域名回退才覆盖）」，知乎正文在不对抗风控的前提下于设备侧闭环；公众号/小红书偶发风控页同样受益。对知乎这是主路径，对其余平台是偶发风控时的通用兜底。

- 备选 A：知乎专用抓取器（签名 API 或页面结构解析）。否决：API 需 x-zse-96 签名（arms race）；页面边缘 IP 级 403 无法本地验证，结构盲改风险高。
- 备选 B：fetchBytes 4MB 或超时放宽。搁置：当前失败在 fetch 层非提取层，无 200 响应可截断；仅当 14.2 可观测性给出「200 但截断」证据时再议。
- 约束：回填走 Repository 既有 notify/dirty 路径写快照与状态；浏览模式对临时链接页仍不落库（既有行为不变）；实施前由 C6 确认用户设备浏览模式可加载知乎且「阅读」能出正文。

2026-11-18 实施与真机闭环（14.3）：`FlowRepository.applyWebExtract`（快照写回/标题规则/`ArticleSignature.differs` 清阅读位置/rev/dirty/notify，`snapshotStatus=OFF` 行与空 blocks 跳过）+ `ReadingShell.extractFromWeb` 书签 URL 原位切阅读态（live URL 与书签 URL 一致才回填，否则维持临时页路径）；用户真机闭环验证通过——浏览模式「阅读」进阅读态、重开书签带正文快照。D14 作为知乎正文主路径已在用户设备闭环。

### D15 知乎正文补全入口路由：重试入口直达浏览器提取，不再走注定失败的裸 HTTP

D13 补充终局与 D14 实施后遗留的入口断层：知乎边缘对裸 HTTP 下发 JS 质询（任何头组合不可过），而详情栏正文空态「重试抓取」与操作行「重新抓取」（均走 `refreshMetadata` → `MetadataService.fetch` 裸 HTTP）对知乎书签结构上必然失败，失败文案「抓取失败，请检查网络后重试」还误导（网络正常）；D14 有机制但没接到用户自然会按的入口上。决策：知乎书签（`detectPlatform(url) === PlatformKind.ZHIHU`，现有纯函数）的正文补全入口统一改路由到 D14 路径——直达应用内浏览器（BROWSER 模式 + `transient=false` + 带 `bookmarkId` 的种子），用户点「阅读」后 `applyWebExtract` 回填；知乎空态引导文案如实化（「知乎需经浏览器提取正文」方向，属已实现功能的空状态引导，ui-copy 允许）。非知乎平台保持现状：裸 HTTP 重试对普通站点/公众号/B站仍可能成功，失败 toast 原文案保留，行为零变化。

- 备选否决：浏览器渲染完成后自动提取（免「阅读」点击）——质询 JS 解题 + reload 的完成时序与提取稳健性耦合，先保持手动「阅读」（已当场验证的路径），自动提取留待后续反馈再议。（2026-11-19 更新：用户反馈驱动该备选转正为 D16，就绪探测状态机解决时序耦合，手动「阅读」路径保留为回落。）
- 涉及面只限详情/阅读层入口分流与文案（`DetailContent`、`ReaderView` 宿主回调），不改 Repository 与抓取层；spec delta 不动（正文获取维持 design 层边界，与 D7/D14 一致）。

已实施并验证（2026-11-18）：`DetailContent.refreshMetadata` 顶部知乎分流（`openInAppBrowser`，覆盖详情栏 ReaderView onRetry 与操作行两入口）+ `ReadingShell.retryCurrent` 书签态分流（`switchToBrowser`）；`ReaderView` 知乎空态引导行 + CTA「去浏览器提取」，操作行知乎 label「浏览器提取」；操作行动态 label 直接内联 `Text`（经带参 `ActionLabel` 传参会跨选中残留旧值）。模拟器全链路闭环（知乎 CTA/操作行 → 浏览器 → 「阅读」→ 回填 → 详情栏正文可读；非知乎「重新抓取」裸抓写回实证），设备端 274/274、codelinter 基线不变。

### D16 知乎正文一键无头提取：隐藏渲染 + 就绪探测，D15 否决备选转正（2026-11-19）

用户反馈驱动：希望一键直接抓取，不必打开浏览器再点「阅读」跳阅读页。D15 搁置的「质询解题 + reload 完成时序耦合」由就绪探测状态机正面解决；载体仍是 ArkWeb（质询要求真实 JS 执行，绕不开 Web 组件），D15 手动路径保留为回落。

- **D16.1 无头载体**：新增 `HeadlessExtractor` 条件挂载 `Index` 根 Stack；Web 全窗尺寸（与可见浏览器同宽高——知乎按视口切桌面/移动 DOM，保持与已验证路径一致的 DOM 形态）+ `opacity(0.01)` + `hitTestBehavior(None)` + `enabled(false)` 逐层 gate（透明层吞点教训同抽屉/面板）；禁 `Visibility.None`（可能不建渲染面不执行 JS）；完成后卸载条件分支释放 ArkWeb 实例（`webMounted` 守卫）。备选否决：复用 ReadingShell 的 Web（`bindContentCover` 关闭时内容不挂载）；常驻隐藏 Web（无动效诉求，与 InboxSheet 常驻理由不同，白付内存）；1×1 微型视口（省渲染但切换响应式断点令 DOM 形态脱离已验证路径）。
- **D16.2 就绪探测状态机**：质询多轮 reload 令 `onPageEnd` 重复触发，不能当完成信号（D15 搁置的核心）。两级探测：① 轮询（1.2s）`runJavaScriptExt` 只取 `document.body.innerHTML.length`（回传小字符串，主线程零解析压力），< `MIN_HTML` 2KB 未就绪（质询壳 ~650B、真页面 ≫100KB）；② 达阈值取整页 HTML → `decodeWebHtml` → 空值/`MAX_WEB_HTML` 1.5MB 上限校验 → `ArticleExtractService.extractAsync`（taskpool，性能约束）→ blocks>0 且 `isSameUrl(bookmark.url, liveUrl)`（镜像 D14 门控，登录墙/风控重定向不算就绪）→ `applyWebExtract` 回填；否则回轮询。总时限 20s 超时走失败路径；世代计数防重入（新提取请求递增世代，旧轮询回调按世代自弃，守卫 `setTimeout` 链同 D14/inbox 模式）。就绪/超时/世代判定抽纯函数 `HeadlessExtractPlanner`（仿 `WebDavRetryPlanner` 模式），设备端套件离线覆盖。备选否决：`onPageEnd` + 固定延时（reload 次数与耗时不可枚举）；每轮探测直接全量提取（每秒一次 taskpool 提取 + 整页字符串跨线，成本倒挂）；信任 `onProgressChange=100`（不含质询解题后的二次渲染）。
- **D16.3 状态与入口**：`AppState` 新增提取态（bookmarkId / running / 世代），DetailContent CTA 与操作行写状态启动、`HeadlessExtractor` 消费执行，单写者。入口改造：`ReaderView` 知乎空态 CTA「去浏览器提取」→「提取正文」（沿用既有 loading 态模式）；操作行内联 Text「浏览器提取」→「提取正文」（保持内联 Text 约定）；`DetailContent.refreshMetadata` 知乎分流改为启动无头提取。`snapshotStatus=OFF` 行不启动、如实提示（`applyWebExtract` 本就跳过 OFF，等 20s 再失败徒耗用户时间）。成功不加 toast——正文在当前界面出现即反馈；失败 toast「没翻出正文，可点「打开原文」手动提取」。「打开原文」（`openInAppBrowser`）操作项与阅读层 `retryCurrent` 分流保留，即 D15 手动回落口。备选否决：失败自动 `openInAppBrowser`（自动开层属惊扰交互）；失败后 CTA 切换为「去浏览器提取」（状态化 label 复杂化，「打开原文」已在操作行可达）。
- **D16.4 范围闸门**：仅 `detectPlatform(url) === PlatformKind.ZHIHU` 暴露（D15 同口径）；`HeadlessExtractor` 与 Planner 不感知平台，后续泛化只改入口策略，架构无负债。备选否决：全平台暴露「网页提取」（公众号/B站/博客裸抓已通，多一条并行路径徒增入口噪音与文案负担）。
- **D16.5 复用与不动项**：`documentStartScripts()` 与 `MAX_WEB_HTML` 从 ReadingShell 移至公共模块（ReadingShell 改引用，零行为变化）；`decodeWebHtml`、`ArticleExtractService.extractAsync`、`applyWebExtract` 原样复用；`ReadingShell.extractFromWeb`（手动路径）不动。
- **D16.6 探针门槛先行**：ArkWeb 在 opacity(0.01)/被遮挡条件下的渲染与 JS 执行行为无项目内先例（安全组件 opacity 暗坑警示「不可见」语义有坑），任务 16.1 模拟器探针实测（onPageEnd 触发 / innerHTML 长度可取 / 质询可过 + 「挂载→就绪」时序采集），结论回填本节；不可行即记录证据止损，入口维持 D15 现状。

## Risks / Trade-offs

- [平台 App 不声明私有 scheme] → `startAbility` 失败即回落 https，用户仍可打开；若实测全部不支持，则把 scheme 尝试降级为设置项或直接删除（不影响本变更其余部分）。
- [短链服务不接受 HEAD] → rcp 跟随跳转下落地边缘对 HEAD 返回 405/403 也带 `effectiveUrl`，仍能展开；`xhslink`、`v.douyin` 若返回 200 + JS 跳转则不救，按原链接收下（浏览器可正常打开）。
- [兜底查重的 `LIKE` 扫描] → `domain` 有索引，库规模在本应用量级下可接受；查询必须参数化，禁止拼接用户输入。
- [旧库既有 B站链接仍是带参数形态] → 首次重复分享时命中兜底，不新增条目；不做数据回写，避免额外写放大与同步流量。
- [平台规则随平台改版失效] → 规则集中在 `PlatformLink` 一处，失效时只影响识别与规范化，不阻断收笺。
- [「system share result time out」离线无法复现] → 修复按官方详情页契约对齐，真机回归确认；仍复现时以失败路径 hilog 的错误码为证据回填本节。
- [用户删掉平台文件夹] → 关闭开关时不会自动重建，符合"不擅自创建"；开启时会重建，需在设置项文案说明。
- [公众号偶发反爬验证页] → 元数据失败回落现状，标题缺失不阻断收笺；落库与归类只依赖 URL 规则，不受影响。
- [公众号短/长跨形态重复] → 已声明限制（D10），用户跨形态重复分享会得到两条；如仍在意，可由后续「采集」类变更统一。
- [小红书登录墙] → 元数据与快照大概率失败，fail-open；平台价值收敛为识别、归类、干净链接与回跳。
- [抖音风控] → 无匿名元数据端点，签名对抗不进本变更；元数据 fail-open 同小红书。2026-11-18 取证终局：匿名网页 HTML（桌面/share/m 三口径）均无作品标题数据（jsvmp 挑战壳/`ROUTE_DATA` 空载），口号标题为终局行为。
- [知乎抓取层不可达] → 根因终局：知乎边缘（腾讯 EdgeOne）对裸 HTTP 下发 JS 质询（403 + 650B `zh-zse-ck` 壳，真浏览器执行解题 JS 放行；同设备对比 ArkWeb 完整渲染、`@ohos.net.http` 只收壳）——客户端辨别，非 IP/非请求头，抓取层不再追加对抗手段，正文主路径 D14 设备侧回填（已当场全链路验证）。
- [知乎重试入口改路由] → 分流判定依赖 `detectPlatform`，知乎规则失效时退回裸 HTTP 重试（失败如旧，不算回归）；若知乎日后对 ArkWeb 也下质询（浏览器不可渲染），入口退化为「打开网页看原文」仍有阅读价值。
- [ArkWeb 不可见面渲染行为未证实（D16）] → opacity(0.01)/遮挡下是否执行 JS 无项目先例；探针任务（16.1）先行实测，不可行即记录证据止损、入口维持 D15 现状。
- [无头时序比人手点「阅读」脆弱（D16）] → 人眼等到页面「看起来」加载完，轮询靠长度 + 提取结果双信号兜底，失败路径命中率可能略高于手动；20s 时限对慢网络偏紧，失败回落手动路径保底，常量按真机数据调优。

## Migration Plan

无表结构与数据迁移。`folder.kind` 新取值仅新增写入；旧版本读到平台值会当普通文件夹处理（展示、导出、同步均不报错）。回滚只需回退代码，库中残留的平台 `kind` 无副作用。

## Open Questions

- 已收口（2026-11-17 设备端探针 `aa start -U` + 任务栈核对，设备为装有官方鸿蒙版知乎/小红书的模拟器）：`zhihu://answers/{id}`、`zhihu://article/{id}` 由官方 `com.zhihu.hmos` 承接；`bilibili://video/{bvid}` 由已装第三方客户端 `yylx.danmaku.bili` 承接（官方 B站 App 未装于本设备，其承接待真机补充）。结论：保留 scheme 优先路径。
- 是否需要为分P条目在标题后追加定位后缀（当前只靠 `p` 参数区分）。
- 契约对齐后「system share result time out」是否完全消失，待真机链路回归收口。
- D16 无头提取的轮询间隔/阈值/时限是否需按探针与真机数据分档调优（首值 1.2s / 2KB / 20s）；是否后续把「网页提取」泛化为 FAILED/EMPTY 快照的通用补全入口（架构已就绪，属政策决策）。
- 已收口（2026-11-17 设备端探针）：`xhsdiscover://item/{noteId}` 由官方鸿蒙版小红书 `com.xingin.xhs_hos` 承接，保留该路径。
- 公众号长链身份参数白名单是否需要包含 `chksm`（实测多数文章剥离后仍可打开；若存在必须校验的文章则补入白名单）。
- 已收口（2026-11-17 设备端探针）：本设备可装的为 PC/2in1 版抖音 `com.ss.ohpc.ugc.aweme`（Electron 壳，skills 仅声明 `link` scheme、不声明 `snssdk1128`）——`snssdk1128://aweme/detail/{awemeId}` 无承接方（AMS 无匹配），无承接时回落 https 路径成立（探针 + `OpenExternal` 回落链代码核对）；手机版抖音对 `snssdk1128` 的承接待手机真机观察，路径保留（回落无感）。