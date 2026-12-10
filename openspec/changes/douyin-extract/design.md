# Design

## Context

抖音收笺现状（本机探针实证，2026-12-08）：

```
v.douyin.com/<code> --302--> www.iesdouyin.com/share/video/<id>
                                │ 裸 GET（BROWSER_UA）
                                ▼
              200 SSR 错误壳：<title>「在抖音记录美好生活…- 抖音」口号，
              无 og 元数据，正文标记「抱歉出错了」「请尝试在抖音内观看」，
              _ROUTER_DATA 仅含请求上下文（ua/webId/isSpider/itemId），无作品数据
www.douyin.com/video/<id>  ── 裸 GET ──> byted_acrawler JS 质询（__ac_signature cookie + reload）
爬虫 UA（facebookexternalhit/Twitterbot/Bytespider）──> 302 离开 share 页，无 og 捷径
```

错误壳 200 通过 `isBlockedPage`（特征清单只有微博/小红书），被 `ArticleExtractor` 抽成正文入库——这就是「正文始终是错误文案」的根因。仓库已有两度同型解法：知乎/微博的可见 Web 一键提取（D2/D14），正文补全在阅读层同一个可见 Web 实例内完成，`applyWebExtract` 回填；`samePlatformPage` 已按抖音作品 id 统一双域名（D12）；`WebExtractPlanner` 探针梯子（1.2s 轮询、innerHTML 长度粗触发、40s 时限、内容优先于时限）与 `writeOutcome` 回填路径均为现成件。

ArkWeb 内实际链路（模拟器 spike 实证，2026-12-08）：share 页加载后客户端 JS 跳转 `www.douyin.com/video/<id>`（ArkWeb PC UA 通过 byted JS 质询），页面完整渲染并可播（真实话题、时长、点赞数可见；视频走 MSE blob 播放）；`document.title` 载真实 caption+话题、`og:keywords` 载话题 CSV、`og:description` 载「caption+作者+日期+点赞」摘要；结构化作品数据经页面自身 JS 调 `https://www-hj.douyin.com/aweme/v1/web/aweme/detail/?...&aweme_id=<id>`（页面内完成 a_bogus/msToken 签名）取得，响应可被 documentStart 注入的 XHR/fetch 钩子捕获。

## Goals / Non-Goals

**Goals:**

- 抖音错误壳在一切抓取路径上按失败处理，收笺 fail-open 不变，正文/标题不再被错误文案污染
- 抖音正文补全走可见 Web 一键提取：结构化解析水合后的作品数据，产出标题、caption 正文、视频块（含图集图片块）、话题标签
- 话题标签并入既有 `Bookmark.tags`，参与筛选与同步，不新建标签体系

**Non-Goals:**

- 抖音应用内播放浮层（无官方可嵌入播放器；`player.bilibili.com` 式外链不存在）
- `play_addr` 直连播放（签名时效地址、水印变体，不可持久化）
- 存量垃圾正文的批量清理（经一键提取逐条覆盖；对齐「存量标题不在守卫修复范围」既有口径）
- 微博/小红书话题标签提取（解析缝按平台可扩展，本期只落抖音）
- 标签数量上限、提取标签去重改名等治理（标签页既有改名/合并/删除能力覆盖）

## Decisions

### D1 守卫特征：口号标题 + 错误文案双标记

`BLOCKED_TITLE_MARKERS` 增「在抖音记录美好生活」，`BLOCKED_HTML_MARKERS` 增「请尝试在抖音内观看」。

- 备选：只用「抱歉出错了」——否决，通用感叹会误伤讨论该文案的正常文章；「请尝试在抖音内观看」是抖音错误壳专属文案，误伤面可忽略。
- 备选：只加 HTML 标记——否决，标题标记同时激活两条既有自愈链：`saveUrl` 的拦截页标题还原分支（`FlowRepository.saveUrl` 两处 `isBlockedPage` heal）与 `applyWebExtract` 的墙标题还原分支，存量口号标题在重存/重提取时自动治愈，HTML 标记做不到。

### D2 `applyMetadata` 抖音短路，守卫保留为跨路径防线

`applyMetadata` 对 `PlatformKind.DOUYIN` 直接返回 `FAILED`（对齐微博访客墙短路），不发必败的裸抓取；守卫标记（D1）仍落 `BlockedPage`，保护其余抓取入口（`ReaderPageLoader` 临时页抓取、未来任何 fetch 路径）。

- 备选：只靠守卫让抓取自然失败——否决，每次收抖音都白付一次 65KB 错误壳请求（读超时上限 8s），短路零成本拿到同一结果。
- 备选：不落守卫只短路——否决，`ReaderPageLoader` 等路径绕过 `applyMetadata`，错误壳仍会从旁路污染临时阅读页。

