# Tasks

## 1. 停靠栏底部贴合

- [x] 1.1 移除 `entry/src/main/ets/components/NavigationRail.ets` 中 `SideNav` 根 Column 的 `.padding({ bottom: 24 })`（design D1，不做补偿），以 `check_ets_files` 检查该文件 + `hvigorw assembleHap` 构建绿收尾
- [x] 1.2 ≥1000vp 目检停靠栏底缘：自由窗/最大化下同步状态行下缘贴合窗口底缘、其下无空白纸面；带底部系统栏的设备上同步行仍位于系统栏上方且系统栏区域透出侧栏背景（specs/library-sidebar delta 两场景）

## 2. 文件夹树行整行热区与反馈

- [x] 2.1 `entry/src/main/ets/components/FolderPanel.ets` 的 `FolderRowView`：把 `accessibilityText` / `focusable` / `onClick` / `onKeyEvent` 从内容子 Row 迁移到整行 42vp Row（design D2），内容子 Row 仅保留 `layoutWeight(1)` 与缩进布局职责；以 `check_ets_files` + `hvigorw assembleHap` 收尾
- [x] 2.2 `entry/src/main/ets/components/FolderPanel.ets` 补树行悬停/按压反馈（design D4）：文件夹行与「全部」行加 `hoveredId` / `pressedId` 状态与 `onHover` / `onTouch` 驱动，背景分级 row_drop > row_selected > surface_alt > 透明，选中行不被反馈覆盖；以 `check_ets_files` + `hvigorw assembleHap` 收尾
- [ ] 2.3 真机/模拟器交互回归：行内文字上下留白点击命中（直属过滤 + 父级展开）；行尾「…」按钮与多选勾选各自独立、不触发行主体语义；长按拖出、拖入投放与拖拽自动展开抽屉正常；改名期间整行点击无副作用；hover/按压反馈出现即逝无残留、深浅色均可用（specs/bookmark-folders delta 场景 + design 风险项）
  - 2026-11-19 会话：用户决定跳过自动化交互回归（设备当时被占用，坐标注入有误点风险），留待人工验证；1.1/1.2 的停靠栏底缘几何已用 `uitest dumpLayout` 验证通过

## 3. 收口

- [x] 3.1 全量 `codelinter -c code-linter.json5`：0 error 且 warn 不较既有基线（1 warn）新增；最终 `hvigorw assembleHap` 构建绿

## Workflow follow-up

- 归档后按 AGENTS.md 速查事实复核：如需把「行点击挂全高行容器、勿挂随文字包裹的内容子 Row」补进代码约定条目，随归档吸收
