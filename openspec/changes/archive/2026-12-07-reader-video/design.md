# Design

## Context

见 `proposal.md - Why`。当前正文快照是纯文本结构化块（`ArticleBlock` 五类 + 图片块），不含 HTML，阅读层本地渲染；`ArticleExtractor` 把 `iframe`/`video` 当垃圾丢弃。阅读层已有一个 ArkWeb 实例用于浏览模式，`Index` 根部叠加了 3 个 `bindContentCover`（阅读 / 文件夹选择 / 图片查看器），图片查看器在最外层。B站外链播放器 `player.bilibili.com/player.html` 与匿名元数据接口 `x/web-interface/view`、`x/player/playurl` 均无需登录（已实测），播放器内部自管 DASH 直链签名。

## Goals / Non-Goals

**Goals:**
- 新增视频块并贯通抽取 → 快照 → 卡片渲染，全平台可见。
- 视频简介随视频块展示（卡片下方、可展开收起）。
- 卡片与播放层不重复展示视频标题：标题由列表行与详情栏承载，卡片封面下方与播放层顶栏不再显示。
- B站视频在应用内覆盖层真播，播放内核复用官方页面。
- 关闭可回收、全局单实例，不引入新权限或第三方依赖。

**Non-Goals:**
- 不自研视频解码/播放控件，不处理 B站 DASH 签名与分片。
- 本期不为微博/抖音/小红书/公众号做应用内内嵌（无官方稳定嵌入能力）。
- 不做视频离线缓存。

## Decisions

### 决策 1：新增结构化视频块，不存 HTML
视频以 `ArticleBlockType.VIDEO` 表达，字段：`platform / pageUrl / vid / cover / title / duration`。备选「快照存原始 HTML/iframe 片段」被否决：会破坏纯文本快照、搜索、摘要与字符统计的既有语义，且引入 XSS 与截断复杂度，与图片块模式不一致。

### 决策 2：B站播放用 ArkWeb 加载官方外链播放器，不用原生 AVPlayer 自研
`player.html` 内部自调 `playurl` 生成带签名 DASH 直链并用 MSE 播放，签名与 IP/时效绑定。备选「AVPlayer + 自行取 playurl 直链」被否决：需复刻签名、处理 DASH 分片与 m4s 解码，风险与维护成本高；官方页面是唯一稳定来源。

### 决策 3：强制桌面 UA
`player.html` 脚本检测 `<UA 含 Mobile 且非 Domono>` 即 `location.href` 跳 `webplayer/mbplayer.html`（移动壳，带「打开 App」）。覆盖层 Web 用 `.userAgent(桌面 UA)` 停留桌面 `core.js` 内核。备选「移动壳 + 拦截 App 跳转」被否决：移动壳 UI 与应用内体验割裂且唤起不可控。

### 决策 4：覆盖层作为 `Index` 最外层的第 4 个 `bindContentCover`
视频层需压在阅读层之上，且一节点一 cover，故挂在图片查看器之外层。备选「阅读层正文内联 Web」被否决：正文块是本地渲染列表，内联多个 Web 实例破坏首屏性能预算与滚动/位置恢复（见 AGENTS 性能约束），且与既有 Web 单实例约定冲突。

### 决策 5：非 B站视频卡片回落外部打开
复用 `common/OpenExternal.ets` 的 `openExternal()`（原生 scheme 优先、回落 https），不新增播放实现。备选「为每平台硬凑直链播放」被否决：防盗链/时效/风控各异，收益低、维护高。

### 决策 6：元数据来源分平台
B站走匿名 `x/web-interface/view`（bvid/cid/pic/title/duration）与 opus SSR 视频模块；其他平台取渲染 DOM 或既有 SSR 解析中的封面/播放页。备选「统一裸 HTTP 抓取视频直链」被否决：知乎/微博/抖音反爬与防盗链使直链不可靠，只取卡片字段即可。

### 决策 7：关闭回收 = 停媒体 + 停加载 + 卸载 + 单实例
`AppState` 持有唯一视频查看器意图；关闭时 `WebviewController.onInactive()` 停媒体、`stop()` 停加载，条件渲染卸载 Web；打开新视频前先回收旧实例。备选「靠组件卸载自然停播」被否决：Web 媒体卸载后音频回收时机不可靠，需显式停。

### 决策 8：快照升 V4，向后兼容
V4 追加 `video\t` 行编码；解码按版本头分支，V1–V3 不含视频块照常读。备选「保持 V3 并在旁路存视频」被否决：破坏快照单一事实源、增同步/清理路径。

