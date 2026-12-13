# Tasks

## 1. 状态与持久化

- [x] 1.1 新建 `entry/src/main/ets/common/RailSettings.ets`：`@ObservedV2` 单例（复刻 `ReaderSettings` 模式），`@Trace smartCollapsed / foldersCollapsed / tagsCollapsed` 默认 `false`，`load(context)` 读 `flowpage_settings` 键 `rail_smart_collapsed` / `rail_folders_collapsed` / `rail_tags_collapsed`（读失败回默认全展开），`toggleSmart/toggleFolders/toggleTags(context)` 写穿持久化并吞错；`pages/Index.ets` 的 `aboutToAppear` 在 `restoreTheme()` 旁接线 `RailSettings.shared.load(...)`；验证：`check_ets_files` 对涉及文件零报错 + `hvigorw assembleHap` 零 error。
- [x] 1.2 新建 `entry/src/ohosTest/ets/test/RailSettings.test.ets` 并在 `entry/src/ohosTest/ets/test/List.test.ets` 注册：设备端用例覆盖缺省键回默认全展开、`toggle` 写穿后重载保持收起、往返后恢复默认值（`beforeAll` 取 `ability.context`，同 `Repository.test.ets` 模式；只写本变更新增三键并在用例内还原，不触碰既有键）；验证：`aa test -m entry_test` 该套件全绿。

## 2. 分区收起接线

- [x] 2.1 改 `entry/src/main/ets/components/SmartViews.ets`：新增 `@Param collapsible: boolean = false`；为 true 时分区头整行 40vp 可点切换 `RailSettings.shared.smartCollapsed`，尾部加 `SymbolGlyph`（展开 `sys.symbol.chevron_down` / 收起 `sys.symbol.chevron_right`，`fontColor` 收 `[$r(...)]`），hover/press `surface_alt`、focusable + Enter/Space、无障碍标签「收起/展开智能视图」；收起时仅隐藏五行走内容、保留分区头与分隔线；抽屉挂载（`Index.ets`）不传参行为零变化；验证：`check_ets_files` 零报错。
- [x] 2.2 改 `entry/src/main/ets/components/FolderPanel.ets`：新增 `@Param collapsible: boolean = false`，分区头同款收起交互（标签「收起/展开文件夹」，与既有「· 已筛选」状态、抽屉「×」子节点热区共存——子节点命中优先）；收起隐藏分隔线下全部内容（loading/MoveView/树）；展开重挂后以既有首恢复同款手法（`setTimeout` 60ms + `scroller.scrollTo`）恢复停泊位 `AppState.folderPanelScrollY`；扩展既有 `@Monitor('dragSession.active')`：会话开始且 `collapsible` 且收起时自动展开（走 `toggleFolders` 写穿路径）；验证：`check_ets_files` 零报错 + 走查确认收起往返不丢滚动位。
- [x] 2.3 改 `entry/src/main/ets/components/TagSection.ets`：收起能力无条件内建（仅停靠栏使用）——分区头可点切换 `tagsCollapsed`、chevron 两态、键盘/无障碍同口径（标签「收起/展开标签」，计数保留在头内）；收起隐藏 `Scroll` 内容；与高度预算组合：外层 `NavigationRail` 的 `cap < TAG_MIN_ROW` 整块隐藏逻辑不变，手动收起状态在预算隐藏/恢复期间原样保留；验证：`check_ets_files` 零报错。
- [x] 2.4 改 `entry/src/main/ets/components/NavigationRail.ets`：`SmartViews({ collapsible: true })`、`FolderPanel({ isWide: true, docked: true, collapsible: true })`；预算测量点与 `RailBudget` 调用零改动（收起经 `onAreaChange` 实测自适应）；验证：`check_ets_files` 零报错。
- [x] 2.5 组内收尾门禁：对第 2 组涉及 `.ets` 跑 `check_ets_files` 与 `hvigorw assembleHap`；验证：两条命令零 error。

## 3. 集成验证与文档

- [x] 3.1 全量门禁：`check_ets_files`（本变更全部改动 `.ets`）+ `hvigorw assembleHap` + `codelinter -c code-linter.json5`；验证：error 为 0、codelinter 与既有水位持平（0 error / 1 warn PageHeader / 1 startIcon 建议）。
- [x] 3.2 设备端全量回归：构建 ohosTest HAP 后真机跑 `aa test -m entry_test`，RailSettings 用例与既有 365 用例全绿（TestKit `getCurrentTopAbility` 环境故障按 AGENTS.md 既有口径豁免、以 `Failure: 0` 为准）；验证：测试运行结果全部通过。
- [x] 3.3 2in1 真机验收：三分区各自收起/展开（chevron 两态、头与分隔线保留、顺序不变、导航与同步行常驻）；收起智能视图后标签预算立即放大（矮窗下可见）；收起文件夹后重启应用状态保持；文件夹收起往返滚动位置保持；主列表拖拽发起时文件夹分区自动展开且拖后保持展开；<1000vp 抽屉无收起入口；验证：各场景目检符合 delta spec。
- [x] 3.4 文档收口：`AGENTS.md` 停靠栏短窗高度预算条目后补记分区收起速查事实（`RailSettings` 键、`collapsible` 参数、拖拽自动展开、预算组合优先级），`docs/wiki/02-ui-layer.md` 停靠侧栏小节补记收起机制，项目快照测试数更新（套件/用例数以 3.2 实跑为准）；验证：docs/wiki 与 AGENTS.md 全量相对内链 grep 校对零断链。

## Workflow follow-up

- 项目评审满足后归档该变更并校验归档结果；归档时确认「分区收起/持久化键/拖拽联动」速查事实已吸收进 AGENTS.md。
- 与 `rail-height-budget` 变更的归档顺序互不阻塞：本变更 delta 为 ADDED-only，两个变更先后归档均不互相覆盖（预算组合语义在两处文本中互相引用但措辞自洽）。
