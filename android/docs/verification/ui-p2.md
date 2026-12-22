# 验证记录：UI P2 — 视觉 token 校准（去绿 / 底色墨色 / 字号形状 / 文案）

> 平台范围：仅 Android 独立应用。开发分支 `android/a/ui-p2`（自 `android/foundation-integration` HEAD `7daf1f7` 切出），已 FF 合并入 `android/foundation-integration`（合并后 HEAD `a1613b7`，领先 main 133 提交，`main=0fc7042` 未动）。仅视觉/文案，未改 IA/数据/契约/schema。

## 提交
- `7db9da5` style(android): P2 视觉 token 校准（去绿/底色墨色/字号形状）— AppTokens/AppButtons
- `1ba5d36` style(android): P2 主页计数副题与排序选中态配色 — CollectionScreen
- `a1613b7` fix(android): P2 补齐中性容器色/注释/标题 token — 评审 M1/M2/M3 收口

## 改动文件（3）
`core/ui/theme/AppTokens.kt`、`core/ui/component/AppButtons.kt`、`feature/collection/CollectionScreen.kt`（`core/database`/`core/model`/`contracts` 零 diff）。

## Token 校准对照
颜色 Light：`surface` #F7F3EC→#F7F6F2、`surfaceAlt` #FFFFFF→#EFEDE7、`contentPrimary` #1F1B16→#121211、`contentSecondary`→#5A5852、`contentMuted`→#6B6963、`actionPrimary`(绿 #2F6D5E)→墨黑 #121211、`onActionPrimary`→#F7F6F2、`border`→#E4E1D8(不透明)、`statusError`→#A33A2E；语义反馈色（success/warning/info）保留。
颜色 Dark：`actionPrimary`→#F3EEE6、`onActionPrimary`→#16130F、`statusError`→#E08A7E，其余反色维持。
去绿机制：`lightColorScheme(primary=actionPrimary)` + `appColorScheme` 补齐中性容器角色（`secondaryContainer`/`surfaceContainerHighest`/`surfaceVariant` 等 = surfaceAlt，`onSecondaryContainer`=contentPrimary），使 M3 组建（单选/开关/实心按钮/TextButton/页签选中/FilterChip/Switch 轨道）全部中性化，**无绿、无紫残留**。
字号：`titleLarge` 34sp Bold、`bodyLarge`/`bodyMedium` 14sp、`labelLarge` 13sp、`labelSmall` 12sp。
形状：`small` 8dp→6dp（按钮/输入基准 6，medium 12 弹层）。

## 文案
- 主页计数副题「N 条 · 回收站 M」→「N 条」（今日新增计数无数据源，按降级保留「N 条」，记遗留，不新增查询/数据层）。
- 排序菜单选中态：去绿后同色，改为 选中=contentPrimary / 未选=contentSecondary，可辨。
- 品牌标题走 `AppTheme.typography.titleLarge`（原硬编码 34sp/Bold 收敛到 token，防漂移）。

## 门禁真实结果
| 命令 | 结果 |
|---|---|
| `:app:testDebugUnitTest` | **518 tests / 0 failures / 0 errors / 0 skipped** |
| `:app:lintDebug` | **0 errors / 18 warnings**（均既有依赖/Manifest 类） |
| `:app:assembleDebug` / `:app:assembleAndroidTest` | **BUILD SUCCESSFUL** |
| 设备定向回归（LibrarySidebar/FlowPageAppNavigation/DetailScreen/CollectionBatchSelection） | **33 tests / 0 failures / 0 errors** |
| 冷启动（两次） | COLD 4356/3390ms、前台 MainActivity、crash buffer 0 |

## 设备目检（像素级采样）
- 无绿/紫残留：9 张截图内容区 绿色=0、紫色=0；Switch 未选轨中性灰 #EFEDE7/选中墨黑、单选墨黑、清理缓存墨黑实心、FilterChip 选中中性米灰（非薰衣草紫）。
- 底色 #F7F6F2（浅，命中 88–94%）/ #16130F（深）；contentPrimary #121211。
- 深色主题：开关切换正常、背景 #16130F、按钮反色正确；200% 字体冷启动文字完整无溢出。
- 证据：`android/build/verify/ui-p2/`（home/drawer/tags/settings/rail_wide/home_dark/settings_dark/font200_home/filter_chip + REPORT.md）。

## 评审记录
成员B 两轴 **PASS**（无 Blocker/Major）；Minor M1（M3 默认紫色容器角色缺失）/M2（注释）/M3（标题硬编码）已在 `a1613b7` 收口。

## 遗留（转 P3）
- 输入框（M3 OutlinedTextField：搜索/标签/重命名/同步/收笺）与弹层（ModalBottomSheet/AlertDialog）圆角仍沿用 M3 默认，未统一到 6dp/12dp。
- 「今天收下 N 条」副题缺 todayCount 数据源（需数据层新增，超本阶段范围）。
- 深色主题已代码级+实机抽检通过，P3 可再全局走查。