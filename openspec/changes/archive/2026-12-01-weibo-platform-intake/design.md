# Design

## Context

平台收笺的规则集中在 `entry/src/main/ets/common/PlatformLink.ets`：`detectPlatform`、`canonicalize`、`platformKeyOf`、`platformTokenOf`、`folderNameOf`、`platformKindTag`/`platformOfKindTag`、`appUriOf` 七个纯函数，调用方只有 `FlowRepository.saveUrl`（规范化 + 两次查重 + 归类）、`pages/SharePage.ets`（短链展开后收下）与 `common/OpenExternal.ets`（原生优先、https 回落）。短链展开由 `core/service/PlatformLinkResolver` 用 rcp 跟随跳转完成，判定入口是同一个 `isShortLink`。

因此微博接入不需要新增管道，只需要在每个纯函数里补一个分支，并同步规格与测试。基线取 1.3.0 已提交的五平台实现（`PlatformKind` 取值 0–5）。

## Goals / Non-Goals

**Goals:**

- 微博五类链接形态（PC 详情、移动详情、头条文章、视频、`t.cn` 短链）都得到与既有平台一致的识别、规范化、归类、去重与回跳行为。
- 新规则对非微博链接零影响：未命中即返回 `PlatformKind.NONE`，不改写、不归类。
- `t.cn` 展开到非微博时不得产生错误归类。

**Non-Goals:**

- 不实现微博 mid 与数字 status id 的离线互转。
- 不新增微博专用元数据/正文抓取，不引入访客 cookie 流程。
- 不覆盖超话、话题、用户主页等非单条内容实体；它们按普通链接收下。

## Decisions

### D1. 微博作为 `PlatformKind` 的第 6 个枚举值，复用现有七函数

- 选择：`PlatformKind.WEIBO = 6`，在既有 `detectPlatform` / `canonicalize` / `platformKeyOf` / `platformTokenOf` / `folderNameOf` / `platformKindTag` / `appUriOf` 中加分支；`kind` 取 `platform:weibo`，文件夹名「微博」。
- 备选：新建独立的微博规则模块与调用点。否决——会复制归类、去重、外跳三条链路，且与「平台规则只在一个纯函数文件」的既有约束冲突（AGENTS.md 平台链接收笺条）。
- 备选：把微博塞进现有某个平台分支。否决——`kind`、文件夹名、身份键都不同，混合分支会让去重语义变得不可读。

### D2. `t.cn` 只进 `isShortLink`，不进 `WEIBO_HOSTS`

- 选择：`SHORT_LINK_HOSTS` 追加 `t.cn`；`WEIBO_HOSTS` 不含 `t.cn`。展开成功后按最终 Host 判定平台；展开失败按普通链接收下。
- 备选：把 `t.cn` 直接归为微博。否决——`t.cn` 是新浪通用短链，新浪新闻、博客、活动页也用同一服务，直接归微博会把非微博内容错误归入「微博」文件夹，且这类内容与用户的微博收藏语义无关。
- 备选：不展开 `t.cn`。否决——微博分享面板大量产出 `t.cn`，不展开则既无法归类，也无法与长链去重，用户反馈的核心场景落空。

### D3. 微博身份键按形态各自生成，不做 mid↔id 互转

- 选择：PC 形态 `weibo.com/<uid>/<mid>` 用 mid 作平台键（`weibo:mid:<mid>`），移动形态 `m.weibo.cn/detail|status/<id>`、`weibo.cn/status/<id>` 用数字 id（`weibo:status:<id>`）；`platformTokenOf` 返回同一段标识供 DAO `LIKE` 兜底。头条文章用 `id`，视频用 `fid`，不再是微博正文身份。
- 备选：实现公开的 mid↔数字 id 分段 base62 互转，让两种形态统一成一个键。否决——互转算法没有官方离线契约，仓库内也无可复核的测试向量；一旦映射错误，会把两条不同微博判成同一条（用户可见的数据丢失方向），比多一条重复更严重。当前先按公众号短/长链、抖音短链的既有先例，在规格中声明「跨形态不承诺」，把互转留作独立变更。
- 备选：直接用整条规范化 URL 作键。否决——同一条微博的 PC/移动 Host 不同，仍不能跨形态去重，且旧库兜底查重的 `LIKE` token 会退化为无意义片段。

### D4. 规范化按形态白名单：默认剥光 query，仅头条文章与视频保留身份参数