### D3 提取信号主路：documentStart XHR/fetch 钩子捕获页面自身的 detail 响应（spike 修订）

spike 推翻原 `_ROUTER_DATA` 假设：`www.douyin.com/video/<id>` 页无 `_ROUTER_DATA`、`script#RENDER_DATA` 仅含配置/AB 测试，结构化作品数据由页面 JS 调 `www-hj.douyin.com/aweme/v1/web/aweme/detail`（自带 a_bogus/msToken 签名）取得。主路改为：`documentStartScripts` 注入 XHR/fetch 钩子（`common/WebDocument.ets`，与 `documentStartScripts()` 既有公共件同址），仅匹配 detail URL、把 `responseText` 存入 `window.__FP_DY_DETAIL`（注意 `responseType='json'` 时 `responseText` 抛 InvalidStateError，须回退 `JSON.stringify(x.response)`——spike 第四轮实证）；一键提取在可见 Web 内经 `runJavaScriptExt` 执行 `douyinStateScript()` 读该槽（`encodeURIComponent` 过桥，桥接串按 `common/WebBridge.ets` 反转义，`runJavaScriptExt` 返回值是 JSON 转义串）。字段解析走正则取字段（BilibiliMetadata 模式，避开 JSON `as` 断言），产出 `desc`（caption）、话题标签列表、封面、时长、`media_type`、图集图片列表。

真机补遗（2026-12-09，任务 6.1 取证修订）：上述 www 捕获主路只在 PC UA 条件成立（spike 环境=模拟器 ArkWeb）；真机平板（移动 UA）短链跳转后**驻留 iesdouyin share 页、不去 www**，www detail XHR 永不触发。捕获钩子据此补匹配移动版 share 页（douyin_ug）自身的水合接口 `/web/api/v2/aweme/iteminfo/`（图集走 `/web/api/v2/aweme/slidesinfo/`）——命中即入同一 `__FP_DY_DETAIL` 槽（keep-first 与 `"aweme_id"` 载荷门控不变）。水合未经 XHR 时，share 页 SSR 自带的 `_ROUTER_DATA.loaderData[*].videoInfoRes`（与 `aweme_detail` 形状同源，真机取证并转录 fixture）由 `douyinStateScript` 作槽空回落读：捕获槽优先（keep() 要求载荷含 `"aweme_id"`、`responseType='json'` 时回退 `JSON.stringify(x.response)`，防空槽毒化），槽空回落 share 页状态，三通道（www detail XHR / 移动 iteminfo XHR / SSR 状态回落）共用 `DouyinNote` 解析。

- 备选：DOM 抓取（`weiboPostDocument` 模式）——保留为后备信号：`document.title`（真实 caption+话题，spike 实证）、`og:keywords`/`og:description` 均可用；若捕获槽缺失而 DOM 已渲染，解析函数按信号输入解耦换用 DOM 信号；不预先双写。
- 备选（原主路）：`window._ROUTER_DATA` 水合读取——否决，spike 实证 www 页不存在该状态（`RENDER_DATA` 仅配置）。该否决是 www 页范围的；移动 share 页的 `_ROUTER_DATA.loaderData` 由真机补遗并入为回退通道（见上）。
- 备选：签名 API 直调（自行实现 a_bogus/msToken）——否决，签名机制 brittle；页面自身请求已成功，钩子搭车零签名成本。
- 捕获时延：spike 实证 detail 响应 ~3s 内到达（页面加载后），在 40s 时限内余量充足。

### Spike 形状结论（2026-12-08，任务 1 取证）

捕获响应（fixture：`assets/aweme-detail-video.json`，真机取证自模拟器 ArkWeb）：

```
{ "status_code": 0,
  "aweme_detail": {
    "aweme_id": "7715721874362651237",
    "desc": "…caption 原文（含 #话题）",
    "create_time": 1796456490,              // Unix 秒
    "duration": 1856200,                     // 毫秒（÷1e3=1856.2s，与 video 元素一致）
    "media_type": 4,                         // 视频作品（图集 images[] 未见，形状仍开放）
    "text_extra": [ { "hashtag_id": "…", "hashtag_name": "福建莆田", "start": 45, "end": 50, "type": 1 }, … ],
    "author": { "nickname": "采云飘飘", "uid": "…", "sec_uid": "…" },
    "statistics": { "digg_count": 28912, "comment_count": 1930, "collect_count": 7064, "share_count": 2783 },
    "video": { "duration": 1856200, "format": "dash",
               "cover": { "url_list": ["https://p3-pc-sign.douyinpic.com/…"], "width": 720, "height": 720 },
               "bit_rate": [ { "play_addr": { "url_list": ["https://v26-web.douyinvod.com/…"] }, … } ] } } }
```

