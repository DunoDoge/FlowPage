# Tasks

## 1. 视频块模型与快照编码（G0 基座）

- [x] 1.1 在 `model/Article.ets` 新增 `ArticleBlockType.VIDEO=6`、视频字段（platform/pageUrl/vid/cover/title/duration）与 `ArticleBlock.video(...)` 工厂；验证：`hvigorw assembleHap` 通过 ArkTS 严格模式编译。
- [x] 1.2 调整 `ArticleDocument` 的 `plainText()/charCount()/truncate()` 使 VIDEO 块与 IMAGE 块同样不被计入文字与截断；验证：新增单测断言含视频块文档的字符数、纯文本与截断只按文字计算。
- [x] 1.3 在 `core/service/ArticleCodec.ets` 增加 `FLOWPAGE-ARTICLE-4`、`video\t` 行编解码并按版本头分支解码 V1–V4；验证：单测覆盖 V4 视频块往返、V3 旧串读取无视频且不报错。

## 2. 视频抽取（G0 全平台卡面字段）

- [x] 2.1 在 `core/parser/ArticleExtractor.ets` 识别正文中的 `video`/`iframe`/平台视频容器并产出视频块（无可用播放页地址则丢弃，不误当图片或正文）；验证：单测喂含视频/iframe 的 HTML，断言产出视频块且不混入文字与图片块。
- [x] 2.2 在 `common/PlatformLink.ets` 增加视频页识别与播放页地址构造（B站由 bvid/page 构造 `player.bilibili.com/player.html`，其他平台回填播放页），纯函数实现；验证：单测覆盖 B站 BV/av、分P、非视频页返回空。
- [x] 2.3 B站元数据：`common/BilibiliOpus.ets` 及 B站抽取路径解析匿名 `x/web-interface/view`（bvid/cid/pic/title/duration）与 opus 视频模块补齐视频块字段，抓取失败降级不阻断收笺；验证：单测喂样例 JSON 断言字段解析，失败样例返回空而不抛异常。
- [x] 2.4 其他平台（微博/抖音/小红书/公众号）从渲染 DOM 或既有 SSR 解析取封面与播放页产出卡面字段，缺字段时降级标题卡片；验证：单测覆盖「有封面」「仅标题」两种输入。

## 3. 阅读层视频卡片渲染（G0）

- [x] 3.1 在 `components/ReaderView.ets` 的块渲染增加 VIDEO 分支，展示封面、平台徽标、时长、播放按钮，封面缺失显示占位；保持 `ForEach` 键值包含视频可见字段（cover/title）避免复用旧值；验证：`hvigorw assembleHap` 通过，且代码走查确认两处宿主（沉浸层与内联）都渲染视频块。
- [x] 3.2 视频块点击经新增回调 `onOpenVideo` 上抛（不在 ReaderView 内直接开播放器）；验证：代码走查确认沉浸层与详情栏宿主均接线到 `AppState` 视频查看器意图。

## 4. B站应用内覆盖层播放（G1）

- [x] 4.1 新增 `components/VideoViewer.ets`：ArkWeb 加载 B站播放器，`.userAgent(桌面 UA)`、`mediaPlayGestureAccess(true)`；验证：`hvigorw assembleHap` 通过，代码走查确认 UA 常量不含移动标识。
- [x] 4.2 在 `common/AppState.ets` 增加唯一视频查看器意图与请求对象（openVideo/closeVideo），在 `pages/Index.ets` 叠加第 4 个 `bindContentCover`（置于图片查看器外层），`onDisappear` 回收；验证：`hvigorw assembleHap` 通过，代码走查确认 cover 层级与回调闭包完整。
- [x] 4.3 关闭回收与单实例：关闭或离开时 `WebviewController.onInactive()` + `stop()` + 条件卸载，打开新视频先回收旧实例；验证：代码走查三段回收调用齐全，设备端任务见第 5 组。
- [x] 4.4 非 B站视频卡片回落 `common/OpenExternal.ets` 的 `openExternal()`（原生优先、回落 https）；验证：代码走查确认非 B站分支不进入 VideoViewer。

## 5. 集成验证与设备验收

- [x] 5.1 跑构建与静态检查门禁：`hvigorw assembleHap` 与 `codelinter -c code-linter.json5`，error 为 0；验证：命令输出无 error。
- [x] 5.2 纯函数套件（`entry/src/test` 或设备端 `entry/src/ohosTest`）覆盖快照 V4 往返、视频抽取、播放页构造、B站 JSON 解析全绿；验证：测试运行结果全部通过。（2026-12-07 真机 HUAWEI MateBook Pro：`aa test -m entry_test` 331/331 全绿；LocalUnit `UnitTestArkTS` 编译通过、本机无 previewer 包无法执行，与 AGENTS 记录一致）
- [ ] 5.3 真机验收（需设备）：B站视频卡片点开后在应用内覆盖层播放、不跳应用/移动壳；关闭后音频停止；连续点两个视频无并行音频；重新抓取后卡片下方显示可展开收起的简介，卡片下方与播放层顶栏无标题。验证：真机手动操作记录。

## 6. 视频简介与标题精简

- [x] 6.1 `model/Article.ets` 增 `videoDesc` 字段并扩展 `ArticleBlock.video(...)` 工厂参数；`ArticleCodec` video 行追加第 8 字段 `escape(desc)`，`decodeVideo` 按 `fields.length > 7` 容错读取（不升 V5）；验证：单测覆盖 V4 含简介 8 字段往返、存量 7 字段行读出空简介不报错、V1–V3 旧串读取无回归。
- [x] 6.2 `BilibiliMetadata` 把 `desc` 传入视频块，`unescapeJson` 扩展 `\n`/`\t`/`\r`/`\uXXXX` 反转义；验证：单测喂含 `\n` 与 `\uXXXX` 的样例 JSON 断言简介还原为原文字符。
- [x] 6.3 `ReaderView` `ArticleVideoBlock` 删除封面下方标题，卡片下方新增简介展开/收起（默认收起限行省略；`measureTextSize` 全文 vs `maxLines=3` 双测判定截断，仅截断时显示展开入口，展开全文 + 收起入口，未截断自动收起；空/纯空白简介整块不渲染）；验证：`check_ets_files` / `hvigorw assembleHap` 通过，代码走查确认展开收起入口齐全且不进字符统计。
- [x] 6.4 `VideoViewer` 顶栏删除标题 chip，仅保留关闭入口；验证：构建通过，设备端复验并入 5.3。

## Workflow follow-up

- 本机 SDK 缺 previewer 包：`hvigorw test` 编译通过（UnitTestArkTS Finished）但执行停在 `previewer/common/bin ENOENT`，ohosTest 套件构建通过但无设备可跑；纯逻辑已由 Node harness 20/20 佐证。previewer 包或设备就绪后跑 5.2 全绿再勾选。
- 设备到位后执行 5.3 真机验收并把结果补入记录。
- 项目评审满足后归档该变更并校验归档结果。