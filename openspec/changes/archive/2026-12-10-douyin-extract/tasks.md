# Tasks

## 1. 真机 spike：水合验证与数据取证（后续解析任务的门控）

- [x] 1.1 在 `entry/src/main/ets/components/ReadingShell.ets` 加临时抖音探针（dev 专用，onPageEnd 后 `runJavaScriptExt` 探查结构化状态与捕获响应，hilog 分片输出），真机收一条真实抖音短链作品，确认 ArkWeb 内 share 页是否水合并可播放，把水合 JSON 与「可播放/不可播放」结论取证。验证：hilog 形状记录 + 水合样本串落盘待转录为 fixture。
- [x] 1.2 按 spike 结论分叉：水合成功则把样本转录为设备端套件 fixture（内联进测试文件或 ohosTest 资源）并在 `openspec/changes/douyin-extract/design.md` 补一行形状结论；水合失败则在 design.md 记录终局、声明提取需求按已声明限制降级，后续仅保留任务 2（守卫）与任务 6（回归收缩为守卫回归）。验证：design.md 有结论记录、临时探针已删除、`check_ets_files` + `hvigorw assembleHap` 绿。

## 2. 错误壳守卫与抖音短路

- [x] 2.1 `entry/src/main/ets/common/BlockedPage.ets` 增抖音错误壳特征：`BLOCKED_TITLE_MARKERS` 增「在抖音记录美好生活」，`BLOCKED_HTML_MARKERS` 增「请尝试在抖音内观看」；在 `entry/src/ohosTest/ets/test/PlatformIntake.test.ets` 用本机探针已取证的错误壳串断言 `isBlockedPage` 命中，并断言正常讨论该文案的页面不误伤。验证：设备端套件绿 + `check_ets_files` + `hvigorw assembleHap`。
- [x] 2.2 `entry/src/main/ets/repository/FlowRepository.ets` 的 `applyMetadata` 增抖音短路（`PlatformKind.DOUYIN` 直接返回 `MetadataApplyResult.FAILED`，hilog 对齐微博 skip 口径）；在 `entry/src/ohosTest/ets/test/Repository.test.ets` 断言抖音书签 `applyMetadata` 返回 FAILED 且书签行（标题/正文/快照状态）不变、收笺 fail-open 不受影响。验证：设备端套件绿 + `check_ets_files` + `hvigorw assembleHap`。

## 3. 抖音解析器（纯函数 + taskpool service）

- [x] 3.1 新建 `entry/src/main/ets/common/DouyinNote.ets`：输入 spike fixture 捕获串（`aweme_detail` JSON），正则取字段（避开 JSON `as` 断言，桥接串经 `common/WebBridge.ets` 反转义），产出标题（caption 去尾部话题串、`Limits.titleChars` 截断）、caption 原文切段正文、话题标签列表（`text_extra[].hashtag_name`）、视频块字段（封面/时长（毫秒换算，spike 实证 1856200ms=1856.2s）/播放页=作品地址/`videoTitle`）、图集图片块（`media_type` 分叉防御式处理，图片块 URL 升级 https、同图去重）、`status_code≠0` 或无 `aweme_detail` 返回 undefined；新建 `entry/src/ohosTest/ets/test/DouyinNote.test.ets`，用 `assets/aweme-detail-video.json` fixture 断言：视频作品全字段、全话题 caption、无话题作品、空/坏数据不产出。验证：设备端套件绿 + `check_ets_files` + `hvigorw assembleHap`。
- [x] 3.2 新建 `entry/src/main/ets/core/service/DouyinExtractService.ets`（taskpool 4s 超时 + 同步回退，对齐 `XhsExtractService.ets`）与 `douyinStateScript()`（`encodeURIComponent` 过桥、读 `window.__FP_DY_DETAIL` 捕获槽；`common/WebDocument.ets` 落生产版 XHR/fetch 钩子：仅匹配 detail URL、`responseType='json'` 时回退 `JSON.stringify(x.response)`）。验证：`check_ets_files` + `hvigorw assembleHap` 绿。

## 4. 提取分支与标签并入通道