- 真机（PIN 锁）不可用，取证在模拟器 ArkWeb 完成；真机全链路验收顺延至任务 6.1。
- `media_type: 4` 为视频；图集作品 `images[]` 形状未取证（无样本），解析按防御式处理，形状开放问题保留。
- 分享短链在 ArkWeb 内经 share 页跳 www 页；两页各触发一次 `onPageEnd`，share 页无捕获、www 页 ~3s 捕获——就绪门控天然由 `verdictOnExtract` 轮询承接。（模拟器/PC UA 观测；真机移动 UA 驻留 share 页不去 www，由 D3 真机补遗的 SSR 回退通道承接。）

### D4 就绪门控复用既有探针梯子，结构化判据放在 `gatherArticle` 抖音分支

探针仍是 `body.innerHTML.length` 粗触发；`gatherArticle` 抖音分支在结构化数据未水合/解析不出作品时返回 not-ready，`verdictOnExtract` 继续轮询至 40s 时限。通用 HTML 尺寸守卫（`MAX_WEB_HTML`）对抖音分支旁路（对齐 `bilibiliOpus` 旁路先例）。

- 备选：为抖音新增结构化探针（探针直接判 `videoInfoRes` 存在）——否决，为单一平台改通用梯子；粗触发早开一次 `gatherArticle` 只多一次空转，`verdictOnExtract` 才是真门控，与 xhs/opus 分支同型。

### D5 解析载体：`common/DouyinNote.ets` 纯函数 + taskpool service

解析纯函数落 `common/DouyinNote.ets`（对齐 `XhsNote.ets`/`BilibiliOpus.ets` 家族），taskpool 包装 `DouyinExtractService`（对齐 `XhsExtractService`：4s 超时 + 同步回退），`ArticleDocument` 不跨线程（`ArticleCodec` 语义），输入输出只传字符串/`number[]`。

- 备选：UI 线程解析——否决，违反阅读页性能约束（禁止 UI 线程循环调用抽取器）。
- 备选：复用 `ArticleExtractService` 通道——否决，其入口是整页 HTML 抽取，结构化状态解析是另一种输入形态，混入会耦合两套解析约定。

### D6 视频块：卡片字段齐备，播放沿既有非 B站 契约

视频作品产出 `ArticleBlockType.VIDEO` 块：`videoPlatform='douyin'`、`videoPageUrl=书签地址`、封面、时长、`videoTitle=清洗后 caption`；图集作品按序产出图片块（URL、可得时原生宽高）。渲染与播放零改动：视频卡走既有 `ArticleVideoBlock`，`openVideoBlock` 非 B站 路由 `openExternal` → `snssdk1128://aweme/detail/{id}` 原生优先、https 兜底。

- 备选：卡片点击进内置浏览器播——不拦，留作后续增强（浏览模式本就可达）；本期不改 `openVideoBlock` 分派。
- 备选：`play_addr` 直连播放浮层——否决，签名时效地址不可持久化、水印变体、播放时二次水合属 HeadlessExtractor 反模式。

### D7 标题清洗：caption 去尾部话题串，正文保原文

标题 = caption 清洗（去尾部话题串后若剩余非空才去；caption 全为话题时保全文），按既有 `Limits.titleChars` 截断；正文 = caption 原文（含 `#话题` 文本，`\n` 切段）；话题标签另由结构化列表并入（platform-tags）。

- 备选：caption 全文作标题——否决，列表行被话题串刷屏。
- 备选：仅取首行——否决，抖音 caption 多为单行，首行规则与全文规则等价时多余、不等价时丢内容。

### D8 标签合并：并集去重，幂等，无独立标签类型

提取话题并入 `bookmark.tags`：并集去重（`bookmark.tags ∪ 提取标签`），天然幂等；用户既有标签永不被移除；并入标签与手工标签同类型，经既有标签页/筛选/WebDAV 同步路径透传，不新建存储或「提取标签」前缀。

- 备选：替换式（提取结果覆盖标签集）——否决，丢用户手工标签。
- 备选：独立「平台标签」类型——否决，双标签体系使筛选、计数、同步、标签页 UX 全部复杂化。
- 已声明取舍：用户删除某条提取标签后，下次重复提取会重新并入（「并入」语义的自然结果，与幂等不矛盾）。

