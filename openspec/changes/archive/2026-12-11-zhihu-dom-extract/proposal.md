# Proposal

## Why

真机 6.2 回归（douyin-extract 收尾轮）暴露知乎一键提取两个存量质量问题，均不在该变更范围内（其 diff 未触碰相关路径，属既有缺口被回归发现，非回归），根因已定位：

1. **正文字面 `\n` / `\n\n` 且不换行**：`runJavaScriptExt` 的返回值是 JSON 转义串，DOM 里的真实换行经转义层变成字面 `\n`；`decodeWebHtml`（`common/WebHtmlCodec.ets`，6f460b0 引入）只还原 `\uXXXX`/`\"`/`\\`/`\/`/`\'`，不还原 `\n`/`\t`/`\r`——字面反斜杠+n 文本混进正文（`\n\n` 为块间空行）。该解码层是全平台共享的通用 DOM 提取入口，浏览器模式「阅读」与任意平台一键提取的通用分支都受影响。
2. **知乎移动版「打开APP」横幅（图文）入正文**：知乎走通用路径（`ReadingShell.gatherArticle` 读 `document.body.innerHTML` → `ArticleExtractor` 通用容器扫描），阅读层 Web 未设自定义 UA，真机知乎下发移动版布局、顶部横幅在 body DOM 内，`ArticleExtractor` 的 `JUNK_NAME_PIECES` 类名过滤未覆盖。

两问题让知乎一键提取的产出「能读但脏」：换行语义损坏 + 页面装饰元素污染正文，与「正文保真」的用户预期不符。

## What Changes

- **`decodeWebHtml` 补齐转义还原**：增加 `\n`/`\t`/`\r` 三个还原分支（`\\` 分支先行处理，页面里真正的字面 `\n` 内容经 `\\n` 仍正确还原），通用 DOM 提取的正文换行语义恢复正确。
- **知乎「打开APP」横幅剔除**：修法由真机 spike 取证横幅 DOM（类名/结构/是否嵌在正文容器内）后决策——在「知乎定向 DOM 提取」（`weiboPostBodyScript` 先例：直接读 `.RichContent-inner` 等正文容器，不扫壳）与「通用横幅/junk 过滤扩展」之间按取证结论二选一，后续解析/过滤任务受 spike 门控。
- 首任务是对齐 douyin-extract 任务 1 的真机 spike：横幅 DOM 取证 + 字面 `\n` 复现取证（hilog 分片输出 + fixture 转录）；spike 失败时按已声明限制降级。

不做：知乎裸 HTTP 直抓（终局不可达，勿追投）、存量脏快照批量清理（重提取逐条覆盖）、微博及其他平台同类横幅排查（可声明后续）。

## Capabilities

### New Capabilities

（无）

### Modified Capabilities

- `platform-link`：修改「知乎正文一键提取」需求——补充正文保真语义：提取的正文 MUST NOT 混入页面装饰元素（「打开APP」横幅等）、换行语义 SHALL 正确（真实换行不得以字面 `\n` 文本混入正文）。换行还原发生在全平台共享的通用 DOM 提取解码层（`decodeWebHtml`），规格措辞按能力归属写清影响面：浏览器模式「阅读」与各平台一键提取的通用分支同享该行为。

## Impact

- **代码**：`entry/src/main/ets/common/WebHtmlCodec.ets`（`decodeWebHtml` 补分支）、`entry/src/main/ets/components/ReadingShell.ets`（`gatherArticle` 通用/知乎分支）、`entry/src/main/ets/core/parser/ArticleExtractor.ets`（如走过滤扩展）、新增知乎 DOM 脚本（如走定向提取，落 `common/` 沿 `WeiboDom.ets` 家族命名）。
- **测试**：`decodeWebHtml` 补纯函数用例（`Reader.test.ets` 既有 `decodesEscapedHtmlFromWebView` 扩展）；知乎分支按 spike 结论补设备端 ohosTest 套件（本机 `hvigorw test` 因 previewer ENOENT 不可用，以设备端套件为主）。
- **不动**：D14 回填语义、40s 探针梯子（`WebExtractPlanner`）与 `writeOutcome` 身份门控。
- **门禁**：`check_ets_files` + `hvigorw assembleHap`（禁止 `devecocli build`）+ `codelinter -c code-linter.json5` 基线（0 error / 1 warn / 1 suggestion）。
- **风险与未知**：知乎移动版横幅 DOM 形状未取证（类名/结构/是否嵌在正文容器内、是否随版本漂移），设真机 spike 任务前置门控；spike 失败时横幅剔除按已声明限制降级（如实保留现状并记录终局），换行修复独立成立不受门控。
