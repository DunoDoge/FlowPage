# Design

## Context

见 proposal.md「Why」。现状事实（探索阶段实测自代码）：`SideNav`（`entry/src/main/ets/components/NavigationRail.ets`）纵向构成中，导航（NavList ~211vp）、智能视图（SmartViews ~261vp）、标签（TagSection ~241vp，内部 `Scroll` 带 `constraintSize({ maxHeight: 200 })`）、同步（SyncSection 44vp）与分隔线全为刚性块，唯一弹性块是 `layoutWeight(1)` 的文件夹树 wrapper；窗口高度 <~762vp 时剩余空间为负，树被压为零、同步行被溢出裁剪。手机抽屉（<1000vp）无标签分区，不受影响，本设计不改抽屉。

## Goals / Non-Goals

**Goals:**
- 停靠栏高度受限时按「导航/智能视图 → 文件夹树保底 → 标签收缩/隐藏 → 同步常驻贴底」的优先级分配纵向空间。
- 预算由实测高度推导，导航/智能视图项数与字号变化不烂常量。
- 纯函数预算可离线测试（对齐 `common/WindowChrome.ets` 模式）。

**Non-Goals:**
- 不改抽屉形态（<1000vp，无标签分区，现状无此问题）。
- 不为超矮窗（常驻块之和 + 树保底 > 可用高度）追加智能视图让位或折叠——已声明限制区间（见 delta spec）。
- 不把标签数据/滚动位置提升到 AppState；标签区是快捷入口，隐藏即卸载、恢复即重挂重查。

## Decisions

### D1 让位机制：测量驱动的预算，而非共享滚动/手动折叠/双弹性权重

- **选定**：SideNav 量出可用高度与各常驻块高度，纯函数算出标签滚动可视上限 `tagScrollCap`，标签区按 cap 收缩、cap 低于一行时整块卸载。
- **备选 1（否决）**：树 + 标签合并进一个外层 `Scroll`，FolderPanel 行内渲染。FolderPanel 的内部 `Scroll` 是承重墙：拖拽自动滚（`panelTop`/`panelBottom` 边界）、`folderPanelScrollY` 驻留、抽屉副本共用全部绑定其上；重构爆炸半径大，且长树下标签被推到滚动深处，「抢空间」变成「抢滚动」。
- **备选 2（否决）**：标签分区手动折叠（accordion）。把系统的活推给用户；窗口 resize 是连续事件，弹出/弹回比平滑收缩难看。
- **备选 3（否决）**：给树与标签都挂 `layoutWeight` + `constraintSize` 试图让布局器自行分配。ArkUI 中 `layoutWeight` 与 `constraintSize`（min/max）组合后的剩余空间重分配语义不可靠（本仓库已多次踩布局语义坑：空 Column 零高、`barHeight` 最小高度残留等），依赖它不如显式预算可控。

### D2 测量点：只量 SideNav 根与各常驻块，绝不量文件夹树 wrapper

- **选定**：`railH`（SideNav 根 `onAreaChange`）、`navH`、`smartH`（各自薄包装 Column `onAreaChange`）；`syncH` 用组件已知常量 44，分隔线与边距合并为小常数 `RAIL_MISC`。
- **原因**：若量树 wrapper 高度反推 cap，会形成反馈环——cap↓ → 标签区变矮 → wrapper↑ → cap↑ → 振荡。常驻块高度互不依赖、不受 cap 影响，测量闭环稳定。
- **备选（否决）**：按 `NAV_ITEMS`/`SMART_VIEWS` 数组长度估算（`26 + 44×N` 等）。行高、留白等布局常量散在子组件内，估算会随静默改版腐烂；实测自校验。

### D3 预算纯函数：`common/RailBudget.ets`，全入参、常量随件导出

```
tagScrollCap = clamp(railH − navH − smartH − SYNC_H − RAIL_MISC
                        − TAG_CHROME − TREE_FLOOR,
                     0, TAG_CAP_MAX)

TagSection 渲染条件：tags.length > 0 且 tagScrollCap >= TAG_MIN_ROW
```

- 常量（实现期按现有行高核定，下表为探索阶段推算值）：

