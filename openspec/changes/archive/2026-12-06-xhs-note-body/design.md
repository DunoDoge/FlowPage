# Design

## Context

见 `proposal.md` 的 Why。小红书有两条会写快照的路径：

- 自动抓取：`applyMetadata` → `MetadataService.fetch` → 通用 `ArticleExtractor`。
- 阅读层手动「阅读」：`ReadingShell.gatherArticle` 取可见 Web 的 `document.body.innerHTML` → 通用 `ArticleExtractor` → `applyWebExtract`。

两条路径都丢掉 `<script>` 里的 `noteData`：`ArticleExtractor.removeNoise()` 会删除脚本，所以正文缺失；页面 `og:title` 是 `" - 小红书"` 一类泛化值，`dropDuplicateTitle()` 拿不到真实标题；通用容器再把轮播序号、发布时间、点赞数、「App内打开」等装饰收进快照。可见 Web 还会把 JS 懒加载的推荐卡片/评论 CTA（「打开App查看更多」）带进来，初始 SSR HTML 里没有这些文本。

本设计只解决「从小红书笔记页拿到并保存正确标题/正文」，不改变平台识别、规范化、去重、归类与外跳规则。

## Goals / Non-Goals

**Goals:**

- 小红书笔记的标题取真实笔记标题，不再把标题写进正文。
- 正文只来自 `noteData.desc` 与 `noteData.imageList`，不包含页面 chrome、推荐、热搜、评论。
- `explore/<id>` 也能取到正文：抓取时改走 `discovery/item/<id>`，落库 URL 不变。
- `xhslink` 短链书签也能取到正文：GET 跟随跳转后解析首个 noteData；短链身份无法离线确认时不从可见 Web 回填，避免写错笔记。
- 阅读层现有「浏览器 → 阅读」路径同样只取 `noteData`，不再把推荐 swiper/评论 CTA 写入快照。
- 无 `noteData` 或命中安全页时不写垃圾快照，不覆盖既有标题/正文。
- 解析/正文构建走 taskpool，纯函数辅助可离线覆盖。

**Non-Goals:**

- 不新增小红书「提取正文」按钮或导航改动（`needsVisibleExtract` 不变）。
- 不解析/播放笔记视频流。
- 不批量迁移历史脏快照；重新抓取成功时自然覆盖。
- 不自动把话题写入书签标签（只做正文清洗）。
- 不改动其他平台的通用抓取行为。

## Decisions

### D1. 小红书使用专用 SSR 解析，不再走通用 `ArticleExtractor`

- 选择：`MetadataService.fetch` 与 `ReadingShell.gatherArticle` 检测到 `PlatformKind.XIAOHONGSHU` 时都调用新增的纯解析器 `common/XhsNote.ets`，从 `noteData` 构建 `ArticleDocument`；小红书页面不进入通用正文抽取。
- 备选：继续用通用抽取器，只改 `knownTitle`/`dropDuplicateTitle`。否决——笔记正文在 `<script>` 内，`removeNoise()` 一定会删除；即使补标题去重，也只能得到「标题 + chrome」，拿不到真实正文。
- 备选：在通用抽取器里加小红书特例。否决——通用器服务所有站点，塞平台专有容器/清洗会扩大回归面；独立解析器边界更清楚。

### D2. 解析目标限定为 `"data":{"noteData":{…}}`，用定向字符串/正则提取

- 选择：找到唯一标记 `"data":{"noteData":{`，用平衡花括号扫描取出该对象；在对象内提取 `title`、`desc`、`noteId`、`imageList`。校验 `noteId` 与 URL 中的笔记 id 一致；不一致或无对象即视为「无笔记数据」。JSON 字符串值做 `\n`、`\uXXXX`、`\"`、`\\`、`\/` 反转义。实现方式参考 `BilibiliMetadata` 的定向字段提取，避免 ArkTS 的 `JSON.parse` 动态类型边界。
- 备选：把 `__SETUP_SERVER_STATE__` 整体 `JSON.parse`。否决——状态里含 `undefined` 等 JS 字面量，需先改写；解析后仍是动态对象，ArkTS 严格子集下要引入 `as`/动态访问，违背项目约束。
- 备选：只解析可见 DOM 选择器。否决——裸 HTTP 下没有执行 JS，可见 DOM 可能只是壳；可见 Web 路径也优先使用 HTML 内嵌的 `noteData`，DOM 选择器只作为未来兜底，不进入本次实现。

