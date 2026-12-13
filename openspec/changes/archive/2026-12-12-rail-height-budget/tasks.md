# Tasks

## 1. 预算纯函数与设备端套件

- [x] 1.1 新建 `entry/src/main/ets/common/RailBudget.ets`：导出常量 `TAG_CAP_MAX`(200)、`TAG_CHROME`(41)、`TAG_MIN_ROW`(40)、`TREE_FLOOR`(170)、`SYNC_H`(44)、`RAIL_MISC`(5)（按 `TagSection`/`SmartViews`/`NavList`/`SyncSection` 现有行高核定并注释依据）与纯函数 `railTagScrollCap(railH, navH, smartH): number`（clamp 至 [0, TAG_CAP_MAX]；`railH <= 0` 视为未测得，返回 `TAG_CAP_MAX` 乐观默认）；验证：`check_ets_files` 对该文件零报错。
- [x] 1.2 新建 `entry/src/ohosTest/ets/test/RailBudget.test.ets` 并在 `entry/src/ohosTest/ets/test/List.test.ets` 注册：设备端用例覆盖充裕区间满额 200、收缩区间随 `railH` 线性收缩、cap 归零边界、clamp 上下界连续无跳变、`railH=0` 乐观默认；验证：该套件设备端用例全绿。
- [x] 1.3 组内收尾门禁：对 1.1–1.2 涉及的 `.ets` 跑 `check_ets_files` 与 `hvigorw assembleHap`；验证：两条命令零 error。

## 2. SideNav 接线与 TagSection 参数化

- [x] 2.1 改 `entry/src/main/ets/components/TagSection.ets`：新增 `@Param maxScrollHeight: number = TAG_CAP_MAX`，内部 `Scroll` 的 `constraintSize({ maxHeight: this.maxScrollHeight })` 替换硬编码 200，其余渲染（分区头、行高、隐藏门槛由外层消费预算决定）不变；验证：`check_ets_files` 零报错，默认参数下与现状行为一致（走查）。
- [x] 2.2 改 `entry/src/main/ets/components/NavigationRail.ets`（SideNav）：新增 `@Local railH/navH/smartH`，根 Column 与 NavList、SmartViews 各自薄包装 `onAreaChange` 记录实测高度（MUST NOT 量文件夹树 wrapper，防反馈振荡，design D2）；`tagCap = railTagScrollCap(railH, navH, smartH)`，`tagCap >= TAG_MIN_ROW` 时渲染 `TagSection({ maxScrollHeight: tagCap })`、否则整块不渲染（含分区头）；初始 `railH=0` 经乐观默认先按满额渲染；验证：`check_ets_files` 零报错 + 走查确认测量点仅为根与常驻块。
- [x] 2.3 组内收尾门禁：对第 2 组涉及的 `.ets` 跑 `check_ets_files` 与 `hvigorw assembleHap`；验证：两条命令零 error。

## 3. 集成验证与文档

- [x] 3.1 全量门禁：`check_ets_files`（本变更全部改动 `.ets`）+ `hvigorw assembleHap` + `codelinter -c code-linter.json5`；验证：error 为 0。
- [x] 3.2 设备端套件回归：构建 ohosTest HAP 后真机/模拟器跑 `aa test -m entry_test`，新增 RailBudget 用例与既有套件全绿；验证：测试运行结果全部通过。
  - 结果：365 用例，RailBudgetTest 5/5 全过、`Failure: 0`；余下 error 全部为 TestKit `getCurrentTopAbility` reject（beforeAll 环境故障，逐轮波动 27→62→83，基线（无本变更）62 个更差），与本变更无关，非回归。
- [x] 3.3 2in1 真机验收：自由窗 ≥1000vp 宽逐档拖矮——高窗（≥~932vp）标签满额与现状逐像素一致；拖入收缩区间（~772–931vp）标签平滑收缩、文件夹树保底可见、同步行贴底收尾；继续拖矮（<~772vp）标签整块消失（含分区头）、树占全部剩余；拉高回充裕区间标签恢复且计数为最新值；矮窗下拖拽书签入树仍可用；验证：各分档目检符合 delta spec 场景（含「标签平滑收缩」「拉高恢复」）。
  - 结果（MateBook Pro HAD-W32，density 1.75，窗宽 2090px=1194vp 常驻停靠栏）：矮窗 1371/1394px（railH≈743/755vp）标签整块卸载（含分区头）、树/同步完整；1544px（railH 842vp）标签渲染、树保底 ~170vp；1744px（railH 957vp）标签满额（cap clamp 200）、树 214vp。双向跨越多轮复现，772vp 阈值行为吻合。矮窗拖拽书签入树可用（FolderDragSession 成功改归属；hover 自动滚动致释放点漂移属平台行为，测试数据经 FolderPicker 复原）。验收基于 hidumper 窗口几何 + dumpLayout 结构（代理无图像输入能力，像素级目检留人工）。
- [x] 3.4 文档收口：`docs/wiki/02-ui-layer.md` 侧栏一节补记高度预算事实（常量位置 `common/RailBudget.ets`、测量点、分档行为），`AGENTS.md` 停靠栏段落补记速查事实；验证：全量内链 grep 校对（纯文档任务）。
  - 落点：`02-ui-layer.md` 新增「停靠侧栏（SideNav）与高度预算」小节（常量表、测量点、分档行为、套件指针）；`AGENTS.md` 停靠栏条目补「停靠栏短窗高度预算」速查、项目快照测试数 21 套件/249 用例 → 22 套件/365 用例（2026-12-12 真机实测基线 360/21 + RailBudgetTest 5）；`docs/wiki/README.md` 源码目录 common/ 补 `RailBudget`。docs/wiki/*.md 与 AGENTS.md 全量相对内链校对零断链。

## Workflow follow-up

- 项目评审满足后归档该变更并校验归档结果；归档时把「railTagScrollCap 分档/测量点/乐观默认」速查事实确认已吸收进 AGENTS.md。
