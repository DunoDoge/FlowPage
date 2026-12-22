# 验证记录：UI P1 — 导航与主页信息架构（IA）骨架

> 平台范围：仅 Android 独立应用。开发分支 `android/a/ui-p1`（自 `android/foundation-integration` HEAD `eab4802` 切出），已 FF 合并入 `android/foundation-integration`（合并后 HEAD `06350e4`，领先 main 129 提交，`main=0fc7042` 未动）。本次为 UI 对齐「P1 骨架」阶段（后续 P2 视觉 token、P3 其余页面）。

## 提交
- `bf22c21` feat(android): 导航与主页 IA 骨架（4 悬浮页签 / 资料库侧栏 / 流笺头部 / 标签页 / 移除整理页）
- `520b0aa` test(android): P1 导航 IA 用例（资料库侧栏 / 标签页 / 回收站管理 / 4 页签）并适配去 chips 与整理页迁移
- `06350e4` fix(android): P1 评审 Minor（回收站入口门控 / 长名回归 / 收起单测 / 清死代码）

## 范围与实现
- **导航 4 页签**：笺流 / 标签 / 同步 / 设置（圆角悬浮页签 + 选中胶囊高亮）；「收藏」更名「笺流」；新增「标签」页。
- **主页**：34fp Bold「流笺」标题 + 右侧深色「收笺」小按钮（ink 底反白）；**移除智能视图 chips 行**；保留搜索、排序、（搜索/文件夹/标签）条件 chips。
- **资料库侧栏**：<1000dp 模态抽屉（左上「资料库」开合 + 遮罩点击关闭）；≥1000dp 停靠栏（左侧、可收起、推挤内容）。三段复用既有 VM/查询、无并行查询与数据层改动：智能视图（全部/未读/星标/归档/回收站 → 唯一查询 filter）、文件夹树（层级/展开/含后代计数/点击直属过滤/新建-改名-移动-删除）、标签（计数 + 点击 tagFilter）。
- **标签页**：承接标签增删改+合并+计数（复用既有 Tag 能力；合并仍经 `TagFilterMigrationBus` 保 L20）。
- **移除独立「整理」页**：其文件夹树/标签/回收站能力并入侧栏与标签页；回收站=智能视图，行级恢复/彻底删除沿用详情；删除组管理（L18/L25）保留可达（「回收站管理」入口，且门控叠加 `organizerRepository!=null`）。
- **数据/VM 复用**，未改数据层/契约/schema；不回退 §5/§6（L14–L31）。

## 门禁真实结果（逐命令）
| 命令 | 结果 |
|---|---|
| `:app:testDebugUnitTest` | **518 tests / 0 failures / 0 errors / 0 skipped** |
| `:app:lintDebug` | **0 errors / 18 warnings** |
| `:app:assembleDebug` / `:app:assembleAndroidTest` | **BUILD SUCCESSFUL** |
| 设备定向 `connectedDebugAndroidTest`（核心 5 套件：LibrarySidebar/TagsScreen/TrashManagementContent/FlowPageAppNavigation/CollectionBatchSelection） | **28 / 28 通过，0 失败** |
| 设备回归 3 套件（DetailScreen/CollectionScreenState/CollectionRoomIntegration） | **26 / 26 通过，0 失败** |
| 合计设备用例 | **54 / 54 通过** |
| 平台中立 grep（`app/src`） | **无命中** |

## 能力不回退核对（L14–L31）
- 智能视图筛选 / 文件夹直属过滤 / 标签过滤 / 排序 / 搜索：侧栏驱动，主页列表随查询刷新。
- 批量选择（长按进入，8 动作 FlowRow）、详情（编辑/已读/星标/归档）、回收站行级恢复与彻底删除、删除组管理（恢复/彻底删除/清空/冲突）：均可用（验收实机走查：批量删除→回收站→管理内「恢复」→回收站清空）。
- L31 门控：`batchRepository`/`organizerRepository` 缺失时对应入口隐藏；回收站管理入口叠加 `organizerRepository!=null`。

## 设备验收（Android Studio 模拟器，硬性）
- 环境：AVD `Pixel_Tablet`（API36）；手机视口 1080×2340@440，宽屏 2560×1600@240（≈1706dp）验证停靠栏；验收后还原。
- 逐项：主页/抽屉（智能视图+文件夹+标签、过滤、遮罩关闭）/4 页签切换/标签页新建/宽屏停靠栏展开收起/批量/回收站恢复闭环/200% 字体渲染——均符合预期。
- 证据：`android/build/verify/ui-p1/`（home/drawer/tags/rail/… 截图、connected 日志、REPORT.md）。
- 环境限制观测（非 P1 缺陷）：长时压测后 AVD 严重降速，出现系统级冷启动 ANR（crash buffer 空、非 Java 崩溃；系统自带「设置」App 同样超时），建议在正常性能/硬件加速环境复核冷启动时延。

## 评审记录
- 成员B 两轴评审 **PASS**（无 Blocker/Major）；Minor M1–M4 已在 `06350e4` 收口（L28 长文件夹名回归迁移到 LibrarySidebarTest、宽屏停靠栏收起单测、回收站入口 L31 门控、清 OrganizerSection/pendingFolderFilter 死代码）。

## 遗留 / 待 P2（视觉 token）与 P3
- **P2 视觉 token（未做，专项处理）**：仍有绿色文字强调（资料库/排序/新建/标签计数）→ 应对齐墨黑主色；底色 `#F7F3EC`→`#F7F6F2`；正文偏棕→`#121211`；分割线/danger 色；「N 条·回收站 M」→「今天收下 N 条」类文案；抽屉过渡动画；深色胶囊对比度。
- **P3**：标签页/详情/阅读/设置等页按新 token 统一收口。
- 停靠栏 ≥1000dp 已由单测 + 宽屏实机验证；正常性能设备建议复核冷启动时延。