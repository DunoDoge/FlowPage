# Tasks

## 1. 小红书纯解析器

- [x] 1.1 新增 `entry/src/main/ets/common/XhsNote.ets`：定位 `"data":{"noteData":{`，用平衡花括号扫描取出对象，提取 `title`、`desc`、`noteId`、`imageList`，完成 `\n`、`\uXXXX`、`\"`、`\\`、`\/` 反转义；校验 `noteId` 与 URL 中的笔记 id 一致。验证：新增 `entry/src/test/XhsNote.test.ets`，覆盖正常笔记、安全页无 noteData、noteId 不匹配、转义字符；`check_ets_files` + `hvigorw assembleHap`。
- [x] 1.2 在 `XhsNote.ets` 增加正文构建：`desc` 清洗（整行话题剥离、行内 `[话题]#` 去标记、开头重复标题去掉）+ `imageList` 图片块（`http` 升 `https`、去重、上限 100）。验证：单测断言只有笔记内容、无 chrome、纯图片笔记仍有 blocks、图片 URL 升级与去重；`check_ets_files` + `hvigorw assembleHap`。
- [x] 1.3 在 `entry/src/main/ets/common/PlatformLink.ets` 增加小红书取正文 URL 纯函数：从 `explore`/`discovery/item` 提取 note id 与 `xsec_token`，返回 `https://www.xiaohongshu.com/discovery/item/<id>?xsec_token=…`，忽略 `app_platform` 等其余参数。验证：单测覆盖 `explore` 改写、`discovery/item` 保持、缺 token、非笔记路径原样返回；`check_ets_files` + `hvigorw assembleHap`。
- [x] 1.4 在 `entry/src/main/ets/common/BlockedPage.ets` 补充小红书安全页 HTML 标记 `xhs_sec_server`、`当前内容仅支持在小红书 APP 内查看`。验证：`entry/src/test/BlockedPage.test.ets` 增加命中/不命中用例；`check_ets_files` + `hvigorw assembleHap`。

## 2. MetadataService 接线

- [x] 2.1 `entry/src/main/ets/core/service/MetadataService.ets` 增加小红书分支：请求取正文 URL，解析 `parseXhsNote`，写入 `title`、`description`、`coverUrl`、`article`；小红书页面不调用通用 `ArticleExtractor`。验证：抽出可测的小红书结果填充函数并加单测；`check_ets_files` + `hvigorw assembleHap`。
- [x] 2.2 无 `noteData` / 安全页 / HTTP 失败时：不写正文快照、不覆盖既有标题正文，返回失败或空结果；补充 hilog 输出 URL 与原因。验证：单测覆盖无 noteData 与 blocked 分支；设备日志可见 `xhs note missing`；`check_ets_files` + `hvigorw assembleHap`。
- [x] 2.3 `includeSnapshot=false`（自动快照关闭）时仍解析标题/描述/封面，但不构建正文快照。验证：单测覆盖 `includeSnapshot=false` 不产生 blocks、标题仍写入；`check_ets_files` + `hvigorw assembleHap`。

## 3. 可见 Web「阅读」路径

- [x] 3.1 `entry/src/main/ets/components/ReadingShell.ets` 的 `gatherArticle` 增加小红书分支：从可见 HTML 调用 `parseXhsNote(html, platformTokenOf(entry.bookmark.url))`，成功则用 noteData 构建 article，失败则 `ready=false`，不回退通用 `ArticleExtractor`。验证：抽出可测的 outcome 构造 helper 并单测；`check_ets_files` + `hvigorw assembleHap`。
- [x] 3.2 `WebExtractOutcome` 增加 `title` 字段，`writeOutcome` 与 `pushTransientReader` 优先使用解析出的 noteData.title，使 `applyWebExtract` 的泛化标题修复在可见 Web 路径生效。验证：单测覆盖 outcome 携带标题；`check_ets_files` + `hvigorw assembleHap`。
- [x] 3.3 `entry/src/main/ets/common/PlatformLink.ets` 的 `samePlatformPage` 加入小红书：按 `platformKeyOf` 的 note id 判同一页，允许 live URL 带分享参数/路径漂移时回填。验证：`entry/src/test/PlatformLink.test.ets` 增加同 note id 不同参数、不同 note id 的用例；`check_ets_files` + `hvigorw assembleHap`。
- [x] 3.4 确认 `ReadingShell.gatherArticle` 对小红书不再走通用 extractor。验证：代码检索确认小红书分支在通用分支之前返回；`check_ets_files` + `hvigorw assembleHap`。

