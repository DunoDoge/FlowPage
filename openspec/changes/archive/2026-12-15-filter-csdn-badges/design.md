# Design

## Context

见 `proposal.md - Why`。当前事实：

- `ArticleExtractor.selectContainer` 收集 `<article>`、`<main>` 与「标识含 article/content/post/entry…」的 div 候选，按剥离标签后的文本长度取最大者（`ArticleExtractor.ets:1294`）。
- CSDN 移动/桌面两种 UA 下，正文包在 `<div id="article" class="margin_sides">` 内，`#article` 命中 `article` token 成为候选，其文本长度（实测 1150）大于内层 `#content_views`（959），故外层壳被选中。
- `#article` 内含标题徽标（`vip-article-tag.png`）、作者头像、等级徽标（`csdnimg.cn/identity/blog5.png`）、阅读/收藏/续费图标与底部 `btn-tag`，这些都没有 `width/height` 属性，`MIN_IMAGE_EDGE=64` 的尺寸护栏拿不到边长（0）而不生效。
- `isDecorativeImage`（`ArticleExtractor.ets:220`）仅按 `IMAGE_DECOR_TOKENS`（emoji/emoticon/avatar/qrcode/pixel/tracking/video/player/cover）匹配，命不中上述徽标类名（`vip-article-tag`、`identity-icon`、`creat-time-img`、`have-heart-img`、`article-collect-img`、`btn-tag`），只有 `class="avatar"` 侥幸被拦。
- 真实正文图在 `i-blog.csdnimg.cn/blog_migrate/*` 与 `i-blog.csdnimg.cn/direct/*`，与站点 UI 资源域可区分。

## Goals / Non-Goals

**Goals:**

- 从源头（容器择优）让 CSDN 外层壳里的 chrome 不进正文。
- 即使容器仍偏宽，站点 UI 图标也进不了快照（词表 + UI 资源域双保险）。
- 真实正文图（`i-blog.csdnimg.cn` 等）零误伤。

**Non-Goals:**

- 不清洗存量已污染的正文快照（重新抓取/提取逐条覆盖）。
- 不新增平台类型、不改快照格式、不改同步与图片下载/渲染链路。
- 不追求对所有站点的「正文容器 = 最内层」普适最优，只覆盖「外层仅多包少量 chrome」这一形态。

## Decisions

### D1：正文容器择优加「内层优先」规则（article-extraction）

当两个候选满足「内层 HTML 是外层 HTML 的子串（嵌套）」且「`outer.score - inner.score <= WRAPPER_TEXT_SLACK`（定常量 300 字）」时，选内层。

- 理由：CSDN 外层只多出标题行 + 作者块 + 操作栏文字（实测差 191 字），是纯粹 chrome；用固定文本差阈值可精确识别「外层是包装壳」，而不依赖站点标识。
- 备选 1：对 CSDN 硬编码 `#content_views`（或 demote `id="article"`）。否决：站点特定且脆弱，`#article` 作为内容候选对很多单容器站点是合法路径，不能一刀切。
- 备选 2：用比例阈值（`inner >= 0.8 * outer`）。否决：CSDN 实测比 0.83 勉强过线，短正文 + 长头部时比例法更易误判；固定文本差更可预测、常量可解释。
- 实现落点：`selectContainer` 选到 `best` 后，在已接受候选里找「被 `best` 包含且差值在 SLACK 内」的最大内层并改取之；沿嵌套链重复一次以覆盖多层壳即可（CSDN 仅一层）。内外层差值与大小比较 MUST 用 `normalizedTextLength`（空白归一化后的长度），不能用 `strippedTextLength` 的原始长度——公式（katex 大量 `<span>` 与缩进空白）会把外层壳的原始长度撑大数千字，导致真实正文容器 `#content_views` 永远下探不到（真机实测：原始差 3980、归一化差 158）。`largestContentCandidate` 内部排序同样用归一化长度，且 MUST 排除名字命中 `LEADING_CHROME_TOKENS` 的 div（如 `article-header` 会命中 `article` token，若不排除会被当成内层正文候选并被下探进去、丢掉真实正文）。

### D2：扩充 `IMAGE_DECOR_TOKENS`

增补：`vip`、`tag`、`icon`、`identity`、`badge`、`logo`、`level`、`expert`、`medal`、`honor`、`collect`、`heart`、`renew`、`read`。

- 理由：现有匹配是「按 `-`/`_` 拆词后整词比对」，这些是站点 UI 图标常见整词，直接补齐即可拦住 `vip-article-tag`、`identity-icon`、`have-heart-img`、`article-collect-img`、`btn-tag`、`creat-time-img`（`creat`/`time` 落 `read`/`renew` 之外，但 `creat-time-img` 另由 D3 域拦截兜住）。
- 备选：只靠 D3 域拦截。否决：词表是通用安全网（非 CSDN 站点也可受益），且域拦截依赖已知域名清单；两者互补。
- 风险控制：只收「不太可能出现在真实内容图 class 上」的整词，刻意不收 `img/image/pic/photo` 等。

### D3：站点 UI 静态资源域精确拦截

新增纯判定：URL 的 host（复用 `domainOf`，去 `www.`）精确等于以下集合时丢弃——`csdnimg.cn`、`i-operation.csdnimg.cn`、`img-home.csdnimg.cn`、`profile-avatar.csdnimg.cn`。

