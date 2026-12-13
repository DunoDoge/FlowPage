# Proposal

## Why

2in1 停靠栏在自由窗矮窗下纵向空间紧张，`rail-height-budget` 只解决了标签区的自动让位，用户对空间分配没有主动权：不常用的分区（如智能视图整块约 260vp）无法手动隐藏，树与标签的可视高度完全由窗口高度决定。用户希望点分区头即可收起/展开，把空间让给自己当前关注的分区。

## What Changes

- 停靠栏（≥1000vp）三个资料库分区——智能视图、文件夹树、标签——的分区头变为可点击的收起/展开开关：
  - 分区头保持可见并承载状态指示（`sys.symbol.chevron_down` 展开 / `chevron_right` 收起，符号名已对 SDK sysResource.js 核验）；
  - 收起只隐藏分区内容，分区头与其下分隔线保留，分区呈现顺序与同步摘要贴底不变；
  - 目的地导航（四项）与同步摘要行不提供收起。
- 收起状态跨应用启动保持：本机 preferences（`flowpage_settings` 新增 `rail_*_collapsed` 键），不参与 WebDAV 同步。
- 收起与「停靠栏高度预算」组合：手动收起通过既有实测高度测量自动放大标签预算（收起智能视图后标签区可用高度立即增加）；高度预算隐藏标签分区时整块隐藏（含分区头与收起入口）的既有行为不变，手动状态在窗口回高后原样恢复。
- 拖拽联动：`FolderDragSession` 活跃且文件夹分区收起时自动展开该分区（对齐 ☰ 收起时拖拽自动展开的既有行为），拖拽结束后保持展开。
- 文件夹树滚动位置跨收起/展开往返保持（复用 `AppState.folderPanelScrollY` 停泊机制，展开时显式恢复）。
- 范围限定：仅停靠栏；<1000vp 抽屉不出现收起入口（`collapsible` 参数默认关闭，抽屉两处挂载零改动）。
- 不做：整栏单一滚动（规划时已评估，用户选定「贴底布局+分区收起」模型）；收起/展开的内容过渡动画（v1 条件渲染 + 图标切换，表现细节后续可加）。

## Capabilities

### New Capabilities

（无）

### Modified Capabilities

- `library-sidebar`: 新增「停靠栏分区收起」要求——分区头收起/展开交互、跨启动持久化、与高度预算的组合语义、拖拽自动展开、树滚动往返保持、抽屉不受影响。

## Impact

- 代码：`components/SmartViews.ets`、`components/FolderPanel.ets`、`components/TagSection.ets`、`components/NavigationRail.ets`（传参）、`pages/Index.ets`（启动加载接线，`restoreTheme` 旁）、`common/RailSettings.ets`（新建，`ReaderSettings` 同款 @ObservedV2 单例 + preferences 写穿模式）。
- 测试：新增设备端套件 `RailSettings.test.ets`（注册进 `List.test.ets`）覆盖默认值/持久化往返；既有 365 用例回归。
- 文档：AGENTS.md 停靠栏段落、docs/wiki/02-ui-layer.md 侧栏小节、项目快照测试数。
- 不影响：数据库 schema、同步、卡片、<1000vp 抽屉行为、`RailBudget.ets`（零改动，靠既有测量点自适应）。