| 常量 | 含义 | 现值依据 |
|---|---|---|
| `TAG_CAP_MAX` | 标签滚动上限（充裕态） | 现有 `maxHeight: 200` |
| `TAG_CHROME` | 标签分区头 40 + 分隔线 1 | TagSection 现有结构 |
| `TAG_MIN_ROW` | 一行标签的最低可视高度 | 标签行高 40 |
| `TREE_FLOOR` | 树分区目标保底：头 40 + 分隔线 1 + 3 行 ×42 ≈ 170 | 规格下限为头 + ≥1 行，3 行为实现目标值 |
| `SYNC_H` / `RAIL_MISC` | 同步行 44 / 分隔线与边距 ~5 | 现有结构 |

- **备选（否决）**：预算逻辑内联在 SideNav 组件里。不可离线测试；`common/` 纯函数件 + 设备端套件是本仓库已验证模式（WindowChrome）。
- 代入现值的行为分档：`railH ≥ ~932` 标签满额（与现状零差异）；`~772–931` 标签平滑收缩、树钉在 ~170；`< ~772` 标签整块隐藏、树拿全部剩余（`railH ≥ ~691` 时仍 ≥170）；`< ~691` 进入已声明限制区间。

### D4 隐藏 = 卸载，状态保持靠 AppState + 重挂重查

- **选定**：cap < `TAG_MIN_ROW` 时 SideNav 不渲染 `TagSection`（含分区头）；恢复即重挂，`aboutToAppear` + `@Monitor` 链路重新 `load()`，计数天然最新；标签筛选选中态在 `AppState.tagFilter`，卸载不丢。
- **备选（否决）**：隐藏时保留挂载、仅 `Visibility.None`。组件常驻意味着隐藏期间照常响应 `refreshTick` 跑查询，与「抽屉首查推迟」一类的冷启动/查询纪律相悖；且本仓库已验证关闭态须逐层 gate（`HitTestMode.None` 只关自身不关子节点），常驻隐藏的点击泄漏面更大。
- 注意：卸载/重挂在连续拖拽窗口时可能反复发生，但仅发生在 `TAG_MIN_ROW` 边界一次穿越，非逐帧抖动。

### D5 首帧默认：未测得 `railH` 前 cap 取 `TAG_CAP_MAX`

- **选定**：乐观默认（等价现状满额）。`onAreaChange` 首帧布局即回调，短窗至多多一帧满额标签随即收缩；悲观默认（0）会让高窗首帧闪隐标签，伤害面更大。

### D6 同步行与分隔线常驻，不参与让位

- 规格已钉死「同步状态分区收尾、下缘贴合底部安全区边缘」；预算恒为它预留 `SYNC_H + RAIL_MISC`，短窗下反而修复其被裁现状。无备选空间，仅记录以免实现时顺手把它也条件化。

## Risks / Trade-offs

- [拖矮时 cap 逐帧变化引发连续重排掉帧] → cap 变化只作用于标签 `Scroll` 的 `constraintSize`（局部重排，内容不重测），预期轻量；实现后在 2in1 真机拖矮验证流畅度，必要时改为按行数取整的阶梯式 cap（连续性换重排次数）。
- [`TAG_MIN_ROW` 边界的显示/隐藏翻转闪烁] → 单次拖拽手势中单调穿越至多翻转一次；v1 不做滞回带，真机若可感知再引入（宽度 ~一行高的滞回）。
- [常量与未来布局改动脱节] → `TREE_FLOOR` 等集中在 RailBudget 件旁并注释依据；`navH`/`smartH` 走实测不受行数变化影响；行高改动需同步核对常量（测试中用边界值锁行为）。
- [测量回调时序] → `onAreaChange` 在首次布局完成即触发；D5 乐观默认兜住首帧。自由窗标题条 40vp 使 SideNav 实际高度为根 Stack 的 `calc(100% − 40vp)`——实测值天然含此避让，无需特判。

## Migration Plan

纯 UI 布局变更，无数据/存储/同步影响；回滚即 revert。行为开关不引入——分档公式在充裕区间与现状逐像素一致，无需灰度。

## Open Questions

- 2in1 真机拖矮的流畅度与 `TAG_MIN_ROW` 边界观感（实现阶段真机验收，不改变方案结构）。
