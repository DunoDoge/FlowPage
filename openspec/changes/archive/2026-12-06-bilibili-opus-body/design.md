# Design

## Context

见 `proposal.md` 的 Why。现状与关键约束：

- B站 opus 目前由 `needsVisibleExtract()` 判定为「需可见 Web 提取」：`applyMetadata` 只取标题/域名元数据并把正文推迟，用户在阅读层点「阅读/打开并提取」后由 `ReadingShell.gatherArticle()` 取 `document.body.innerHTML`，交给通用 `ArticleExtractor`。通用抽取器把 `display:none` 的相册控件文本（收起/查看大图/向左旋转/向右旋转）和 `para_type:6` 的关联游戏卡一起收进快照。
- 实测 `https://b23.tv/ItWxuNR` 展开为 `/opus/1275976374287335448`，页面为 SSR（`#app[data-server-rendered="true"]`），`window.__INITIAL_STATE__` 含 `detail.modules`（`MODULE_TYPE_AUTHOR/CONTENT/STAT`）；`MODULE_TYPE_CONTENT.paragraphs` 依次是 `para_type:1`（文本节点）、`para_type:2`（图片）、`para_type:6`（`link_card` 关联游戏卡）。
- 实测用应用的 `BROWSER_UA`（移动端）裸抓：`www.bilibili.com/opus/<id>` 经 3xx 到 `m.bilibili.com/opus/<id>`，两者都返回约 29KB 的 SSR HTML（含 `__INITIAL_STATE__`）；`t.bilibili.com/<id>` 只返回约 3.8KB 的 `dyn-detail-app` 壳。注意 www 根是 `__INITIAL_STATE__.detail`，m 根是 `__INITIAL_STATE__.opus.detail`。
- SSR 状态脚本执行后会自删（`parentNode.removeChild`），所以可见页渲染后 `document.body.innerHTML` 里没有该脚本；但 `window.__INITIAL_STATE__` 全局变量仍可读。
- 换行问题的根因在桥接层：`runJavaScriptExt` 返回 JSON 转义串，真实换行序列化为字面 `\n`；`decodeWebHtml` 只解 `\uXXXX` 与引号，不解 `\n/\r/\t`；通用 `cleanBlockText` 又用 `\s+` 折叠空白、块内只认 `<br>`。因此字面 `\n` 原样进入快照。微博此前用 `unescapeBridge` + `decodeLiteralBreaks` 修过同类问题。
- 性能约束：正文解析必须走 taskpool（4s 超时 + 同步回退）。

## Goals / Non-Goals

**Goals:**

- B站 opus 只保存 `MODULE_TYPE_CONTENT` 的文本与图片，排除相册工具栏、关联游戏卡、作者/统计/导航。
- 换行在写入快照前还原为真实换行；空行分段、段内单 `\n` 保留为行内换行。
- `/opus/` 链接裸 HTTP 解析成功即自动写快照；解析失败保留现有可见提取路径。
- 可见 Web 路径与自动抓取共用同一解析器，避免两套逻辑漂移。
- 解析走 taskpool，纯函数可离线测试。

**Non-Goals:**

- 不改 `t.bilibili.com` 老动态的 DOM 结构解析（解析失败回退通用抽取）。
- 不解析转发源（`module_reprint_source`）、视频卡、投票、代码块等非文本段落。
- 不改书签标题规则（是否消费 `MODULE_TYPE_TITLE` 留作后续）。
- 不批量迁移历史脏快照。
- 不改同步/数据模型。

## Decisions

### D1. 用 `__INITIAL_STATE__` 的 modules 结构化解析，不用通用抽取器

- 选择：新增 `common/BilibiliOpus.ets` 纯解析器，定位 `MODULE_TYPE_CONTENT` 的 `module_content.paragraphs`，按 `para_type` 取文本/图片；跳过 `para_type:6`。相册工具栏本就不在结构化数据里。
- 备选：在通用 `ArticleExtractor` 里加 B站专有 junk 规则。否决——游戏卡的「游戏/角色扮演」不像 junk，误杀/漏杀都难控，且扩大跨站回归面。
- 备选：只做可见 DOM 选择器探针。否决——选择器随改版漂移；结构化数据更稳定，且自动抓取路径本身需要解析 HTML。