- 选择：微博默认丢弃全部 query；`ttarticle/p/show` 保留 `id`；`tv/show` 与 `video.weibo.com/show` 保留 `fid`；`weibo.com/detail/<id>`、`m.weibo.cn/detail|status/<id>`、`weibo.com/<uid>/<mid>` 三类正文形态与 `weibo.cn` 旧站形态全部丢 query。
- 备选：全部保留 query 或按通用跟踪参数表过滤。否决——微博分享参数（`from`、`wvr`、`mod`、`type`、`share_from`、`band_rank` 等）随客户端版本增生，维护黑名单必然漏；白名单只保留两种确定有身份语义的参数，语义稳定。
- 备选：ttarticle 与视频也全剥。否决——这两类的身份不在 path（`/ttarticle/p/show`、`/show` 是固定路径），剥掉 `id`/`fid` 后地址不可达。

### D5. 不做微博专用抓取器；裸 HTTP 抓取对微博整体让位给设备侧提取

- 选择：不新增 `WeiboMetadata`。微博链接在 `applyMetadata` 中直接跳过 `MetadataService.fetch`（访客墙下抓取只会污染数据），正文补全走 D10 的设备侧一键无头提取；收笺不再触发微博的裸 HTTP 抓取。
- 备选：先请求访客 cookie 再调 `m.weibo.cn/api/statuses/show` 获取标题/正文。否决——至少三次请求、依赖未文档化的访客 cookie 接口与 `Referer`/`XSRF` 细节，长期脆弱；微博正文短，收益不足以承担抓取层的持续维护。与知乎「抓取层不再追投、改走设备侧提取」的结论同向。
- 备选：复用 `BilibiliMetadata` 模式写一个专用解析器抓 OG。否决——微博未登录页返回的是访客系统页，OG 为空；专用解析器只会新增失败路径。
- 备选：保留通用抓取、仅靠标题黑名单过滤。否决——仍会把访客墙正文写入快照，且每次抓取固定消耗 8s 超时；直接跳过更诚实。

### D6. 原生回跳用 `sinaweibo://detail?mblogid=<标识>`，真机验证作为启用门禁

- 选择：`appUriOf` 对微博返回 `sinaweibo://detail?mblogid=<mid 或数字 id>`；`OpenExternal` 的失败回落链路不变，scheme 不被接受时自动走 https。
- 备选：`sinaweibo://status/<id>` 等旧式路径。否决——没有官方稳定文档，只能靠真机试；选 `detail?mblogid=` 是因为它是微博客户端外部唤起详情页的常见形态，且参数可直接承载两种形态的标识。
- 备选：不接 scheme，直接 https。暂不作为首选，但若真机验证失败则退回此形态，规格的回跳需求仍由 https 满足，不影响其他需求。

### D7. 批量粘贴与拖入路径不展开、不归类，行为与既有平台一致

- 选择：只有 `SharePage` 走 `PlatformLinkResolver.expand`；`saveUrls` 不做网络请求，`t.cn` 在批量路径按原链接收下且不归类。
- 备选：批量路径也逐个展开。否决——N 条链接 = N 次网络请求，违背「批量路径不做元数据抓取」的既有决策（AGENTS.md link-intake 条），且 2s 超时叠加会让批量收笺明显变慢。

### D9. 登录/访客拦截页不得被当作抓取成功

- 选择：新增纯函数 `common/BlockedPage.ets` 的 `isBlockedPage(title, html)`，命中 `Sina Visitor System`、`访问验证`、`安全验证` 或 `passport.weibo.com/visitor`、`visitor/genvisitor` 即判定拦截页；`MetadataService.fetch` 在解析标题后立即返回 `success=false`，不写标题、不做正文抽取。守卫通用，不限微博。
- 备选：只在微博分支做标题替换。否决——任何平台的登录墙都可能以 200 返回（公众号、小红书也会），通用守卫成本更低、覆盖面更大。
- 备选：按 HTTP 状态码/重定向判定。否决——访客系统返回的就是 200，状态码无法区分。
- 存量标题：不做批量迁移（用户决定）；`applyWebExtract` 在用户重新提取成功时把命中的拦截页标题重置为域名，`saveUrl` 对分享入口传入的拦截页标题存空——两者只作用于当次写入，不改写未被操作的行。

### D10. 微博正文改走设备侧一键无头提取（复用知乎 D16 机制）

