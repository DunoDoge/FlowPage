# Design

## Context

停靠栏（≥1000vp，`NavigationRail.ets` 导出 `SideNav`）自上而下为：`NavList`（导航，实测高）、`SmartViews`（实测高）、`FolderPanel`（`layoutWeight(1)`，不实测——RailBudget D2 防反馈振荡）、`TagSection`（按高度预算条件挂载，`@Param maxScrollHeight`）、`SyncSection`（贴底）。高度预算由 `common/RailBudget.ets` 纯函数从三个 `onAreaChange` 实测值推导。三个资料库分区各有 40vp 分区头 + 分隔线结构。持久化既有模式：`ReaderSettings`（`@ObservedV2` 单例 + `flowpage_settings` preferences 写穿，吞错回默认）；设备端测试既有模式：`beforeAll` 里 `context = ability.context` + `getPreferencesSync`（`Repository.test.ets`）。收起指示符号已对 SDK `sysResource.js` 核验：`sys.symbol.chevron_down` / `sys.symbol.chevron_right` 存在。

## Goals / Non-Goals

**Goals:**

- 三分区头一键收起/展开，收起释放的纵向空间经既有测量点自动流向树与标签预算，零预算公式改动。
- 收起状态跨启动、纯本机；与高度预算、拖拽会话、抽屉三方的组合语义清晰无冲突。

**Non-Goals:**

- 整栏单一滚动模型（规划期已评估并由用户否决，选定贴底布局）。
- 收起/展开的内容过渡动画（v1 条件渲染 + 图标切换；表现细节，后续可不改规格直接加）。
- <1000vp 抽屉、目的地导航、同步摘要的收起能力。

## Decisions

### D1 状态归属：新建 `common/RailSettings.ets`，复刻 `ReaderSettings` 模式

`@ObservedV2` 单例，`@Trace smartCollapsed / foldersCollapsed / tagsCollapsed`（默认 `false`），`load(context)` 一次性读取 `flowpage_settings` 键 `rail_smart_collapsed` / `rail_folders_collapsed` / `rail_tags_collapsed`，`toggle*` setter 写穿持久化，读失败回默认全展开。加载点在 `Index.aboutToAppear` 的 `restoreTheme()` 旁（同一 preferences 存储、同一启动时机）。

- 备选一：只放 `AppState`（会话内）——被用户决策否决（要跨启动）。
- 备选二：写 RDB——UI 偏好进事实源会产生 dirty/同步噪音，且无跨设备同步诉求，否决。
- 备选三：三个组件各自 `@Local` + 各自读写 preferences——三份读写代码、无单一事实源，否决。

### D2 组件接线：`@Param collapsible`（默认 false）+ TagSection 内建

`SmartViews` / `FolderPanel` 新增 `@Param collapsible: boolean = false`：为 true 时分区头才呈现 chevron、点击切换、hover/press 反馈、focusable + Enter/Space 与无障碍标签（「收起/展开智能视图」「收起/展开文件夹」「收起/展开标签」）；内容按 `RailSettings` 对应布尔条件渲染，收起保留分区头与分隔线。`NavigationRail` 传 `collapsible: true`；抽屉两处挂载（`Index.ets` 591/594 行附近）不传参，行为零变化。`TagSection` 仅停靠栏使用，收起能力无条件内建。

- 备选一：复用 `docked` 参数表达「可收起」——两个正交概念耦合，后续任何新挂载点都会被误伤，否决。
- 备选二：外层包装组件承担收起——会破坏 NavigationRail 既有测量包装与树的 `layoutWeight` 结构，否决。
- 点击目标用整行 40vp 分区头而非仅 chevron 小热区（≥44 热区要求与既有树行口径一致）；行内既有子节点（抽屉「×」关闭钮、标签计数文字）靠子节点命中优先保持独立热区。

### D3 与高度预算组合：零公式改动，靠实测自适应

收起 `SmartViews` 后其包装 Column `onAreaChange` 以新高度（约 41vp）回写 `smartHeight`，`railTagScrollCap` 立即给出更大的标签预算；树的 `layoutWeight(1)` 天然吸收其余空间。标签分区组合优先级：高度预算整块隐藏（`cap < TAG_MIN_ROW`）> 手动收起（头可见内容隐藏）> 展开呈现；手动状态在预算隐藏与恢复期间原样保留。

- 备选：为收起态引入第二套预算公式——两套公式组合爆炸且无新行为，否决。
- `RailBudget.ets` 零改动；`RailBudget.test.ets` 既有断言不受影响。

### D4 拖拽联动：`FolderDragSession.active` 置真时自动展开文件夹分区

`FolderPanel` 已有 `@Monitor('dragSession.active')`；扩展为：会话开始且 `foldersCollapsed` 时展开（写穿持久化，与手动切换同一路径），对齐 ☰ 收起时拖拽自动展开侧栏的既有行为先例；拖拽结束不回收起（用户可见状态只前进不抖动）。

- 备选：拖拽中临时展开、结束后还原——状态抖动且「收起到哪」有歧义（手动收起 or 拖拽前收起），否决。

### D5 树滚动往返保持：展开时显式恢复停泊位

收起卸载树的 `Scroll`；展开重挂后停泊位 `AppState.folderPanelScrollY` 仍在（卸载期间无 `onDidScroll`，值冻结），用既有首次恢复同款手法（`setTimeout` 60ms + `scroller.scrollTo`）补一次恢复。既有 `restoredScroll` 一次性首恢复逻辑不动。

### D6 无内容动画 v1

收起/展开用条件渲染 + chevron 两态图标，不做高度/透明度过渡。仓库无通用分区收起动画先例（InboxSheet/抽屉动效是弹层位移专用机制，不复用于内嵌分区）；高度动画有 `animateTo` 捕获失败的实测教训（inbox-motion）。后续要加动画属表现细节，不触碰规格。

## Risks / Trade-offs

- [收起智能视图后 `smartHeight` 实测变小，标签预算变大——若用户同时把标签也收起，树吃满剩余、下方留白] → 留白是用户主动收起的自然结果，同步行仍贴底，可接受。
- [拖拽自动展开写穿持久化，用户「手动收起→误拖」会留下展开态] → 与 ☰ 先例一致（拖拽即表达意图），权衡后接受。
- [`RailSettings` 偏好键写入真实 `flowpage_settings`，设备端测试会触碰应用偏好] → 测试只写本变更新增的三个键并在用例内恢复默认值，不触碰既有键（`Repository.test.ets` 已有同类先例）。
- [收起文件夹后标签预算因树 `layoutWeight` 空转而不变（树不参与预算测量）] → 符合预期：预算只管标签上限，树空间由布局自然分配。

## Migration Plan

纯增量：新键缺省即全展开（与现状一致），老用户无感知；回滚删 `RailSettings` 与三个 `collapsible` 接线即可回到现状，无数据迁移。

## Open Questions

（无）