### D2. `/opus/` 裸 HTTP 自动抓取，失败保留延迟路径

- 选择：`MetadataService.fetch` 检测到 opus 链接时，用 SSR HTML 解析正文；`FlowRepository.applyMetadata` 在 `bilibiliVisible` 且解析出正文块时按普通快照写入（DONE），无正文块时维持现有的「推迟到可见提取」。`needsVisibleExtract` 仍返回 true，保留「打开并提取」入口与兜底。
- 备选：维持只走可见 Web。否决——实测 SSR 可直接裸抓，让用户手动点一次是多余步骤。
- 备选：自动抓取失败时也写通用抽取结果。否决——正是当前噪声来源；解析失败宁可保留既有正文。
- 注意：自动快照关闭时仍不写快照，保持既有 OFF 语义与延迟入口。

### D3. 解析锚定 `module_content.paragraphs`，兼容 www/m 两种根

- 选择：解析器以 `"module_content":{"paragraphs":[`（或唯一 `MODULE_TYPE_CONTENT` 标记）为锚点做平衡括号扫描，不依赖 `detail` 根位置；可见 Web 侧探针把两种根统一成 `detail` 再交给同一解析器（`window.__INITIAL_STATE__.detail || window.__INITIAL_STATE__.opus.detail`）。
- 备选：按 `__INITIAL_STATE__.detail` 固定路径取。否决——m 页根是 `opus.detail`，会整页解析失败。
- 备选：整体 `JSON.parse`。否决——ArkTS 严格子集下无法安全做动态对象访问；沿用 `XhsNote`/`BilibiliMetadata` 的定向字符串扫描。

### D4. 文本节点按顺序拼接，未知类型跳过

- 选择：遍历 `text.nodes`，`word.words` 取正文、`rich.text` 取话题/提及等富文本；未知节点类型不贡献文本（不猜测）。`para_type` 只处理 1（文本）、2（图片），其余（含 6）跳过。
- 备选：正则抓所有 `"words"`/`"text"`。否决——会误抓 `orig_text`、`jump_url`、头像名，且丢失节点顺序。
- 备选：未知 `para_type` 整篇判失败。否决——平台新增段落类型不应让整条正文丢失。

### D5. 图片取 JSON 原始 URL，带宽高

- 选择：`para_type:2` 的 `pic.pics[].url`（不带 `@264w` 缩略变换）升级 `https`，带 `width`/`height` 生成图片块；按 URL 去重、上限 100。Referer/失败兜底沿用 `ReaderImageCache`，不改。
- 备选：从 DOM `img.src` 抓。否决——带 `@264w_264h` 缩略变换、清晰度低且易重复。
- 备选：只存封面。否决——多图动态丢失图集。

### D6. 换行：反转义 + 按空行切段，段内保留单换行

- 选择：解析文本节点的 `words`/`rich.text` 时反转义 `\n`、`\r`、`\t`、`\uXXXX`、`\"`、`\\`；拼接后按空行（`\n{2,}`）切分为段落块，段内单 `\n` 原样保留在块文本里（`ReaderView` 的 `Text` 会把 `\n` 渲染为换行；`ArticleCodec.escape` 已把块内 `\n` 编码为 `\\n`，快照可往返）。
- 备选：复用 `ArticleDocument.fromPlainText`。否决——它把单个 `\n` 合并成空格、只有空行才切段，会吞掉软换行。
- 备选：每个 `\n` 都切段。否决——段内换行会变成段间距，行数多的动态过度稀疏。
- 备选：只修 `decodeWebHtml` 补 `\n`。否决——通用 `cleanBlockText` 仍会把真换行折叠成空格，且游戏卡/工具栏仍在；只修解码不能解决正文内容问题。

### D7. 可见 Web 读 `window.__INITIAL_STATE__`，不读 body.innerHTML