### D3. 抓取地址用 `discovery/item/<id>?xsec_token=…`，仅抓取时改写

- 选择：新增纯函数构造取正文 URL：从笔记 URL 提取 note id 与 `xsec_token`，固定请求 `https://www.xiaohongshu.com/discovery/item/<id>?xsec_token=<token>`；忽略 `app_platform`、`share_id`、`track_code` 等分享参数。`explore` 路径只改写请求地址，书签 `url` 仍保持规范化后的原路径。
- 实测依据：`explore/<id>` 在移动 UA 下会落到 `/404/sec_`；`discovery/item/<id>` 带 token 返回含 `noteData` 的 200；`app_platform=android` 会失败，token 单独存在可成功。
- 短链例外：`xhslink.com`/`xhslink.cn` 的 HEAD 实测 404，GET 可跟随到 note 页；短链书签没有离线 note id，`MetadataService` 直接用 GET 跟随短链并解析首个 `noteData`。`PlatformLink.xhsPageIdentity` 统一判断「短链候选」与「note id 候选」，避免两处重复推导。
- 备选：把 `canonicalize` 的 `explore` 统一改成 `discovery/item`。否决——会改变落库地址与历史条目的 URL 文本，影响用户可见链接与既有 `url_key` 语义；抓取层改写更小。
- 备选：保留 `app_platform`。否决——Android 分享变体实测失败，而解析 noteData 不依赖 og 的 `app_platform` 变体。
- 备选：先请求原地址，失败再请求 discovery。否决——多一次固定失败请求；目前证据显示 discovery+token 是正文路径。

### D4. 标题只取 `noteData.title`，并修复泛化标题

- 选择：`MetadataService.fetch` 的小红书分支用 `noteData.title` 作为 `result.title`；`og:title`/`<title>` 不参与小红书标题。`applyMetadata` 在标题为空、域名、`小红书`、` - 小红书` 等泛化值时用新标题替换；用户手改标题不覆盖。`noteData.title` 为空时保留现有标题。
- 备选：沿用 `og:title`。否决——实测为空/泛化，且会让真实标题留在正文里。
- 备选：用 `desc` 第一行当标题。否决——部分笔记没有标题或正文首行不是标题，容易产生误判。

### D5. 正文由 `desc` + `imageList` 构成，话题只做保守清洗

- 选择：正文先取 `noteData.desc`，反转义后：整行仅由 `#话题[话题]#` 组成的行剥离；行内 `[话题]#` 替换为空、保留 `#话题`；开头若重复 `noteData.title` 则去掉。随后追加 `imageList` 的图片块：`http://` 升级 `https://`，按 URL 去重，上限 100，封面取第一张。`desc` 为空但图片存在时，快照仍由图片块组成。
- 备选：`desc` 原样保存。否决——话题标记是页面结构噪声，且会让正文首行看起来像标签堆；但只剥离整行/标记，不删除行内语义文本。
- 备选：不保存图片。否决——纯图片笔记（用户样例中的 `1/13`）会变成空正文；图片是笔记内容的一部分。
- 备选：自动把话题写入书签标签。暂不做——`applyMetadata` 目前不负责标签合并，自动写标签是独立的产品决策。

### D6. 失败时不回退通用抽取，既有内容保持不变