- 选择：`DetailContent`、`ReaderView`、`ReadingShell` 的「知乎专用」判定改为 `supportsHeadlessExtract()`（知乎或微博共用），详情栏 CTA 与操作行 label 用「提取正文」，沉浸阅读层保留「去浏览器提取」并经 `switchToBrowser()`；`HeadlessExtractor` / `ReadingShell.extractFromWeb` 对微博先取渲染后的主帖文本，未命中则判失败，MUST NOT 写入整页框架。
- 备选：微博也留在通用抓取并把失败如实提示。否决——用户实测标题被访客墙污染、正文永远取不到，留一个必然失败的入口不如换成可能成功的设备侧路径。
- 备选：为微博单独写一套提取器。否决——知乎的无头提取链路（就绪探测、世代防重入、`isSameUrl` 门控、回填语义）与平台无关，复制只会分叉。
- 微博正文容器：`ArticleExtractor.largestWeiboPost` 先匹配 `node-type=feed_list_content`、`class=weibo-text`、`class=WB_text` 并优先返回，绕过「候选需覆盖正文一半」的比例阈值与 200 字符通用门槛。微博主帖常被导航/热搜/评论淹没，短微博也低于通用门槛，照搬通用规则必然回退整页（设备实测把热搜与评论写进快照）。
- 标题：微博未登录页的 `document.title` 是访客系统文案，不作为标题来源；新收留空（列表回退域名），重新提取成功时把存量脏标题重置为域名。
- 备选：沿用通用 50% 比例阈值。否决——微博页框架文本远超主帖，阈值必然拒绝主帖，正是本轮正文污染的根因。
- 备选：接入微博访客 cookie 后抓取标题/正文。仍在 D5 否决范围内。
- 渲染后文本：`common/WeiboDom.ets` 的 `weiboPostTextScript` 在页面内按 `feed_list_content`/`weibo-text`/`WB_text` 取最大可见文本，`cleanWeiboPostText` 过滤导航、热搜、播放器与访客错误行；命中即 `ArticleDocument.fromPlainText`，未命中判失败、不调用 `applyWebExtract`。两条路径（无头提取与浏览模式阅读）共用。
- 备选：只靠 `ArticleExtractor` 的容器正则。否决——微博 PC 是 JS 壳，raw HTML 里没有正文；渲染后的 class/属性随版本变化，实测整页框架会赢。
- 门控：微博 URL 普遍带 `from`/`#comment`，`isSameUrl` 会误判为不同页；微博改比 `platformKeyOf`（同 mid/status id 即同一页）。
- 已知限制：微博 PC 页未登录可能 302 到 `passport.weibo.com/visitor`；地址漂移导致 `platformKeyOf` 不一致时仍会失败。「打开原文 → 阅读模式」的手动路径仍可用。

## Risks / Trade-offs

- [访客墙以 HTTP 200 返回被误判为抓取成功] → D9 守卫在解析标题后立即判失败，标题、描述与正文都不写入；已入库的脏标题按 D9 决定不处理，由用户手改。
- [无头提取在微博被 302 到访客系统] → 地址漂移触发 `isSameUrl` 拒绝，界面按失败提示；「打开原文 → 阅读模式」的手动路径仍可用。
- [微博标题可能长期保持域名] → `applyWebExtract` 只在标题为空或等于域名时覆盖，未验证渲染前不承诺微博标题质量。
- [`t.cn` 展开链路可能被风控或多跳拖慢] → 复用 rcp 跟随跳转 + 2s 超时，失败按原链收下；不为此加长超时，避免拖慢分享页。
- [跨形态重复（PC mid vs 移动数字 id）] → 已在规格声明限制；`platformKeyOf` 仍能兜住同一形态的旧库带参数条目，用户可见的退化仅是「同一微博从两种客户端分享会多一条」。
- [微博改版新增路径形态] → 未知形态回退到 `weibo:<path>` 低特异性键，仍能识别来源、规范化与归类，只是去重粒度变粗；后续按真实样本补正则，不改数据模型。
- [基线冲突] → 实现前已确认工作区那批平台回退是误回退（编译链断裂），按用户决定丢弃并恢复 HEAD 五平台，构建转绿；本条保留为记录。
- [`sinaweibo://` 参数名不被接受] → 外跳已保证 https 回落，最坏情况是「用其他应用打开」仍走浏览器；任务里以真机结果决定是否保留该分支，不需回滚规格。

## Migration Plan

- 无数据迁移：不新增表/列/索引，`folder.kind` 继续走既有自由字符串通道，旧库无感知。
- 上线顺序：纯规则分支，可与既有平台共存；未命中微博 Host 的链接行为完全不变，无需灰度开关。
- 回滚：移除微博枚举与分支即可；已创建的「微博」文件夹变为普通文件夹（`kind` 残留无害，不参与 HTML 导出，随同步保留），不需要清理脚本。

## Open Questions

- `sinaweibo://detail?mblogid=` 在 HarmonyOS 设备上是否被微博客户端接受，以及手机号/数字 id 两种标识哪种可用——由任务 5 的真机验证回答；失败则保持 https 直开，不改变规格与方案。
- `weibo.com/detail/<id>` 在分享链路中的实际占比——由测试样本回答；正则按「存在即支持」处理，不依赖该形态作为唯一入口。- ArkWeb 未登录渲染 `weibo.com` / `m.weibo.cn` 能否拿到正文——由任务 7 的真机验证回答；不可用时 D10 的入口仍保留（失败如实提示），用户改走「打开原文 → 阅读模式」。