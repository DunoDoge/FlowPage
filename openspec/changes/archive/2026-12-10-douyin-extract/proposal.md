# Proposal

## Why

抖音书签的正文始终是错误壳文案「抱歉出错了 请尝试在抖音内观看 打开抖音」，标题落在口号「在抖音记录美好生活……」上——根因已实证：`www.iesdouyin.com/share/video/<id>` 对裸 HTTP 客户端返回 200 的 SSR 错误壳（无 og 元数据、`_ROUTER_DATA` 仅含请求上下文、正文即错误文案），该壳不被「登录与访客拦截页」守卫识别，被当成正常页面抽取入库；且抖音裸 HTTP 在所有方向终局不可达（www 页下发 `bytedacrawler` JS 质询、share 页无作品数据、爬虫 UA 被 302 走），与知乎 EdgeOne 同形。抖音已是收笺平台集一等公民，仓库已有两度同型解法（知乎/微博的可见 Web 一键提取），现在补齐抖音是顺势收口，也让「收藏一条抖音」从必产垃圾正文变为可用。

## What Changes

- **抖音错误壳纳入拦截页识别**：`isBlockedPage` 增加抖音错误壳特征（「抱歉出错了」「请尝试在抖音内观看」及口号标题），命中按抓取失败处理；`applyMetadata` 对抖音短路跳过必败的裸抓取（对齐微博访客墙短路先例）；fail-open 收笺语义不变。
- **抖音加入可见提取路径**：`needsVisibleExtract` 覆盖抖音；详情空态与操作行出「打开并提取」，在阅读层同一个可见 Web 实例内加载作品页并做结构化提取（对齐知乎/微博一键提取家族）。
- **结构化提取产出作品内容**：从页面水合后的结构化数据（`_ROUTER_DATA` 假设面，含真机 spike 验证任务）解析出标题（caption 清洗）、正文（caption 原文）、视频块（封面/时长/播放页，沿用 reader-video 既有的非 B站 卡片契约）、图集作品的图片块。
- **抖音话题标签提取为书签标签**：caption 的话题标签（结构化 `text_extra`）合并进 `Bookmark.tags`（与用户既有标签去重合并，重复提取幂等），经既有标签路径参与筛选与同步。
- **视频播放沿用既有契约**：视频卡经 `openVideoBlock` 按非 B站 路由 `snssdk1128://aweme/detail/{id}` 原生优先、https 兜底，不新增播放器。

不做：抖音应用内播放浮层（无官方可嵌入播放器）、`play_addr` 直连播放（签名时效地址，勿持久化）、其他平台的话题标签提取（解析缝按平台可扩展设计，抖音先行）。

## Capabilities

### New Capabilities

- `platform-tags`：平台内容的话题标签提取为书签标签——标签合并语义（并入用户既有标签、去重、重复提取幂等）、caption 原文保留、经既有标签路径同步与筛选。抖音为首个平台，微博/小红书后续按同一需求家族扩展。

### Modified Capabilities

- `platform-link`：
  - 修改「登录与访客拦截页不算抓取成功」——识别清单增加抖音错误壳特征，错误文案不再入标题/描述/正文；
  - 新增「抖音作品一键提取」需求——可见 Web 内结构化提取，产出标题/正文/视频块/图集图片块，失败如实提示，对齐知乎/微博一键提取的行为骨架。

## Impact

- **代码**：`common/BlockedPage.ets`、`common/PlatformLink.ets`（`needsVisibleExtract`）、`core/service/MetadataService.ets` 与 `repository/FlowRepository.ets`（`applyMetadata` 抖音短路）、新增 `common/DouyinNote.ets` 解析纯函数与配套 taskpool service、`components/ReadingShell.ets`（抖音探针与提取分支、标签透传）、`FlowRepository.applyWebExtract`（标签合并）、`components/ReaderView.ets` / `DetailContent.ets` 文案分支。
- **测试**：`PlatformIntake.test.ets`（守卫）、`PlatformLink.test.ets`（needsVisibleExtract）、`WebExtractPlanner.test.ets`（探针判定，如有纯函数改动）、新增抖音解析套件与 `TagSync.test.ets` 扩展；解析纯函数走设备端 `hvigorw test` 不可用时的 ohosTest 路径。
- **数据与同步**：无数据库迁移（tags 既有表）、无新权限、无新第三方依赖；标签经既有 `Bookmark.tags` 同步字段随 WebDAV 透传。
- **风险与未知**：ArkWeb 内 share 页是否完成水合（JS 拉取作品数据并渲染）为关键未知，设真机 spike 任务前置门控；spike 失败则提取需求按已声明限制降级为如实失败，守卫修复不受影响独立成立。
