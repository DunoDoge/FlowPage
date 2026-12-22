# 验证记录：UI 收口问题修复（同步表单不可达 O1 · 文案 · 设置页遮挡 O3 · 形状单源）

> 平台范围：仅 Android 独立应用。开发分支 `android/a/ui-fixes`（自 `android/foundation-integration` HEAD `e5f4eaf` 切出），已 FF 合并入 `android/foundation-integration`（合并后 HEAD `163c772`，领先 main 142 提交，`main=0fc7042` 未动）。仅 UI/必要修复，未改 IA/数据/契约/schema。

## 提交
- `f56a527` fix(android): 渲染 SyncScreen 的 extraContent 并补可达性测试（O1）
- `3b2de9e` fix(android): 收笺面板标题统一为「收笺」并与入口一致
- `e28b83b` fix(android): 设置页底部留白避免悬浮页签遮挡末行（O3）
- `db7b534` style(android): AppShapeTokens.large 与 Material large 统一为 12dp
- `163c772` test(android): 修复 SyncScreenTest running 态歧义断言并补末尾换行

## 修复要点
- **O1【功能缺陷·必修】**：`SyncScreen` 声明 `extraContent` 参数但函数体从未调用 → 「同步连接/添加表单」（`SyncSetupRoute`）不可达。修复：在渲染体「立即同步」/LoadingState 之后调用 `extraContent?.invoke()`，表单可达；新增 `SyncScreenTest`（2 用例：普通渲染 + running 态并存）。
- **文案**：收笺面板标题「收下链接」→「收笺」（与主页入口按钮一致）；`SystemIntakeEntryInstrumentedTest` 定位同步更新。
- **O3**：设置页滚动容器底部内边距 88dp，200% 字体末行不再被悬浮页签遮挡。
- **AppShapes**：`AppShapeTokens.large` 16dp→12dp，`AppMaterialShapes.large` 复用 `AppShapes.large`，消除语义分叉（large 全仓未使用）。

## 门禁真实结果
| 命令 | 结果 |
|---|---|
| `:app:testDebugUnitTest` | **519 tests / 0 failures / 0 errors / 0 skipped** |
| `:app:lintDebug` | **0 errors / 18 warnings** |
| `:app:assembleDebug` / `:app:assembleAndroidTest` | **BUILD SUCCESSFUL** |
| 设备 `connectedDebugAndroidTest SyncScreenTest` | **2 tests / 0 failures** |
| 设备回归（FlowPageAppNavigation + LibrarySidebar） | **11 tests / 0 failures** |

## 设备验收（emulator-5554 Pixel_Tablet API36）
- **O1 实证**：同步页可见「同步配置（服务地址/账号/应用密码/验证并保存/同步正文快照）」，EditText 可聚焦输入（键入 URL 成功），表单**可达可操作**。
- 收笺页标题「收笺」；设置页 200% 字体滚到底末行与悬浮页签间隙约 290px **无遮挡**；冷启动无本应用 FATAL。
- 证据：`android/build/verify/ui-fixes/`（home/sync/sync_typed/intake/settings_200_bottom.png、connected 日志、REPORT.md）。

## 评审/验收记录
成员B 评审+验收：产品 4 项修复均正确；首轮因**新增测试用例** `rendersExtraContentAlongsideRunningState` 的断言歧义（`onNodeWithText("正在同步…")` 命中状态行+加载态 2 节点）判 FAIL；已由 `163c772` 改为 `onAllNodesWithText(...).onFirst()` + 断言 extraContent 可见 + 同步按钮禁用，设备复跑 **2/2** 通过。

## 遗留 / 另议
- **O2**：宽屏仍保留底部浮动页签（P1 IA 决定；若要对齐「宽屏用停靠导航无底部页签」需单独立项 IA 调整）。
- 运行态「正在同步…」在状态行与加载态重复显示（既有行为，非本批次引入，未改）。