### D9 标签透传通道：`WebExtractOutcome` 增 `tags` 字段，单事务写回

`WebExtractOutcome` 增 `tags: string[]`；`writeOutcome` → `applyWebExtract(id, article, title, tags)`，标签合并与快照写入、rev/dirty、`notify()` 同一次仓库写完成。

- 备选：提取后独立调 `setTags`——否决，两次写拆两次 rev/dirty/notify，中间态可被同步/ UI 读到，且失败半写。

### D10 `needsVisibleExtract` 抖音范围：全部抖音域名

知乎/微博同口径：平台域名内所有 URL 返回 true。非作品页（个人主页等）提取如实失败，不因此收窄。

- 备选：仅作品路径（按 aweme id 判定）——否决，路径形态多变（`/video/`、`/share/video/`、`/note/` 等），判定脆弱且收益仅是少一个会失败的入口。

### D11 入口与文案：接既有一键提取骨架，只加分平台分支

`DetailContent.refreshMetadata` 顶部经 `supportsWebExtract()`（`needsVisibleExtract` 已覆盖抖音）自动分流「打开并提取」；`ReaderView.webExtractPlatformName` 增抖音分支；操作行动态 label 内联 `Text`（带参 `@Builder` 传参残留坑，既有约定）；OFF 行早退提示不变。

- 备选：为抖音另起入口组件——否决，与知乎/微博入口重复，违背单入口家族。

### D12 微博移动重定向同帖识别（6.2 真机回归发现，评审批准并入本变更）

真机移动 UA 下 `weibo.com/<uid>/<mid>` 书签经 302 落 `m.weibo.cn/status/<同 token>?jumpfrom=weibocom`，`platformKeyOf` 原微博分支只认数字 status id（`RE_WEIBO_ID_PATH`），token 形态落 `weibo:${path}` fallback 键 → `samePlatformPage` 判不符 → 一键提取按设计走临时阅读页（内容可读但不回填）。模拟器（PC UA，不发生重定向）掩盖了该缺口。修复：`RE_WEIBO_STATUS_TOKEN` 识别 `/(?:detail|status)/<token>` 形态，token 与 PC 形态字符串相等、键入同一 `weibo:mid:` 命名空间（`platformKeyOf` 回填门控 + `platformTokenOf` 保存侧查重双落点）；数字 status id 语义与互不可推导限制不变。

- 备选：只在 `samePlatformPage` 加特判——否决，保存侧查重（`findPlatformDuplicate`）共用 `platformKeyOf`，特判留下门控/查重口径分裂。
- 备选：base62 解码数字 mid 对齐——否决，超范围且脆弱；token 字符串相等已覆盖真机重定向路径。

## Risks / Trade-offs

- [ArkWeb 不水合 share 页] → 双通道互补：PC UA 去 www 页 XHR 捕获成功（spike 取证）、移动 UA 驻留 share 页 `_ROUTER_DATA` SSR 已水合（真机取证，D3 补遗）；残余风险「未来改版断双通道」由 40s 时限 + 如实失败兜底，守卫修复独立成立。
- [detail 捕获形状漂移] → fixture（`assets/aweme-detail-video.json`）设备端套件暴露漂移；解析失败如实提示不写半成品（hilog 14.2 可观测模式沿用）。
- [抖音改版（错误壳文案/结构化字段漂移）] → D1 标记失效时 D2 短路兜底 `applyMetadata`，旁路风险降至临时页；字段漂移经 fixture 设备端套件暴露，失败如实提示不写半成品（hilog 14.2 可观测模式沿用）。
- [话题标签泛滥（广告 caption 20+ 话题）] → 已声明取舍：如实并入并去重；数量上限留待后续按真实数据定夺。
- [www 页 JS 质询多一轮 reload 拉长就绪] → 既有机制承接：`onPageEnd` 重置时限基准、内容优先于时限（`WebExtractPlanner` 注释契约）。
- [标签经同步覆盖对端手工标签] → 并集语义只增不减，LWW 按 `updatedAt` 落地，与既有 tags 同步行为一致，无新增风险面。

## Migration Plan

无数据库迁移、无配置变更，纯增量发布；回滚即回退代码。存量影响两条自愈链随 D1 自动生效（重存/重提取时口号标题还原），存量垃圾正文由用户对对应书签执行一键提取逐条覆盖，不做批量清理。

## Open Questions

- 图集作品 `images[]` 形状未取证（spike 样本为视频，`media_type:4`）——解析按防御式处理（无 `images` 不产图片块）；缺失原生宽高时按图片块既有「先 1.5 占位、解码后重排」降级，不改变任务结构。
