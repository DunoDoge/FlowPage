# Proposal

## Why

书签的正文快照只保留文字，正文图片在抽取阶段被整体丢弃。公众号长截图、微博九宫格、知乎图解这类以图为主的文章，收下后只剩文字骨架，离线阅读价值大打折扣。图片是「图文阅读体验」缺的最后一块，且快照不参与同步、图片天然只存本机，现在补上与本地优先的定位一致。

## What Changes

- **抽取**：通用站点与公众号的 HTTP 抽取路径识别正文图片，优先取懒加载真实地址（`data-src`/`data-original`/`data-actualsrc`/`srcset`，`src` 兜底），相对地址按文档基址解析，过滤追踪像素、emoji 与装饰图标；知乎沿用浏览器「打开并提取」的渲染后 DOM，走同一抽取器。微博注入脚本契约从「返回纯文本」改为「返回文本 + 图片列表」，图片与文本取自同一个正文节点。
- **数据格式**：快照升级为 `FLOWPAGE-ARTICLE-3`，新增图片块（地址、替代文本、原生宽高）。存量 V1/V2 快照保持只读兼容、不做批量迁移——重新抓取或「打开并提取」一次后才有图。
- **本地缓存**：正文图片在首次进入阅读视口时才下载（并发上限 3，带文章页 Referer 与平台 UA），落盘到书签专属目录，之后离线可读；目录随快照同生命周期清理。
- **阅读渲染**：阅读层渲染本地图片；有原生宽高时先按比例占位，避免加载后跳版；下载失败显示可点重试的占位块，不阻塞文字。图片块不参与搜索、摘要与字符截断。
- **全屏查看器**：全屏看图、双指与双击缩放、超长图上下滚动、左右切换本篇图片、长按保存到相册（系统创建对话框，不新增权限）、分享单张图片。
- **设置**：新增「阅读时加载图片」开关，默认开启，文案如实说明图片会从原站下载并只存本机。
- **非目标**：清单与卡片中的封面图展示；仅 Wi-Fi 下载策略；图片跨设备同步；快照批量迁移。

## Capabilities

### New Capabilities

- `reader-images`: 正文图片从抽取、快照编码、视口懒下载与本地缓存、阅读层渲染与占位、全屏查看与保存分享，到随快照清理的完整行为契约。

### Modified Capabilities

无。分享与设置是新增通道/开关，既有能力规格的既有要求不被改写。

## Impact

- 模型与编解码：`entry/src/main/ets/model/Article.ets`、`entry/src/main/ets/core/service/ArticleCodec.ets`。
- 抽取：`entry/src/main/ets/core/parser/ArticleExtractor.ets`；微博契约在 `entry/src/main/ets/common/WeiboDom.ets`，调用侧 `entry/src/main/ets/components/ReadingShell.ets`。
- 缓存与清理：新增图片下载/缓存服务；`entry/src/main/ets/core/service/SnapshotStore.ets` 与 `entry/src/main/ets/repository/FlowRepository.ets` 的删除、过期清理、清空三处钩子。
- 阅读与查看器：`entry/src/main/ets/components/ReaderView.ets`（含全屏查看层）。
- 设置与分享：`entry/src/main/ets/pages/SettingsPage.ets`；`entry/src/main/ets/common/ShareOut.ets` 或同级图片分享工具。
- 不涉及：RDB 表结构、WebDAV 同步协议、模块权限清单（仍仅 `ohos.permission.INTERNET`，相册保存走系统创建对话框）。
