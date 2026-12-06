# Proposal

## Why

B站动态/opus 的正文目前走通用网页抽取，用户实测会得到「正文 + 相册工具栏（收起/查看大图/向左旋转/向右旋转）+ 关联游戏卡（崩坏：星穹铁道/游戏/角色扮演…/4.7 版本…）」，且段内换行被桥接转义成字面 `\n`，阅读页不换行。实测 `/opus/<id>` 是 SSR 页面，正文、图片与噪声边界都在 `window.__INITIAL_STATE__.detail.modules` 里，用结构化数据即可精确排除噪声并还原换行。

## What Changes

- 新增 B站 opus 专用解析：定位 `__INITIAL_STATE__` 的 `detail.modules`，取 `MODULE_TYPE_CONTENT` 的 `paragraphs`——`para_type:1` 按顺序拼文本节点（`word.words` 与 `rich.text`），`para_type:2` 取 `pic.pics` 图片，`para_type:6`（`link_card`，即关联游戏卡）跳过；相册工具栏不在结构化数据中，天然不进入正文。
- 自动抓取：`/opus/` 链接经裸 HTTP 取 SSR（移动 UA 下 `www` 经 3xx 到 `m` 仍是 SSR），解析成功后直接写入正文快照，不再一律推迟到「打开并提取」。
- 可见 Web 路径：阅读层「阅读 / 打开并提取」读取 `window.__INITIAL_STATE__`（SSR 脚本执行后自删，MUST NOT 读 `document.body.innerHTML`），复用同一解析器。
- 换行还原：JSON 字符串反转义 `\n`/`\r`/`\t`/`\uXXXX` 为真实字符；按空行切分段落块，段内单 `\n` 保留为行内换行，修复桥接层「真换行→字面 `\n`」的显示问题。
- 图片：使用 JSON `pics[].url`（不带 `@264w` 缩略变换）并升级 https，携带 `width`/`height` 作为图片块。
- 解析走 taskpool（4s 超时 + 同步回退），与 `ArticleExtractService`/`XhsExtractService` 一致。
- **非目标**：不改 `t.bilibili.com` 老动态的 DOM 解析（解析失败仍回退通用抽取并保留「打开并提取」）；不解析转发源、视频卡、投票、代码块等非文本段落；不批量迁移历史脏快照；不改 B站 opus 的书签标题规则。

## Capabilities

### New Capabilities

无。

### Modified Capabilities

- `platform-link`: 新增「B站 opus 正文使用 SSR modules 构建」「B站 opus 正文换行与图片处理」「B站 opus 可见 Web 复用同一解析」三项需求；扩展平台正文补全对 B站 opus 的自动抓取与可见提取兜底。

## Impact

- `entry/src/main/ets/common/BilibiliOpus.ets`（新增纯解析器：模块定位、段落文本、图片、反转义、切段）
- `entry/src/main/ets/core/parser/BilibiliOpusExtractTask.ets`、`core/service/BilibiliOpusExtractService.ets`（taskpool 解析）
- `entry/src/main/ets/core/service/MetadataService.ets`（B站 opus 自动抓取分支）
- `entry/src/main/ets/repository/FlowRepository.ets`（`applyMetadata` 对 opus 解析成功时写快照、失败时保留延迟）
- `entry/src/main/ets/components/ReadingShell.ets`（可见 Web 读 `window.__INITIAL_STATE__` 并复用解析器）
- `entry/src/main/ets/common/PlatformLink.ets`（opus 识别辅助；如需强校验再补 opus 标识）
- `entry/src/test/`（纯函数用例）
- `openspec/specs/platform-link/spec.md`
- `AGENTS.md`（落地后回写易变事实）