## 4. 标题修复与旧数据自愈

- [x] 4.1 `entry/src/main/ets/repository/FlowRepository.ets` 的 `applyMetadata` 增加小红书泛化标题修复：当前标题为空、域名、`小红书`、` - 小红书` 时用新标题替换；用户标题保留。验证：抽出纯判断函数并加单测，覆盖四种泛化值与用户标题；`check_ets_files` + `hvigorw assembleHap`。
- [x] 4.2 确认重新抓取或重新「阅读」成功后覆盖旧脏快照并按既有规则清理阅读位置。验证：设备端对一条旧小红书书签分别走「重新抓取」与浏览器「阅读」，快照替换、正文无标题/chrome；`check_ets_files` + `hvigorw assembleHap`。

## 5. 集成验收与事实回写

- [x] 5.1 真机/模拟器验收：分享一条带 `xsec_token` 的正常笔记，确认标题/正文/图片正确且无页面装饰；用 `explore` 链接验证仍能取正文；用无 token 或安全页链接验证不写垃圾快照、既有标题不变；用纯图片笔记验证图片块；用旧脏书签验证重新抓取覆盖。
- [x] 5.2 可见 Web 验收：对同一条笔记在阅读层浏览器点「阅读」，确认推荐 swiper/「打开App查看更多」/评论 CTA 不进入快照；用带分享参数的 live URL 验证仍能回填。
- [x] 5.3 更新 `AGENTS.md` 平台链接收笺条：补充小红书 SSR `noteData` 解析、抓取地址 `discovery/item + xsec_token`、自动抓取与可见 Web 均不走通用 `ArticleExtractor`、无 noteData 不写快照、`samePlatformPage` 覆盖小红书。验证：`grep` 检查新增事实与代码一致。
- [x] 5.4 全量校验：`openspec validate xhs-note-body --strict`、`codelinter -c code-linter.json5`、`hvigorw assembleHap` 全部通过；确认未使用 `devecocli build`。

## 6. 审查修复（2026-12-06）

- [x] 6.1 新增 `core/service/TaskRunner.ets`、`core/service/XhsExtractService.ets`、`core/parser/XhsExtractTask.ets`，把 XHS 解析移入 taskpool（4s 超时 + 同步回退），并让 `ArticleExtractService` 复用 `TaskRunner`。验证：`check_ets_files` + `hvigorw assembleHap`。
- [x] 6.2 新增 `PlatformLink.xhsPageIdentity` 统一短链/note id 候选；`MetadataService` 与 `ReadingShell` 共用；移除 `samePlatformPage` 的 XHS 短链短路，短链书签可见 Web 不回填。验证：单测 + `check_ets_files` + `hvigorw assembleHap`。
- [x] 6.3 `XhsNote.parseImages` 改为按 `imageList` 顶层对象逐个取 URL（`url,traceId` → `height,width,url` → 对象内首个 `url`），覆盖 `url,width,height` 无 `traceId` 的真实形态。验证：新增字段顺序 fixture 单测；`check_ets_files` + `hvigorw assembleHap`。
- [x] 6.4 新增 `canReplaceMetadataTitle`，消除 `FlowRepository.applyMetadata` / `applyWebExtract` 的重复标题判断。验证：单测 + `check_ets_files` + `hvigorw assembleHap`。
- [x] 6.5 更新 `docs/wiki/03-data-layer.md` 与 `docs/wiki/04-sync-and-services.md` 的标题规则和小红书 SSR/短链说明。验证：内链与事实 `grep` 校对。
- [x] 6.6 扩展 `XhsNote.test.ets`、`PlatformLink.test.ets` 覆盖短链候选、短链不回填、图片字段顺序、标题判断。验证：`hvigorw test` 编译（运行受 previewer 缺失限制）。
- [x] 6.7 真机回归：重装构建后对短链书签重新抓取，确认标题/正文/全部图片正确、无 chrome；确认可见 Web 短链只临时展示不回填。验证：设备快照与 DB 标题。

## Workflow follow-up

- 实现与验收完成后归档该 change，并确认归档后的 `openspec/specs/platform-link/spec.md` 包含小红书正文需求。
