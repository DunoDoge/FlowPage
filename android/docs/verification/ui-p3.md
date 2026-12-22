# 验证记录：UI P3 — 其余页面视觉收口（输入/弹层圆角统一 · token 一致性）

> 平台范围：仅 Android 独立应用。开发分支 `android/a/ui-p3`（自 `android/foundation-integration` HEAD `c634225` 切出），已 FF 合并入 `android/foundation-integration`（合并后 HEAD `11d8573`，领先 main 136 提交，`main=0fc7042` 未动）。仅视觉，未改 IA/数据/契约/schema。

## 提交
- `8da1cf9` style(android): P3 统一 Material3 Shapes 与弹层圆角
- `11d8573` style(android): P3 标签页标题改用 titleLarge token

## 改动文件（5）
`core/ui/theme/AppTokens.kt`（新增 `AppMaterialShapes`）、`core/ui/theme/FlowPageTheme.kt`（`MaterialTheme(shapes=AppMaterialShapes)`）、`core/ui/component/AppOverlays.kt`（`AppBottomSheet` 的 ModalBottomSheet 显式顶角 12dp）、`feature/tags/TagsScreen.kt`（标题走 `titleLarge` token）、`test/.../core/ui/AppTokensTest.kt`（形状断言）。

## 圆角统一
- **M3 Shapes 单一来源**：`extraSmall=6dp`（全站 `OutlinedTextField`：搜索/标签新建/重命名/同步/收笺/详情标题备注 等 → 6dp）、`small=8dp`（Chip）、`medium/large/extraLarge=12dp`（Card/AlertDialog/按钮）。M3 Button=胶囊(不读 scale)、AppButton 显式 6dp 未变。
- **ModalBottomSheet**：全仓仅 `AppOverlays.AppBottomSheet` 一处原生调用（Collection 5 处 sheet 均经此封装），单点钉顶角 12dp 覆盖全部；AlertDialog 继承 extraLarge=12dp。
- TagsScreen 标题硬编码 34sp → `AppTheme.typography.titleLarge`（视觉不变，防漂移）。

## 门禁真实结果
| 命令 | 结果 |
|---|---|
| `:app:testDebugUnitTest` | **519 tests / 0 failures / 0 errors / 0 skipped** |
| `:app:lintDebug` | **0 errors / 18 warnings** |
| `:app:assembleDebug` / `:app:assembleAndroidTest` | **BUILD SUCCESSFUL** |
| 设备定向回归（LibrarySidebar/FlowPageAppNavigation/DetailScreen/CollectionBatchSelection） | **33 tests / 0 failures** |
| 冷启动 | COLD、前台 MainActivity、无本应用 FATAL |

## 设备目检（截图 `android/build/verify/ui-p3/`）
- 输入框 6dp（标签新建/详情标题备注/新建文件夹对话框内嵌输入框）；ModalBottomSheet 12dp（详情/收笺/移动选择器）；AlertDialog 12dp（删除确认「移入回收站」、新建文件夹）。
- 深色主题反色正常；宽屏停靠栏 2560x1600@320(≈1280dp) 正常并还原；200% 字体文字完整（URL 合理省略）。
- 全 feature 层无 `Color(0x` 裸色、无裸 `fontSize=`。

## 评审记录
成员B 两轴 **PASS**（无 Blocker/Major）；Minor M1（AppShapes.large=16 与 material large=12 语义分叉，全仓未用）/M2（测试文件缺尾换行）可后续清理。

## 遗留 / 另议（范围外观察）
- **O1（功能缺陷，非 P3 引入）**：`SyncScreen.extraContent` 为死参数，导致「添加同步表单」UI 不可达——建议单独立项修复（属 §同步/§7 前后功能面）。
- **O2**：宽屏仍保留底部浮动页签（P1 IA 决定；产品基准宽屏可用停靠导航、无需底部页签），如需可后续 IA 微调。
- **O3**：200% 字体下设置页末行轻微被页签遮挡（可滚动）。
- 收笺表单页标题仍「收下链接」（入口按钮已「收笺」），文案统一待定。

## UI 对齐阶段小结（P1→P3）
- P1：导航/主页 IA 骨架（4 悬浮页签、资料库侧栏、去 chips、流笺头、标签页、移除独立整理页）。
- P2：视觉 token（去绿、底色/墨色、字号 34/14/13/12、形状 6/12、深色）。
- P3：输入/弹层圆角统一、页面 token 收口。
均通过「两轴评审 + 真机验收」，`main=0fc7042` 全程未动。