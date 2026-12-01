# Proposal

## Why

用户实测：知乎、微博书签在详情页点「提取正文」（一键提取）时，界面一直停在「正在翻出正文…」直到约 20 秒超时失败；而同一条书签点「打开原文 → 阅读」两平台都能成功提取正文。

根因是当前一键提取另起了一个**独立的隐藏 Web 实例**（全窗、1% 不透明度、`enabled(false)`），它与用户已验证可行的可见阅读层 Web 是两套会话：该隐藏实例在设备上从未完成页面加载（就绪探测的 `innerHTML` 长度始终低于 2KB），也不共享可见 Web 已通过的渲染、质询与访客/登录态。即"不打开浏览器也能提取"这条唯一差异点，正是它拿不到正文的原因。

既然连接可见 Web 才是被实测证明可行的路径，就应让一键提取复用可见 Web 会话，而不是继续在没有证据支撑的隐藏实例上打补丁。

## What Changes

- **BREAKING**：一键提取不再"后台静默、全程不打开浏览器页、不切换阅读页"。触发后，系统在阅读层的可见 Web 打开该书签 URL（若尚未打开），页面就绪后在**同一 Web 实例**内提取正文并复用既有 `writeOutcome`：平台身份一致时回填书签快照并原地阅读，身份不一致时压入临时阅读页；成功后直接看到带正文的阅读页，失败则留在浏览器态并如实提示，既有快照不变。
- 移除独立的隐藏 Web 加载器（`HeadlessExtractor`）及其在 `Index` 根栈的条件挂载；`AppState` 的一键提取状态由"隐藏运行 + 世代"简化为一个"待提取"意图标记。
- 知乎与微博共用同一个可见会话提取入口：微博沿用渲染后主帖文本（`WeiboDom`）与平台身份门控，知乎沿用 HTML 正文抽取；两者都优先回填快照，身份不符才进临时阅读页。
- 保留"自动快照关闭时不启动"与"失败回落手动路径"语义；失败提示文案与进行中反馈延续现状。

## Capabilities

### New Capabilities

无。

### Modified Capabilities

- `platform-link`: 「知乎正文一键提取」需求改为「平台正文一键提取（知乎/微博）」——提取载体从独立隐藏渲染改为阅读层可见 Web 会话，取消"不打开浏览器、不切换阅读页"的约束，明确失败留在浏览器态提示、成功后进入阅读态。

## Impact

- 组件：`components/HeadlessExtractor.ets`（移除或改造）、`components/ReadingShell.ets`（新增"打开并自动提取"入口，复用既有 `extractFromWeb`）、`components/DetailContent.ets`（入口改为触发可见会话提取）、`pages/Index.ets`（移除隐藏挂载）。
- 状态：`common/AppState.ets` 的 `requestHeadlessExtract` / `headlessRunning` / `headlessGeneration` / `headlessBookmarkId` 语义简化。
- 判定：`common/WebExtractPlanner.ets` 的就绪/超时判定收敛到阅读层就绪检测。
- 保留（并在本次加固 `cleanWeiboPostText` 的去引号/段落保留）：`common/WeiboDom.ets`、`ArticleExtractor`、`FlowRepository.applyWebExtract`、`common/PlatformLink.ets` 的 `samePlatformPage`。
- 文档：`AGENTS.md` 的知乎/微博无头提取事实（D10/D16 相关条目）需改写为可见会话提取。
- 数据与依赖：不新增表/列/权限/第三方依赖；回填写库路径不变。