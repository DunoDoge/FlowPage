# Tasks

## 1. B站 opus 纯解析器

- [x] 1.1 新增 `entry/src/main/ets/common/BilibiliOpus.ets`：以 `"module_content":{"paragraphs":[`（或唯一 `MODULE_TYPE_CONTENT` 标记）为锚做平衡括号扫描，读取每个 `para_type`；`1` 取文本、`2` 取图片、`6` 及未知类型跳过。验证：新增 `entry/src/test/BilibiliOpus.test.ets` 覆盖文本段/图片段/链接卡段；`check_ets_files` + `hvigorw assembleHap`。
- [x] 1.2 在解析器中实现文本节点拼接与反转义：按顺序取 `word.words` 与 `rich.text`，反转义 `\n`、`\r`、`\t`、`\uXXXX`、`\"`、`\\`；拼接后按空行（`\n{2,}`）切段落，段内单 `\n` 保留。验证：单测断言字面 `\n` 不残留、空行切段、段内换行保留；`check_ets_files` + `hvigorw assembleHap`。
- [x] 1.3 在解析器中实现图片块：取 `pic.pics[].url`，`http://` 升级 https、按 URL 去重、带上 `width`/`height`、上限 100。验证：单测覆盖多图、`\u002F` 反转义、去重与上限；`check_ets_files` + `hvigorw assembleHap`。
- [x] 1.4 兼容 www 与 m 两种状态根：解析入口只锚定 `paragraphs`，不依赖 `detail` 根；提供把 `detail`/`opus.detail` 统一为 `detail` 的纯辅助。验证：单测分别喂入两种根样本均得到同一正文；`check_ets_files` + `hvigorw assembleHap`。

## 2. taskpool 解析服务

- [x] 2.1 新增 `entry/src/main/ets/core/parser/BilibiliOpusExtractTask.ets` 与 `entry/src/main/ets/core/service/BilibiliOpusExtractService.ets`，复用 `TaskRunner`（4s 超时 + 同步回退），跨线程只传字符串/`ArticleCodec` 结果。验证：`check_ets_files` + `hvigorw assembleHap`。
- [x] 2.2 为解析服务补单测入口（同步回退路径可取到正文），确认大文本不阻塞 UI 线程的调用形态与 `ArticleExtractService` 一致。验证：`entry/src/test` 单测 + `check_ets_files` + `hvigorw assembleHap`。

## 3. 自动抓取接线

- [x] 3.1 在 `entry/src/main/ets/common/PlatformLink.ets` 增加 opus 路径识别辅助（`path` 以 `/opus` 开头），并补 `platformKeyOf`/`samePlatformPage` 对 `/opus/<id>` 的用例。验证：`entry/src/test/PlatformLink.test.ets`；`check_ets_files` + `hvigorw assembleHap`。
- [x] 3.2 在 `entry/src/main/ets/core/service/MetadataService.ets` 增加 opus 分支：裸 HTTP 取 SSR 后调用解析服务，`includeSnapshot` 时写 `result.article`，并从正文补 `description`；无 `MODULE_TYPE_CONTENT` 时 `success=false`、不写正文。验证：抽出可测的结果填充函数并单测；`check_ets_files` + `hvigorw assembleHap`。
- [x] 3.3 在 `entry/src/main/ets/repository/FlowRepository.ets` 的 `applyMetadata` 调整 `bilibiliVisible`：opus 解析出正文块且自动快照开启时按普通快照写 DONE，解析不出时维持延迟并保留「打开并提取」。验证：单测覆盖写快照/延迟两分支；`check_ets_files` + `hvigorw assembleHap`。

## 4. 可见 Web 复用解析

- [x] 4.1 把 `entry/src/main/ets/common/WeiboDom.ets` 的桥接反转义抽成共享纯函数（如 `entry/src/main/ets/common/WebBridge.ets` 的 `decodeBridgeString`），微博改用它。验证：微博现有 `WeiboDom` 单测仍通过；`check_ets_files` + `hvigorw assembleHap`。
- [x] 4.2 在 `entry/src/main/ets/components/ReadingShell.ets` 的 `gatherArticle` 增加 opus 分支：`runJavaScriptExt` 取 `JSON.stringify(window.__INITIAL_STATE__?.detail ?? window.__INITIAL_STATE__?.opus?.detail)`，桥接反转义后交给同一解析器；解析出正文块即 `ready`，否则继续走现有通用 HTML 路径。验证：抽出可测的 outcome 构造 helper 并单测；`check_ets_files` + `hvigorw assembleHap`。
- [x] 4.3 确认可见路径不读 `document.body.innerHTML` 找状态、解析失败回退通用抽取、失败不覆盖既有快照。验证：代码检索 + `check_ets_files` + `hvigorw assembleHap`。

## 5. 集成验收与事实回写

- [x] 5.1 真机/模拟器验收：分享 `https://b23.tv/ItWxuNR` 一类 opus，确认自动写入正文，无相册工具栏、无关联游戏卡，段内换行与空行分段正确，图片按 JSON 原始地址加载。验证：设备快照与阅读页目检。
- [x] 5.2 可见 Web 验收：对同一条在阅读层点「阅读/打开并提取」，确认 `window.__INITIAL_STATE__` 路径生效、噪声不进入快照、渲染脚本已移除仍可提取。验证：设备阅读页与 hilog。
- [x] 5.3 失败回退验收：对一条 `t.bilibili.com` 老动态触发抓取，确认不写垃圾快照、既有正文不变、仍可「打开并提取」。验证：设备操作 + hilog。
- [x] 5.4 存量自愈验收：对一条历史脏 B站动态快照重新抓取/重新「阅读」，确认被新解析结果覆盖。验证：设备快照文本。
- [x] 5.5 更新 `AGENTS.md` 平台链接收笺条：补充 opus SSR `__INITIAL_STATE__.detail.modules` 解析、`para_type:6` 跳过、自动抓取/可见提取共用解析、换行反转义、`t.bilibili.com` 回退限制。验证：`grep` 校对新增事实与代码一致。
- [x] 5.6 全量校验：`openspec validate bilibili-opus-body --strict`、`codelinter -c code-linter.json5`、`hvigorw assembleHap` 全部通过；确认未使用 `devecocli build`。

## Workflow follow-up

- 实现与验收完成后归档该 change，并确认归档后的 `openspec/specs/platform-link/spec.md` 包含 B站 opus 正文三段需求。