- 理由：这些域只承载站点 chrome/徽标/头像/广告；真实正文图在 `i-blog.csdnimg.cn`（带 `i-blog.` 前缀，host 不等）与 `img-blog.csdnimg.cn`，精确等值比对天然不误伤。
- 备选 1：子域后缀匹配 `*.csdnimg.cn`。否决：会连 `i-blog.`/`img-blog.` 正文图一起丢。
- 备选 2：抽到独立 `common/SiteAssets.ets` 纯模块。否决：范围太小，放 `ArticleExtractor` 模块级常量与私有函数、经 `ReaderImage.test` 断言输出即可，不额外造文件。

### D4：存量污染不批量清洗

只在新的抓取/提取路径生效；历史快照靠用户「重新抓取」或「打开并提取」逐条覆盖。

- 理由：符合本地优先与既有「存量脏数据不批量清理」惯例；批量重抓有网络成本且可能触发反爬。
- 备选：启动时扫描并重写受影响快照。否决：不可判定哪些快照含徽标（无来源标记），且违背本地优先。

### D5：正文前置噪声剥离（article-extraction，保守 chrome-only）

在 `BlockScanner` 之前，对已选正文容器做前置 chrome 剥离（`stripLeadingChrome`），丢弃「容器开头到第一个实质元素」之间的站点 chrome：

- 跳过开头的前置注释、`<link>`/`<meta>`/`<base>` 等不产出正文的标签；
- 跳过开头无文本、也无媒体的空占位元素（如 `<p></p>`）；
- 丢弃开头「内含块级标签（`div`/`p`/`h1-6`/`ul`/`ol`/`section`）」的 `<a>`——整块推广/CTA 卡片（`gcb-project-card` 这类 `<a>` 包住 `<div>`/`<h3>`/`<p>` 的结构）；
- 丢弃开头「短文本」的 `<ul>`/`<ol>`——分类/标签导航行（`gcb-tag-list`）；
- 丢弃开头「名字命中目录 token（`toc`/`catalog`/`catalogue`/`directory`/`mulu`）」的 `<div>`/`<section>`/`<nav>`/`<aside>`——文章目录块（`<div class="toc">` 含 `<h4>` 标题与锚点 `<ul>`）；
- 其它元素一律视为正文起点，立即停止剥离。

实质正文起点 = 第一个不属于上述 chrome 的元素（`<p>`/`<h*>`/`<img>`/`<pre>`/`<blockquote>` 等）。只处理开头，正文中段内容不动。

- 理由：真机 HTML 取证显示 CSDN `#content_views` 开头依次是 `<link>`、`<ul class="gcb-tag-list">`、`<a class="has-card gcb-project-card">`，另一类文章则以 `<link>`、空 `<p></p>`、`<div class="toc">`（目录标题 + 锚点列表）开头；其后才是真实正文。头部元信息（发布/阅读量/作者/关注）位于外层 `#article`、目录块位于内层 `#content_views`，因此要「内层下探（归一化长度）」+「前置 chrome 剥离」两者配合才能清干净。必须在 HTML 结构层剥离——`BlockScanner.flush()` 每个块都会重置 `linkOpen` 并补 `LINK_CLOSE`，块序列已经丢失「整块被 `<a>` 包裹」的上下文，块级无法可靠判定卡片。
- 备选 1：扩展 `JUNK_NAME_PIECES` 匹配 `gcb`/`tag-list` 等类名。否决：站点特定、卡片类名多变；按元素结构（块级锚点 / 短列表）判定更通用。
- 备选 2：激进地丢弃所有前置短块直到第一个长段落。否决：会吃掉合法的开场短句/首个小标题，误伤风险高。
- 备选 3：在 `BlockScanner` 产出块序列后按「整块链接包裹」判定。否决：flush 已重置链接上下文（见上），块上没有可靠的「整块包裹」信号。

## Risks / Trade-offs

- [固定 300 字 SLACK 对头部/作者块很长的站点可能不够] → 词表（D2）与域拦截（D3）作为兜底；常量可调，失败的只是「容器仍偏宽」而非整体。
- [D2 新词命中真实正文图 class（如某站真实图带 `tag` 类名）] → 整词精确比对 + D3 为主要判据；上线后如有误报按具体类名收窄。
- [D1 用 `indexOf` 判定嵌套：HTML 很长时有一次 O(n) 扫描] → 候选数极少（≤3），单次文章抽取可忽略，符合既有热点正则复用原则。
- [反爬安全验证页无 `#content_views`] → 走既有 fallback 行为，不在本变更范围。
- [D5 前置剥离误吃合法开场（短句开场、首个小标题、开头就是一段引用/提示）] → 阈值定得保守：只有「内含块级标签的锚点卡片」「短文本列表/导航」两类命中才丢，普通段落/标题/图片一律视为正文起点；用例覆盖「实质开场段落保留」。
- [D5 仅前置生效，某些站点噪声在正文中段] → 本变更只承诺前置区；中段噪声不在范围，避免误删正文中段链接。

## Migration Plan

- 无数据库/快照格式变更，无迁移。回滚 = 还原 `ArticleExtractor` 改动。
- 验证：`ReaderImage.test` 新增用例覆盖 CSDN 徽标过滤、内层优先、`i-blog` 正文图保留。