- 选择：无 `noteData`、安全页或解析异常时，`MetadataService.fetch` 不写正文快照；已有标题/正文保持原值。`applyMetadata` 按空正文处理（`EMPTY`/`FAILED`），界面显示「正文待补全」。已有脏快照在用户重新抓取成功后被新快照覆盖。
- 备选：失败时回退通用抽取。否决——正是当前「标题 + chrome」垃圾的来源；宁可正文为空，也不写错误内容。
- 备选：自动抓取失败时直接启动可见 Web 提取。暂不做——本次不新增自动启动/一键入口；用户手动进入阅读层「阅读」时按 D9 处理。

### D7. 拦截页识别补充小红书安全页

- 选择：在 `common/BlockedPage.ets` 的 HTML 标记中补充 `xhs_sec_server` 与 `当前内容仅支持在小红书 APP 内查看`；命中后按抓取失败处理，不写标题/描述/正文。`XhsNote` 同时以「无 noteData」作为第二道防线。
- 备选：只在 `XhsNote` 内局部判断。可行，但会漏掉 `MetadataService` 在解析前的通用拦截流程；`BlockedPage` 已是通用守卫，补两个特异性标记成本更低。
- 备选：按 HTTP 状态码判断。否决——安全页返回 200，状态码无法区分。

### D8. 不改数据模型，不做批量迁移

- 选择：不新增表/列/索引；不改同步字段。修复只影响新抓取和用户主动重新抓取。
- 备选：启动时扫描历史小红书快照并重写。否决——需要网络、耗时且可能覆盖用户已有内容；用户重新抓取即可自愈。
- 备选：新增「小红书正文版本」列。否决——解析器版本不需要落库，按 noteData 是否存在即可判断。

### D9. 可见 Web「阅读」路径复用同一解析器，并扩展同一页门控

- 选择：`ReadingShell.gatherArticle` 取到可见 HTML 后，用 `PlatformLink.xhsPageIdentity(bookmarkUrl, liveUrl)` 判断候选；命中时 `await XhsExtractService.extractAsync(html, noteId)`（taskpool，4s 超时 + 同步回退），成功则用 extraction 构建 outcome，失败则 `ready=false`，不回退通用 `ArticleExtractor`。`WebExtractOutcome` 增加 `title` 字段携带 `noteData.title`，`writeOutcome` / `pushTransientReader` 优先用它，使 `applyWebExtract` 的泛化标题修复生效。
- 同一页门控：`samePlatformPage` 加入小红书，按 `platformKeyOf` 的 note id 判同一页；短链书签无法离线确认 note id，MUST NOT 用「任一侧是短链」短路成同一页。短链书签的可见 Web 提取只压临时阅读页，不写回书签，避免把用户随后导航到的另一篇笔记写进书签。自动抓取（MetadataService）仍是短链书签的主写入路径。
- 实测依据：`__SETUP_SERVER_STATE__` / `__INITIAL_STATE__` 脚本位于 `<body>` 内，`document.body.innerHTML` 能取到 noteData；「打开App查看更多」只存在于 JS 懒加载的推荐 swiper/评论组件，正是可见 Web 通用抽取的污染源。
- 备选：在 `gatherArticle` 里用 DOM 选择器读 `.title` / `.author-desc-content`。可行，但作为下一层兜底；当前可见 HTML 内仍带 noteData，复用解析器与自动抓取路径一致。
- 备选：可见 Web 继续走通用 extractor。否决——正是「打开App查看更多 ×9」等懒加载 chrome 的来源。
- 备选：把小红书加进 `needsVisibleExtract` 并新增一键入口。否决——本次不新增按钮/导航，只修已有「浏览器 → 阅读」路径。

### D10. 解析走 taskpool，纯函数辅助保持两条路径一致

