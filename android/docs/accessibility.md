# 无障碍（Android 独立应用）

> 状态：草案（对应 [tasks.md 第 5.6 项](../../openspec/changes/android-app-foundation/tasks.md)，设计 [D05](../../openspec/changes/android-app-foundation/design.md)）。
> 平台范围：仅 Android 独立应用（Compose 语义 / 系统读屏）。

## 1. 目标

所有交互组件具备：**读屏名称、角色、选中/操作状态、视觉焦点顺序、≥48dp×48dp 热区、200% 字体不截断**；读屏可完成导航与核心操作，小屏热区不重叠，大字体无关键截断、遮挡或横向滚动依赖。

## 2. 语义与角色

| 控件 | 语义来源 | 角色 / 状态 |
|---|---|---|
| 主/次/文字按钮 | Material3 `Button/OutlinedButton/TextButton` | `Role.Button` |
| 底部导航项 | `Modifier.selectable(role = Role.Tab)` | 选中状态 `Selected` |
| 开关 | Material3 `Switch` | `Role.Switch` + 值 |
| 单选项 | `Modifier.selectable(role = Role.RadioButton)` + `RadioButton` | 选中状态 |
| 复选框 | Material3 `Checkbox` | `Role.Checkbox` + 选中 |
| 反馈条 | `FeedbackBanner` 的 `liveRegion = Polite` | 读屏主动播报，不阻塞焦点 |
| 弹层 | `ModalBottomSheet / AlertDialog` | 系统提供焦点陷阱与返回关闭 |

纯图标不承载唯一含义；本版未使用无文字图标按钮，均为文字按钮或带文字的导航项。

## 3. 焦点顺序

焦点顺序与视觉任务顺序一致：标题 → 收笺输入/主操作 → 反馈 → 搜索/筛选 → 列表 → 底部导航。组件按声明顺序组合，未使用会打乱顺序的 `focusRequester` 重排。

## 4. 触控目标 ≥ 48dp

- `core/ui/semantics/AppSemantics.kt` 的 `Modifier.minTouchTarget()`（`sizeIn(minWidth=48.dp, minHeight=48.dp)`）。
- 按钮通过 `heightIn(min = 48.dp)`；底部导航项 `heightIn(min = 48.dp)` + `weight`，相邻项等高不重叠。

## 5. 200% 字体

- 文字全部走 `AppTypographyTokens`（`sp` 单位），随系统字体缩放。
- 容器使用 `heightIn(min=…)` 与可换行的 `Column/Row`，**无固定高度截断**；列表/表单纵向滚动，不要求横向滚动完成主要任务。
- Compose 设备测试 `CollectionScreenStateTest` 以 `fontScale = 2f` 渲染并断言主操作「收下」仍可见。

## 6. 测试

- `feature/CollectionScreenStateTest.kt`：状态容器与主操作在大字体下可见；语义/测试标签定位。
- `feature/FlowPageAppNavigationTest.kt`：底部导航可点击切换目的地。
- 建议人工：TalkBack 走查导航与核心操作、最小支持屏幕热区不重叠。

## 7. 验证

`./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug`；可用设备追加 `./gradlew :app:connectedDebugAndroidTest` 与 TalkBack/200% 字体检查。