- 选择：`ReadingShell.gatherArticle` 对 opus 用 `runJavaScriptExt` 取 `encodeURIComponent(JSON.stringify(detail))`（`detail` 由 www/m 两种根归一），`decodeURIComponent` 还原后交给同一解析器；URI 编码让载荷不含引号/反斜杠，避免 ArkWeb 桥接二次转义。解析出正文块即 `ready`，否则继续走现有通用 HTML 路径。
- 备选：从 `document.body.innerHTML` 找 `__INITIAL_STATE__` 脚本。否决——脚本执行后自删，渲染态取不到。
- 备选：页内 JS 直接走 modules 返回 `\u001F/\u001E` 文本+图片。可行但会在 JS/ArkTS 各写一份模块遍历逻辑，易漂移；优先单一解析器。
- 桥接反转义：把微博 `WeiboDom` 里的桥接反转义抽成共享纯函数（或复用同一实现），可见路径与抓取路径都只做一次反转义再进解析器。

### D8. 解析走 taskpool

- 选择：新增 `BilibiliOpusExtractService` + `BilibiliOpusExtractTask`，复用 `TaskRunner`（4s 超时 + 同步回退）；`MetadataService` 与 `ReadingShell` 都走 `extractAsync`。
- 备选：UI 线程直接解析。否决——SSR 状态可达数十 KB，违背阅读/抓取链路性能约束。

### D9. 失败与回退

- 选择：自动抓取解析失败（无 `MODULE_TYPE_CONTENT`，如 `t.bilibili.com` 壳）→ `success=false`，`applyMetadata` 维持延迟并保留「打开并提取」；可见 Web 解析失败 → 回退通用抽取，再失败才按失败提示。两条路径都不得用空/脏结果覆盖既有快照。
- 备选：失败时也把可见 DOM 当正文写入。否决——会重现噪声并可能写错内容。

### D10. 身份门控沿用现有平台键

- 选择：`platformKeyOf` 对 opus 已返回 `bilibili:<path>`（含 `/opus/<id>`），`samePlatformPage` 已覆盖 BILIBILI 的 host 漂移与短链；可见路径回填沿用该门控。OPUS 的 `detail.id_str` 仅用于解析内校验/日志，不新增同步字段。
- 备选：给 `platformTokenOf` 增加 opus 数值 id 做 DAO 兜底。暂不做——现有 `url_key` 与路径键已能覆盖 `/opus/<id>` 同形态去重；新增 token 会扩大去重语义面。

## Risks / Trade-offs

- [SSR 结构或根键变化（www `detail` / m `opus.detail`）] → 以 `module_content.paragraphs` 为锚、探针归一两种根；解析失败按安全回退处理，不写脏。
- [桥接 double-escape 导致可见路径解析不到] → 明确一次反转义并加纯函数单测；与微博共用实现。
- [`t.bilibili.com` 老动态仍是壳] → 回退通用抽取，正文可能仍含噪声，属已声明限制；不差于现状。
- [转发/合集会丢原文] → 本次只取 `MODULE_TYPE_CONTENT`；含转发源的动态可能正文偏少，先按安全结果处理，后续按样本扩展。
- [新增 `para_type` 被跳过] → 跳过而非报错，正文不整篇丢失；后续按真实样本补类型。
- [单 `\n` 语义选择] → 本设计按「行内换行」，若用户期望每行成段可调整切段规则，不影响解析器主体。
- [历史脏快照仍在] → 下次自动抓取或重新「阅读」成功时覆盖；不做批量迁移。
- [标题仍是「…的动态 - 哔哩哔哩」] → 本次不改标题规则，留作后续。

## Migration Plan

- 无数据库/同步协议变化：不新增表列、不改 `url_key`、不改快照格式。
- 上线顺序：先加纯解析器与单测，再接 `MetadataService` 自动路径与 `ReadingShell` 可见路径；非 B站 opus 链接完全走原路径。
- 回滚：移除 opus 分支即可；已写入的正确快照与既有约定兼容，旧噪声快照在下次抓取时被覆盖。
- 存量修复：用户对旧 B站动态书签触发重新抓取或在阅读层重新「阅读」即自愈。

## Open Questions

- 是否消费 `MODULE_TYPE_TITLE` 或从 `basic.title` 清洗出更友好的书签标题——不影响解析器，可后续单独决定。
- 转发动态是否应把 `module_reprint_source` 的原文也并入正文——需更多真实样本。
- 段内单 `\n` 是否应升级成独立段落——取决于用户对该类动态的阅读偏好。
