# Design

## Context

两处缺陷的现状与约束：

- 停靠栏 `SideNav`（`entry/src/main/ets/components/NavigationRail.ets`）根 Column 上有 `.padding({ bottom: 24 })`，这是同步状态摘要与窗口底缘之间空白纸面的唯一来源。根 Stack 以 `expandSafeArea` 贯通背景、内容留在安全区（immersive-ui 不变量），该 padding 叠加在安全区避让之上，纯属多余。
- 文件夹树行（`entry/src/main/ets/components/FolderPanel.ets` 的 `FolderRowView`）激活点击挂在内容子 Row 上：该 Row 无显式高度、随文字包裹（约 20vp），而整行 Row 高 42vp，导致热区仅覆盖文字带。同面板的导航行、智能视图行、标签行、同步行均把点击挂在全高行容器上；`FolderPicker` 行也是全高点击。行尾「…」按钮（36×36）与多选勾选框为行内子节点、自带 `onClick`。

## Goals / Non-Goals

**Goals:**

- 停靠栏同步状态行下缘贴合底部安全区边缘，消除其下空白纸面。
- 文件夹树行点击热区覆盖整行高度，命中行为与点击文字一致。
- 树行补齐悬停/按压反馈，使整行热区在鼠标设备上可感知，并与相邻行一致。

**Non-Goals:**

- 不改动行点击语义（直属过滤、父级展开、抽屉开合规则）、拖拽/右键/「…」菜单。
- 不改动 `FolderPicker`、导航行、智能视图行、标签行（已正确）。
- 不为 interaction-feedback 出 delta（见 D5）。
- 不引入新的避让计算或布局机制。

## Decisions

### D1 停靠栏底部贴合：直接移除 24vp 底部内边距

移除 `SideNav` 根 Column 的 `.padding({ bottom: 24 })`，不做任何补偿。

- 备选 1：保留 padding 并按窗口形态动态折减 → 否决。这等于在安全区避让之上再造一层硬编码避让值，违反 immersive-ui「避让量 MUST NOT 使用硬编码经验值」；内容避让已由框架安全区机制承担，补偿没有立足点。
- 备选 2：仅无底部系统栏的形态（自由窗）移除 → 否决。带系统栏设备上该 padding 同样叠加在避让之上（内容本就停在系统栏上方），是双重留白；按形态分档只会增加状态组合而无视觉收益。

移除后：同步状态行下缘 = 底部安全区边缘；带系统栏设备上仍位于系统栏上方，系统栏区域由根 Stack 扩展透出 paper 背景，行为与 immersive-ui 既有场景一致。

### D2 文件夹行热区：激活点击迁到整行 Row

把 `accessibilityText` / `focusable` / `onClick` / `onKeyEvent` 从内容子 Row 迁移到整行 42vp Row（外层 Row 同时已是拖拽源、投放目标与右键宿主）；内容子 Row 仅保留布局职责（`layoutWeight(1)` 与缩进 padding）。停靠栏与窄屏抽屉共用同一 `FolderRowView`，一处修改两处生效。

- 备选 1：内容子 Row 拉伸至整行高（`height('100%')`），保留原挂载点 → 否决。热区仍不含行尾「…」列与勾选列的纵向带，覆盖不完整；且编辑态子元素（TextInput + 按钮）在拉伸容器内的布局需重新校验，改动面反而更大。
- 备选 2：用 `responseRegion` 把内容子 Row 热区外扩 → 否决。`responseRegion` 是小按钮补热区的手段（interaction-feedback 既有用法），对整行点击目标不如直接挂全高容器直白；其与同行 `draggable`/`allowDrop` 手势共存行为未验证，风险大于收益。
- 备选 3：挂到每行最外层 Column → 否决。该 Column 只包一个 42vp Row，挂 Row 即可；挂 Column 会把未来加入行外的元素一并纳入热区。

### D3 「…」按钮与勾选区独立性：依赖命中测试子节点优先，不加坐标判断

整行挂 `onClick` 后，行尾「…」按钮、多选勾选框、编辑态控件均为其子节点且自带 `onClick`；ArkUI 命中测试子节点优先，点击被子节点消费、不再触发父行激活。

- 备选：在整行 `onClick` 内按坐标排除「…」区域 → 否决。过度工程；勾选框现状（位于行内、子节点消费）已验证该机制，无需重复防御。
- 编辑态保护沿用现状：`activateRow` 顶部 `editingId === row.folder.id` 早退，整行点击在改名期间无副作用。

### D4 树行悬停/按压反馈：补齐 onHover/onTouch + surface_alt，背景分级

为文件夹行与「全部」行补 `@Local` hovered/pressed 状态与 `onHover`/`onTouch` 驱动的 `surface_alt` 背景（NavList/SmartViews/TagSection 同款模式）。背景优先级：投放目标态（row_drop）> 选中态（row_selected）> 悬停/按压（surface_alt）> 透明。选中行不参与反馈覆盖，悬停期间选中背景保持可见。

- 备选 1：不补反馈 → 否决。整行热区在鼠标设备上无任何视觉变化，热区修复不可感知，且与相邻行不一致；interaction-feedback「侧边栏与抽屉的资料库行 SHALL 反馈」已覆盖树行，属实现补齐而非新行为。
- 备选 2：选中行悬停以 surface_alt 覆盖 row_selected（NavList 式替换）→ 否决。文件夹行的选中视觉就是 row_selected 背景（无侧指示条），覆盖会让选中态在悬停期间消失，违背「选中行的选中态保持不变」的规格精神。
- 备选 3：`stateStyles` → 否决。plain 组件上按压残留、hover 误触发为已实测否决项，仓库约定手动 onHover/onTouch。
- 投放目标态优先于悬停：拖拽悬停经过某行时 row_drop 不得被 surface_alt 盖住，否则投放目标不可辨。

### D5 interaction-feedback 不出 delta

树行反馈按 interaction-feedback 主规格既有需求文本（「侧边栏与抽屉的资料库行」）实现，本次不修改该能力的需求与场景。

- 备选：给 interaction-feedback 出 delta 补一个树行场景 → 否决。需求文本已覆盖，补场景只是重述既有约束、无新行为，徒增规格膨胀；本设计记录「资料库行包含文件夹树行与全部行」的解读即可。

## Risks / Trade-offs

- [风险] 整行挂点击后与 `draggable`（长按/鼠标拖拽）同容器共存，可能干扰手势判定 → 缓解：该行本就是拖拽源与投放目标，点击与拖拽在手势层由框架区分（书签行同构已验证）；真机回归「行点击 + 长按拖拽 + 拖入投放」三路径。
- [风险] hover/pressed 状态在行复用或快速滚动时残留 → 缓解：状态按行 id 记录，`onHover(false)` 与 Touch Up/Cancel 必清；ForEach 键值已含可变字段，复用仅发生在同 id 行内；模拟器/真机 hover 目检。
- [风险] 移除底部内边距后，个别形态视觉过贴边 → 缓解：安全区避让不变，带系统栏设备内容仍停在系统栏上方；本次诉求即贴合，如后续真机反馈需要呼吸感再单独评估。
- [Trade-off] 选中树行悬停不出现反馈覆盖（比 NavList 少一个反馈状态）→ 换取选中视觉连续性，可接受。

## Migration Plan

纯 UI 行为修正：无数据模型、存储、同步、权限变更，无兼容迁移；回滚即 revert 相关提交。验证顺序：`check_ets_files` → `hvigorw assembleHap` → `codelinter` → 真机/模拟器目检（停靠栏底缘、整行热区、hover/按压、拖放回归）。

## Open Questions

无。
