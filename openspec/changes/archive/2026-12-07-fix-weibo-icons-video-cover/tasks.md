# Tasks

## 1. 注入脚本与组装修复（entry/src/main/ets/common/WeiboDom.ets）

- [x] 1.1 `weiboPostBodyScript()` 的配图收集改为两阶段：第一阶段 `collect()` 带文字容器包含性排除（`node.contains(img)` 即跳过）沿祖先爬升（≤4 层、文本护栏、帖子卡片为界），行内 icon/表情不再进入配图收集，也不再在爬升第一层短路真实配图；第二阶段在配图区域无图时回落 `collect(node,false)` 收集文字容器内配图（wbpro 变体嵌套配图网格，真机验证发现后补）；验证：`check_ets_files`（entry/src/main/ets/common/WeiboDom.ets）无 error、`hvigorw assembleHap` 通过，脚本内容断言见 2.2。
- [x] 1.2 `weiboPostBodyScript()` 视频封面解析：poster 属性非空沿用既有路径；为空时从 `<video>` 元素向上（限 ≤5 层并沿用文本长度护栏、卡片为界）扫描播放器区域实际渲染的封面图——**不设文字容器包含性排除**（wbpro 变体整个播放器嵌在文字容器内，真机验证），跳过 emoji/emoticon/avatar/portrait/qrcode 类与 h5 域，cover/poster 类（子串匹配）优先，取首个 http(s) 地址写入封面段；桥接协议保持 4 段式不变；验证：`check_ets_files` + `hvigorw assembleHap` 通过。
- [x] 1.3 `weiboPostDocument()` 封面去重：`willRenderVideo`（`hasVideo` 且有 play page）且 `videoPoster` 非空时，丢弃 basename（路径末段小写、去 query/hash）与封面一致的配图块，封面只归属视频块；验证：`check_ets_files` + `hvigorw assembleHap` 通过，设备端用例见 2.1。
- [x] 1.4 静态 UI 资产域排除（真机验收取证后新增，design.md 决策 6）：`isPic` 与封面回落候选均封堵 `h5.sinaimg.cn`（vip 徽章/时间线卡片装饰图域，验收快照实据 `vip_7.png`/`vvip_2.png`/`timeline_card_small_*`；真实配图 16/16 在 `wx*.sinaimg.cn`）；验证：`check_ets_files` + `hvigorw assembleHap` 通过，脚本片段断言见 2.4。
- [x] 1.5 wbpro 播放器浮层行与零宽字符清理（真机验证发现后新增，design.md 决策 7）：`cleanWeiboPostText()` 剥离「播放视频」精确行、纯时长行与观看数/播放数行（模块级正则）、零宽空格/BOM（零宽连接符保留）；验证：`check_ets_files` + `hvigorw assembleHap` 通过，LocalUnit 用例见 2.5。

## 2. 测试用例（解析/组装回归 + 脚本断言）

- [x] 2.1 `entry/src/ohosTest/ets/test/ReaderImage.test.ets` 新增用例：封面与配图同图不同尺寸档（orj360 vs mw2000）与跨 sinaimg 子域时按 basename 去重；poster 属性存在时视频块封面取 poster 不回归；无视频时配图不去重；封面段来自播放器封面图的合成串解析与视频块组装；封面全不可得时视频块照常产出、封面空、提取不失败；验证：设备端 ohosTest 构建安装后 `aa test` 该套件通过。
- [x] 2.2 `entry/src/test/LocalUnit.test.ets` 增加脚本内容断言：`weiboPostBodyScript()` 含文字容器包含性排除关键片段（`node.contains(img)`）、容器内回落（`collect(node,false)`）、卡片边界（`woo-panel-main`）与封面回落（`coverImgOf(video.el)`）关键片段，且既有 `feed_list_content` 选择器断言保留；验证：`hvigorw test`（本机缺 previewer 包时以编译通过为准）。
- [x] 2.3 既有微博用例回归：`parsesWeiboVideoTailWithPosterAndDuration`、`appendsWeiboVideoBlockWithPlayPage`、`keepsVideoOnlyWeiboPostPlayableWithoutPageUrl` 等行为不变（协议与解析未动，仅 images 可能被去重）；验证：设备端套件运行全绿。
- [x] 2.4 `entry/src/test/LocalUnit.test.ets` 补 `h5.sinaimg.cn` 域封堵片段断言；验证：编译通过（本机缺 previewer 包时以编译通过为准）。
- [x] 2.5 `entry/src/test/LocalUnit.test.ets` 补浮层行过滤（播放视频/纯时长/观看数）与零宽空格/BOM 剥离（连接符保留）用例；验证：编译通过（本机缺 previewer 包时以编译通过为准）。

## 3. 门禁与真机验收

- [x] 3.1 全量门禁：`check_ets_files`（WeiboDom.ets 及依赖方 ReadingShell.ets）、`hvigorw assembleHap`、`codelinter -c code-linter.json5` 均 0 error；验证：命令输出。
- [x] 3.2 设备端套件全绿：ohosTest 构建 + `hdc install` + `aa test`（21 套件全量），新增用例与既有微博用例同轮通过；验证：测试结果全绿。
- [x] 3.3 真机验收（测试链接 `https://weibo.com/2836883273/RuOsB2Kr1?from=feed#comment`）：微博书签「打开并提取」后正文不含链接 icon 图片块；视频卡显示封面、无独立封面图片块；另验一条纯图文微博（行内 icon 不进正文、真实配图齐全不减少）；验证：真机手动记录。若 icon 仍残留，dump 渲染 DOM 定位其实际容器/类名，按 design.md 决策 1 的备选方案迭代后再验。
  - 第一轮验收结论（12-07 21:06-21:07 快照取证）：验收设备（本机 PC，127.0.0.1:37565）当时运行的是 11-30 安装的旧包——当日修复仅装至手机（2YB0224508009888），验收实际跑了未含修复的代码；两条症状与旧代码行为完全吻合（vip 徽章经 `h5.sinaimg.cn` 域检查漏入 + 封面仅读 poster 属性无回落）。同轮取证确认静态资产域泄漏为新旧构建共有的既有缺陷（12-06 旧快照同样泄漏 `timeline_card_small_*`），已按决策 6 补修（任务 1.4）。第二轮验收待新包装入本机 PC 后重做。
  - 第二轮验收结论（12-07，修复后构建重装本机 PC，用户真机确认）：行内 icon/vip 徽章不再进入正文图片块（h5 封堵生效）；视频卡显示封面、无独立封面图片块（封面回落 + basename 去重生效）；纯图文微博真实配图齐全。问题关闭。

## Workflow follow-up

- 评审满足后归档该变更（openspec archive），归档时把「两阶段配图收集（容器内回落）」「封面 poster 优先 + 播放器封面图回落」「h5 静态资产域封堵」结论吸收进 AGENTS.md 微博条目。
