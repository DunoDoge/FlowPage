# Proposal

## Why

小红书笔记目前走通用网页抓取：真实正文在 `__INITIAL_STATE__` / `__SETUP_SERVER_STATE__` 的 `noteData` 里，被 `ArticleExtractor.removeNoise()` 当作 `<script>` 删除；页面 `og:title` 又是「小红书」这类泛化值，`dropDuplicateTitle()` 拿不到真实标题，标题便留在正文里。自动抓取与阅读层的「阅读」路径都会把轮播序号、发布时间、点赞数、「App内打开」以及 JS 懒加载的推荐卡片/评论 CTA（「打开App查看更多」）收进快照。用户实际看到的是「标题 + 无关文字」，正文缺失。

## What Changes

- 新增小红书专用 SSR 解析：从 `"data":{"noteData":{...}}` 提取 `title`、`desc`、`imageList`，构建「正文 + 图片」快照；标题不再进入正文，页面 chrome 不进入快照。
- 小红书抓取地址统一为 `discovery/item/<id>?xsec_token=...`：`explore/<id>` 仅用于打开/落库，抓取时改走可返回 noteData 的 discovery 路径。
- xhslink 短链（HEAD 常 404、GET 可跟随）按小红书笔记候选处理：GET 跟随后解析首个 noteData；短链书签仍可写入正确正文。
- 小红书不再调用通用 `ArticleExtractor`；无 noteData 或命中安全页时不写快照、不覆盖已有标题/正文，只保持「正文待补全」。
- 阅读层现有「浏览器 → 阅读」路径同样改为解析可见 HTML 中的 `noteData`，不再把推荐 swiper、评论 CTA 等渲染后 DOM 当作正文；不新增「提取正文」入口。
- 阅读层写回门控按小红书笔记 id 判定同一页：live URL 带分享参数或路径漂移时仍可回填；短链书签无法离线确认 note id 时不回填，改压临时阅读页，避免把另一篇笔记写进书签。
- 标题修复：当前标题为空、域名、`小红书` 或 ` - 小红书` 等泛化值时，用 `noteData.title` 替换；用户手改标题不动。
- 解析与正文构建走 taskpool（`XhsExtractService` + `XhsExtractTask`），同步回退仅作兜底，避免大 SSR 页面阻塞 UI 线程。
- 拦截页识别补充小红书安全页特征（`xhs_sec_server`、`当前内容仅支持在小红书 APP 内查看`）。
- **非目标**：不引入小红书可见 Web 一键提取按钮/导航改动；不解析视频流；不批量迁移历史脏快照（重新抓取成功时自然覆盖）。

## Capabilities

### New Capabilities

无。

### Modified Capabilities

- `platform-link`: 新增「小红书笔记标题与正文解析」「小红书短链书签正文解析」「小红书可见 Web 阅读路径复用笔记解析」需求；扩展「登录与访客拦截页不算抓取成功」以覆盖小红书安全页。

## Impact

- `common/XhsNote.ets`（新增纯解析器，自动抓取与可见 Web 共用）
- `common/PlatformLink.ets`（小红书取正文 URL 纯函数、`xhsPageIdentity`、`samePlatformPage` 支持小红书）
- `core/service/MetadataService.ets`（小红书分支、短链 GET 跟随）
- `core/service/XhsExtractService.ets`、`core/parser/XhsExtractTask.ets`（taskpool 解析）
- `core/service/TaskRunner.ets`（taskpool 超时/取消公共件）
- `components/ReadingShell.ets`（可见 Web 阅读路径的小红书分支）
- `repository/FlowRepository.ets`（泛化标题修复）
- `entry/src/test/`（纯函数用例）
- `openspec/specs/platform-link/spec.md`
- `docs/wiki/03-data-layer.md`、`docs/wiki/04-sync-and-services.md`
- `AGENTS.md`（落地后补充易变事实）