- [x] 4.1 `WebExtractOutcome` 增 `tags: string[]`；`ReadingShell.writeOutcome` 透传；`entry/src/main/ets/repository/FlowRepository.ets` 的 `applyWebExtract` 增 tags 参数并做并集去重合并（幂等、不移除既有标签、无话题不动、与快照写入同一次 rev/dirty/notify）；在 `entry/src/ohosTest/ets/test/Repository.test.ets` 与 `TagSync.test.ets` 断言：话题并入、重复提取幂等、手工标签保留、无话题保持原值、标签随同步记录透传。验证：设备端套件绿 + `check_ets_files` + `hvigorw assembleHap`。
- [x] 4.2 `entry/src/main/ets/components/ReadingShell.ets` 的 `gatherArticle` 增抖音分支：`douyinWorkFromWeb()` 读 `__FP_DY_DETAIL` 捕获槽（经 `douyinStateScript`）、`MAX_WEB_HTML` 尺寸守卫对抖音旁路（对齐 `bilibiliOpus` 先例）、身份门控经 `isSameUrl`/`samePlatformPage`（抖音双域名按作品 id）、解析经 `DouyinExtractService`、`outcome.tags` 填充；手动「阅读」与一键提取共用该分支。验证：`check_ets_files` + `hvigorw assembleHap` 绿 + 真机预验一条抖音书签浏览模式手动「阅读」可出正文。

## 5. 一键提取入口接线

- [x] 5.1 `entry/src/main/ets/common/PlatformLink.ets` 的 `needsVisibleExtract` 增抖音（`PlatformKind.DOUYIN` → true）；`entry/src/ohosTest/ets/test/PlatformLink.test.ets` 增断言：`www.douyin.com/video/<id>`、`www.iesdouyin.com/share/video/<id>`、`v.douyin.com/<code>` 均 true，非平台 URL 行为不变。验证：设备端套件绿 + `check_ets_files` + `hvigorw assembleHap`。
- [x] 5.2 `entry/src/main/ets/components/ReaderView.ets` 的 `webExtractPlatformName` 增抖音分支、空态/操作行文案核对（动态 label 内联 `Text`，勿经带参 `@Builder` 传参）；核对 `DetailContent.ets` 经 `supportsWebExtract` 自动分流后详情空态 CTA 与操作行 label 为「提取正文」、OFF 行早退提示不变。验证：真机目检详情空态/操作行 + `check_ets_files` + `hvigorw assembleHap`。

## 6. 端到端验收与回归

- [x] 6.1 真机全链路验收：分享收一条 `v.douyin.com` 短链 → 无错误正文入库（fail-open、标题兜底）→ 详情「提取正文」→ 回填（标题=清洗 caption、正文段落、视频卡封面/时长、图集作品出图片、话题入标签）→ 视频卡播放跳抖音原生（无原生时 https 兜底）→ 标签页可见话题并参与筛选 → 对同一作品二次提取标签幂等。验证：人工验收逐项记录 + hilog 无未捕获错误。
- [x] 6.2 回归：真机各验一条知乎、微博一键提取不回归，B站视频卡、公众号、小红书抓取不回归；`codelinter -c code-linter.json5` 不新增 error（现状基线 0 error / 1 warn）。验证：回归记录 + codelinter 输出比对基线。
- [x] 6.3 微博移动重定向同帖识别（6.2 真机发现，评审批准并入）：`PlatformLink.platformKeyOf`/`platformTokenOf` 增 `RE_WEIBO_STATUS_TOKEN` 分支——`m.weibo.cn/(?:detail|status)/<mid token>` 重定向形态（token 与 PC `/<uid>/<token>` 形态字符串相等）键入 `weibo:mid:` 命名空间，写回门控与保存侧查重双落点；数字 status id 语义与互不可推导限制不变。验证：设备端套件新用例绿 + 真机微博一键提取 E2E 回填（不再压临时页）+ `check_ets_files` + `hvigorw assembleHap`。

## Workflow follow-up

- 评审通过后归档变更（`/openspec-archive-change`）；归档时按 `openspec/config.yaml` 的 archive 指引把抖音守卫、一键提取、标签并入的速查结论吸收进 `AGENTS.md`。
- 任务 6 的人工验收记录可按仓库惯例转录进 `docs/records/`（只追加）。