- 选择：新增 `XhsExtractService` + `XhsExtractTask`，自动抓取与可见 Web 都走 taskpool（4s 超时 + 同步回退）；`TaskRunner` 抽出与 `ArticleExtractService` 共用的超时/取消逻辑。`canReplaceMetadataTitle` 统一 `applyMetadata` / `applyWebExtract` 的标题覆盖判断；`xhsPageIdentity` 统一短链/note id 候选判断。
- 图片解析：按 `imageList` 顶层对象逐个取 URL，优先 `url,traceId`，其次 `height,width,url`，最后回退对象内首个 `url`；不再依赖单一字段顺序。真实样本存在 `url,width,height` 且无 `traceId` 的图片对象，旧正则会丢图。
- 备选：在 UI 线程直接 `parseXhsNote`。否决——AGENTS.md 性能约束要求阅读/抓取链路走 taskpool；大 SSR 页面会阻塞主线程。
- 备选：只按 `height,width,url` 或 `url,traceId` 提取图片。否决——真实 `imageList` 字段顺序不固定，会重现「多图只剩一张/部分图」。

## Risks / Trade-offs

- [小红书 SSR 结构改版，`noteData` 字段/位置变化] → 解析器按标记定位、校验 noteId；失败时只显示「正文待补全」，不写垃圾。用真实样本 fixture 覆盖。
- [不同链接变体（无 token、Android app_platform、安全页）拿不到正文] → 按设计不写快照；用户仍可打开原文/后续可见 Web 兜底（不在 B 范围）。这比写错误内容更诚实。
- [可见 Web 的 `document.body.innerHTML` 未来可能不含 noteData 脚本] → 当前实测脚本在 body 内；解析失败时不写快照。后续可加 DOM 选择器兜底，不阻塞本次。
- [live URL 带分享参数导致写回被拒] → `samePlatformPage` 对小红书按 note id 判同一页；`writeOutcome` 使用平台身份门控。
- [短链书签可见 Web 无法离线确认 note id] → 不用短链短路 `samePlatformPage`；短链书签的可见 Web 提取只压临时阅读页，自动抓取仍是主写入路径，避免把另一篇笔记写进书签。
- [imageList 字段顺序不固定] → 按顶层对象逐个取 URL，优先 `url,traceId`，其次 `height,width,url`，最后回退对象内首个 `url`；真实样本的 `url,width,height` 无 `traceId` 形态也覆盖。
- [大 SSR 页面阻塞 UI 线程] → `XhsExtractService` taskpool（4s 超时 + 同步回退），与 `ArticleExtractService` 共用 `TaskRunner`。
- [`discovery/item` + token 的可用性依赖小红书服务端策略] → 以真实样本回归测试；若策略变化，解析器失败路径仍安全。
- [图片 CDN 防盗链/Referer 限制] → 复用 `ReaderImageCache` 的 Referer 回落链；图片加载失败只影响单图，不阻断文字正文。
- [泛化标题修复可能覆盖用户刻意设置的「小红书」标题] → 只匹配精确泛化值；其他标题一律保留。
- [话题清洗过度] → 只剥离整行话题，行内话题保留 `#话题` 文本；不删除正文句子。
- [历史脏快照仍存在] → 重新抓取或重新「阅读」成功时覆盖；不做批量迁移。用户可见的旧条目需要一次手动重试。

## Migration Plan

- 无数据库迁移；无同步协议变化。
- 上线顺序：新增纯解析器、`MetadataService` 分支与 `ReadingShell` 可见 Web 分支；非小红书链接完全走原路径。
- 回滚：移除小红书分支、`samePlatformPage` 分支与 `BlockedPage` 新增标记即可；已保存的快照与 URL 不受影响。
- 存量修复：用户对旧小红书书签点「重新抓取」，或在阅读层重新「阅读」；成功解析后替换快照与泛化标题。

## Open Questions

- 若未来 `document.body.innerHTML` 不再包含 noteData 脚本，是否补 DOM 选择器兜底——当前实测在 body 内，失败路径已安全；后续按真实样本决定。
- 是否为小红书补可见 Web 一键提取（无 token / 登录墙场景）——留作后续变更，不阻塞本次。
- 是否把解析出的话题自动写入书签标签——产品决策，暂不做。
- 纯视频笔记是否只保存 `desc` + 封面图——当前按 imageList 存在即追加，视频流不解析；真实样本不足时保持现状。
