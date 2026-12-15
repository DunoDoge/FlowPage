# Proposal

## Why

CSDN 文章经移动 UA 抓取时，页面把正文包在 `<div id="article">` 外层壳里，该壳同时容纳标题行、作者行与底部操作栏。`ArticleExtractor` 的容器择优把 `id="article"`（命中 `article` token）当成正文候选，且其纯文本长度大于内层 `#content_views`，于是外层壳整体被选为正文容器，VIP 徽标、博客等级徽标、头像、阅读/收藏/续费图标随正文一起进入图片快照——违反「装饰图标 MUST NOT 进入快照」这一既有契约，读者在阅读层看到一堆站点徽标。同一层面还有另一类污染：`#content_views` 内正文之前常嵌着分类/标签导航行与整块推广卡片（如 gitcode 项目卡），现有抽取只去掉重复标题，这些前置 chrome 会原样成为正文开头的文字。

## What Changes

- 收敛正文容器的选择，使内层真实正文容器优先于仅多包住少量页面 chrome 的外层壳（`#content_views` 胜过 `#article`），从源头把标题行徽标、作者块、底部操作栏挡在正文之外。
- 剥离正文前置无关文字：正文容器内位于实质正文之前的站点 chrome（分类/标签导航行、整块推广或 CTA 卡片、重复标题与作者/时间等元信息行）在写入快照前被丢弃；规则保守，遇到首个实质性段落或标题即停止，不碰无链接包裹的实质段落。
- 扩充装饰图过滤：`IMAGE_DECOR_TOKENS` 增补徽标/图标类 token（`vip`、`tag`、`icon`、`identity`、`badge` 等），让即使容器仍偏宽时站点 UI 图标也不进快照。
- 新增站点 UI 静态资源域拦截：精确 host 丢弃 `csdnimg.cn`（无 `i-blog.` 前缀）、`i-operation.csdnimg.cn`、`img-home.csdnimg.cn`、`profile-avatar.csdnimg.cn`；真实正文图所在的 `i-blog.csdnimg.cn` 不受影响。
- 非 **BREAKING**：仅改变抽取结果（文本前导与图片取舍），快照格式、同步、渲染契约不变；存量已污染快照不批量清理，重新抓取/提取逐条覆盖。

## Capabilities

### New Capabilities

- `article-extraction`: 通用文章正文的文本抽取契约——正文容器择优（内层优先）与正文前置无关文字剥离。

### Modified Capabilities

- `reader-images`: 「正文图片抽取」收敛为图片过滤口径——扩充装饰词表、新增已知站点 UI 静态资源域的拦截，并给出 CSDN 徽标过滤场景；容器择优条款迁至 `article-extraction`。

## Impact

- 代码：`entry/src/main/ets/core/parser/ArticleExtractor.ets`（容器择优 `selectContainer` / `preferInnerContainer` / `largestContentCandidate`；正文前置噪声剥离；`isDecorativeImage`、`IMAGE_DECOR_TOKENS`、`SITE_UI_ASSET_HOSTS`）。
- 测试：设备端 `entry/src/ohosTest/ets/test/ReaderImage.test.ets`（徽标过滤、内层正文优先）与 `Reader.test.ets`（正文前置噪声剥离）。
- 文档：`AGENTS.md` 的 reader-images 条目补结论（徽标/容器择优口径），并补前置噪声剥离口径；如抽调新纯函数，按其维护点同步说明。
- 不影响：快照 `FLOWPAGE-ARTICLE-4` 格式、WebDAV 同步、图片下载/缓存/渲染链路。