### 决策 9：视频简介作为视频行第 8 追加字段，不升 V5
`ArticleBlock` 增 `videoDesc` 字段；V4 `video\t` 行在 7 个既有字段后追加 `escape(desc)`。`decodeVideo` 按 `fields.length` 容错读取（`> 7 ? unescape(fields[7]) : ''`）：存量 7 字段视频行读出空简介；旧版本 App 读 8 字段行按字段数守卫忽略多余字段。备选「升 V5 版本头」被否决：解码已按字段数容错，升版只增加版本分支无兼容收益；备选「简介单独成块」被否决：简介语义从属视频卡，单独成块会进搜索/摘要语义且打断阅读顺序。

### 决策 10：简介 JSON 反转义扩展到 `\n` / `\uXXXX`
B站 `x/web-interface/view` 的 `desc` 是 JSON 转义串，常含 `\n`、`\uXXXX`；`BilibiliMetadata.unescapeJson` 原只还原 `\"` `\\` `\/`，不扩展会把字面 `\n` 渲染进简介。扩展为通用 JSON 反转义（`\n` `\t` `\r` `\uXXXX` 与既有三类），该函数为全字段共用，标题/UP 名等同样受益；配套单测覆盖。备选「渲染层再替换」被否决：转义还原属于解析职责，渲染层不应感知 JSON。

### 决策 11：简介展开收起在 `ArticleVideoBlock` 内闭合，入口仅在收起态被截断时显示
简介渲染于卡片下方：默认收起（`maxLines` 限行 + 省略）；收起态被限行截断时尾部出现「展开」，展开显示全文 + 「收起」，未截断不显示入口。截断判定用 `UIContext.getMeasureUtils().measureTextSize` 双测对比：同 `constraintWidth`/`fontSize`/`lineHeight` 下测全文高与 `maxLines=3` 截断高，高差 > 0.5px 即截断——两次测量同为 px 返回值，相减消去单位、无须 density 换算；宽度经 `onAreaChange` 捕获，宽变才重测（展开/收起只改高，不触发循环）。未截断时自动收起并隐藏入口（窗口变宽后文本不再溢出的过渡态收敛）。SDK 无 `onTextTruncationChange`（组件 d.ts 零命中）；恒显入口方案被真机反馈否决——「简介内容过少或根本没有简介时仍显示展开收起」不符合交互直觉。简介源数据在 `BilibiliMetadata`/`BilibiliOpus` 落库前 `trim`（空白简介归一为空），渲染/测量侧同样按 `trim` 后文本处理，兼容 trim 上线前已抓取的存量快照。展开态是 `@Local` 私有状态，不上抛 `AppState`；简介为空整块不渲染。备选「常驻全文」被否决：长简介（B站视频简介可达数百字）会把卡片撑满首屏、挤压正文阅读；备选「收进详情栏」被否决：用户明确要求正文卡片下方展示。

### 决策 12：标题只在列表行与详情栏承载，卡片与播放层不再显示
移除 `ArticleVideoBlock` 封面下方标题与 `VideoViewer` 顶栏标题 chip（关闭按钮保留）。`videoTitle` 字段、编码字段与 `VideoViewerRequest.title` 均保留——标题仍是数据模型一部分（列表行/详情栏/收藏面板在用），仅停止这两处渲染。卡片封面加载失败占位内的标题回退文案保留（占位态的唯一信息来源）。备选「连模型字段一并删除」被否决：破坏编码兼容且列表/详情仍在消费。

## Risks / Trade-offs

- [桌面 UA 下播放器弹「浏览器过旧/需登录」] → 匿名 720P 实测可达；真机确认，必要时补登录态 cookie 或降清晰度参数。
- [ArkWeb 对 DASH/HEVC/AV1 解码缺失] → 官方播放器自动降级 H.264；真机验证播放成功率。
- [关闭后音频残留] → `onInactive + stop + 卸载` 三重回收 + 全局单实例；真机听感验收。
- [当前无设备] → URL 构造与快照编解码以纯函数单测覆盖；内嵌播放列入设备端验收清单。
- [平台视频字段时效/风控] → 卡片字段缺失时降级为标题卡片；不阻断收笺。

## Migration Plan

无数据库迁移。快照版本 V4 向后兼容：存量 V1–V3 快照打开无视频、不报错，重新抓取或「打开并提取」后产生视频块。V4 视频行的简介为追加字段：存量 7 字段行读出空简介、不报错；新 8 字段行在旧版本 App 中被字段数守卫忽略。回滚只需让解码/渲染忽略 VIDEO 块，旧客户端读 V4 时跳过未知 `video` 行即可退化。

## Open Questions

- 播放器默认 `autoplay`（决定进入覆盖层即播还是用户再点）、是否显示弹幕、横屏/全屏入口形态——不影响 spec 与任务拆解，可在实现期用真机体验敲定。
- 视频封面是否复用 `ReaderImageCache` 缓存链路，或直接用网络图占位——实现期按性能实测选择。