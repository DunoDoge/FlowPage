# Proposal

## Why

正文阅读目前只呈现文字与图片，视频内容（B站、微博、抖音、小红书、公众号等）在快照里被当作垃圾丢弃，用户收下的视频链接打开后只剩标题或空白，图文之外的媒体消费在应用内断链。先建立视频块并优先让 B站（唯一有稳定官方嵌入播放器的平台）能在应用内真播，是补全阅读体验、又不必自研播放内核的最小切口。

## What Changes

- 新增正文视频块：抽取层识别页面内视频（平台播放页 / 嵌入信息），产出带平台标识、播放页地址、封面、标题、时长的视频块；快照从 `FLOWPAGE-ARTICLE-4` 起编码视频块，旧版本快照保持可读、视频退化为无块。
- 视频块与图片块同语义：不计入正文字符数、纯文本输出、摘要与搜索索引，不因视频块提前截断文字。
- 阅读层新增视频卡片渲染（封面 + 平台徽标 + 时长 + 播放按钮），全平台可用。
- **B站应用内播放（G1）**：点视频卡片在应用内覆盖层用 ArkWeb 加载 B站官方外链播放器真播，强制桌面 UA 避免跳移动壳，播放内核完全复用官方页面，不自研视频解码。
- 覆盖层关闭回收：停媒体、停加载、卸载实例，全局同一时刻仅一个播放实例，避免音频叠加。
- 非 B站平台本期不内嵌，视频卡片回落到「外部打开」（原生 App 优先，回落 https）。

## Capabilities

### New Capabilities
- `reader-video`: 正文视频块从抽取、快照编码到阅读渲染的能力契约，以及 B站应用内覆盖层播放与关闭回收的持久行为。

### Modified Capabilities
- `reader-images`: 正文快照格式要求由 `FLOWPAGE-ARTICLE-3` 扩展到 `FLOWPAGE-ARTICLE-4`，明确视频块与图片块共用「不计字符、不参与搜索/摘要、旧版本可读」的兼容语义。

## Impact

- 数据模型：`entry/src/main/ets/model/Article.ets` 新增视频块类型与字段。
- 快照编解码：`entry/src/main/ets/core/service/ArticleCodec.ets` 升版本、加 `video` 行。
- 抽取：`entry/src/main/ets/core/parser/ArticleExtractor.ets` 识别平台视频元素；B站元数据经 `common/BilibiliOpus.ets` 与匿名 `x/web-interface/view` 补齐；`common/PlatformLink.ets` 负责视频页识别与播放页地址构造。
- 渲染：`entry/src/main/ets/components/ReaderView.ets` 增加视频块分支；新增 `components/VideoViewer.ets` 覆盖层播放器。
- 应用壳：`pages/Index.ets` 叠加第 4 个 `bindContentCover`；`common/AppState.ets` 增加视频查看器意图与请求对象（与图片查看器同构）。
- 无新增权限（复用 `INTERNET`）、无第三方运行时依赖；无设备时以纯函数单测覆盖 URL 构造与快照编解码，内嵌播放需真机验收。