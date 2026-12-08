# Proposal

## Why

微博正文提取（一键「打开并提取」与浏览模式「阅读」共用的注入脚本路径）存在两个内容污染 bug：主帖文字里与链接文字一体的行内 icon 图片（性质同表情）被当成配图收进正文；视频帖的封面被拆成独立图片块显示，而视频卡上本应显示封面的位置变成空白背景——微博播放器的 `<video>` 元素不带 poster 属性，封面只是播放器区域里的一张普通 `<img>`，今天既被当配图收集、又没填进视频块。两者都让快照偏离主帖真实内容。测试链接：`https://weibo.com/2836883273/RuOsB2Kr1?from=feed#comment`。

真机验收取证追加四项事实（第一轮快照实据）：vip 徽章/时间线卡片装饰图经 `h5.sinaimg.cn` 静态 UI 资产域泄漏进配图（真实配图 16/16 在 `wx*.sinaimg.cn`）；wbpro 变体把配图网格与整个播放器嵌在主帖文字容器内；wbpro 播放器浮层文字（「播放视频」、纯时长行、观看数行）随正文一起返回；正文夹杂零宽空格/BOM 污染搜索与高亮。

## What Changes

- 注入脚本 `weiboPostBodyScript()` 的配图收集改为两阶段：第一阶段带「文字容器包含性排除」爬升配图区域（链接 icon、行内表情不再产出为图片块，也不再在爬升第一层短路真实配图），爬升以帖子卡片为界；第二阶段在配图区域无图时回落收集文字容器内的配图（wbpro 变体嵌套配图网格，真机验证）。两条收集路径均封堵 `h5.sinaimg.cn` 静态 UI 资产域。
- 注入脚本的视频封面解析改为「`<video>` poster 属性优先，缺失时回落到播放器区域实际渲染的封面图」；封面候选使用放宽的类名过滤（cover/poster 类标记的是封面而非正文内容），封面扫描不受文字容器排除约束（wbpro 变体整个播放器嵌在文字容器内，真机验证），以播放器区域爬升层数与类名/域门为界。
- `weiboPostDocument()` 在视频存在时按 basename 去重与封面同源的配图，封面只归属视频块，不再同时出现「独立封面图片块 + 空白视频卡」。
- `cleanWeiboPostText()` 清理 wbpro 播放器浮层行（「播放视频」、纯时长行、观看数/播放数行）与零宽空格/BOM（零宽连接符保留，emoji 序列依赖）。
- 桥接返回协议保持既有 4 段式（正文 \u001F 配图 \u001F 封面 \u001F 时长）不变；快照格式、权限、依赖均不变；存量快照不迁移，重新提取即修正。

## Capabilities

### New Capabilities

（无）

### Modified Capabilities

- `platform-link`: 「微博正文只包含主帖」要求细化——主帖文字内的行内图标（h5 UI 资产域与排除类名装饰）MUST NOT 产出为图片块且不得遮挡真实配图，配图区域无图时 SHALL 回落收集文字容器内配图（wbpro 嵌套变体）；视频封面 SHALL 归属视频块封面字段、MUST NOT 重复产出为独立图片块；poster 属性缺失时 SHALL 从播放器区域实际渲染的封面图解析封面，解析不出按封面缺失降级；播放器浮层行与零宽空格/BOM SHALL 在正文清理层剥离。

## Impact

- `entry/src/main/ets/common/WeiboDom.ets`：注入脚本（两阶段收集、h5 封堵、封面回落）与 `weiboPostDocument()` 封面去重、`cleanWeiboPostText()` 浮层行/零宽清理；`parseWeiboPostBody()` 协议解析不动。
- 测试：`entry/src/ohosTest/ets/test/ReaderImage.test.ets`（封面去重、视频帖组装、封面缺失降级用例）、`entry/src/test/LocalUnit.test.ets`（脚本内容断言、浮层行与零宽清理用例）。
- 消费方 `components/ReadingShell.ets` 的 `gatherArticle()` 不需改动（协议未变）；渲染层（`ArticleVideoBlock`/`ArticleImageBlock`）不需改动。
- 无新增权限、无第三方依赖、无快照版本变化；注入脚本在渲染后 DOM 上的实际行为依赖真机验收（已完成）。
