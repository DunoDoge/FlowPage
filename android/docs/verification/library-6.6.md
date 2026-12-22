# 验证记录：collection 6.6 批量/选择 UI（多选 · 真实分项结果 · 返回分层 · 入口门控）

> 平台范围：仅 Android 独立应用。开发分支 `android/a/batch-ui`（自 `android/foundation-integration` HEAD `bfe74f9` 切出），已 FF 合并入 `android/foundation-integration`（合并后 HEAD `7cdeae0`，领先 main 110 提交，`main=0fc7042` 未动）。矩阵：**L14、L15、L29、L31**。

## 提交
- `3efad1f` feat(library): 6.6 批量选择状态与真实分项结果
- `b58a7a5` feat(library): 6.6 批量操作栏与返回分层
- `4faf485` test(library): 6.6 批量选择 Compose 用例与分项结果单测
- `d0a6885` test(library): 6.6 补跳过分项与返回分层设备用例（评审 Minor M2）
- `7cdeae0` fix(library): 6.6 批量动作栏 FlowRow 换行并修窄视口用例（设备验收发现）

## 实现要点
- **L14 多选（只存 ID）**：`BatchSelectionState` sealed(`Idle` / `Active(Set<BookmarkId>)`)，选择只存 ID 不存对象；`enter/toggle/selectAll/exit/pruneSelection`（与现存 ID 求交收敛）。批量动作走既有 `BatchWriteCoordinator`（6.1）一次执行、Room Flow 一次刷新。
- **L15 真实分项**：`runBatch` 构造 `BatchBookmarkCommand(selectedIds, action, targetFolderId)`→`BatchWriteRepository.executeBatch`→`BatchOperationReport`；`toCollectionMessage`：失败→ERROR、仅跳过→INFO、全成功→SUCCESS，文案「成功 N · 跳过 M · 失败 K」真实计数，**失败绝不冒成功**；`actionState` 防连点。消失项在 `BatchWriteCoordinator` 内按最新事实 SKIPPED。
- **L29 返回分层**：纯函数 `resolveCollectionBackTarget`（确认框→移动选择器→批量态→NONE），`CollectionRoute` 单一 `BackHandler` 按优先级收束，NONE 时不消费交回导航；退批量态保留列表滚动上下文。
- **L31 入口门控**：`BatchActionRegistry` 仅暴露 6.1 已验证的 8 个 `BatchAction`（MOVE + 读/星/归档开/关 + DELETE），未验证整理动作不入菜单；`FeatureDependencies.batchRepository` 为 null 时屏幕完全不渲染批量入口（无占位）。
- **UI**：`BookmarkRow` 长按进入选择、选择态点击切换并高亮/勾选；`BatchSelectionBar`（已选 N/全选/取消 + 注册表动作，**FlowRow 换行**使窄屏全部动作可见）；移动→文件夹选择器；删除→确认对话框（软删入回收站，可恢复，与 6.3 语义一致；彻底删除属 6.8）。

## 契约 / schema 影响面
- **无 schema 变更**（未改 DB 版本/实体/migration）。
- 契约 additive：新增窄接口 `BatchWriteRepository { suspend fun executeBatch(...) }`；`RoomLibraryRepository` 实现（其 `executeBatch` 改 override）、`FakeLibraryRepository` 实现；`LocalDataModule`/`AppContainer`/`FeatureDependencies` 暴露 `batchRepository`（nullable）。`DetailWriteRepository`/`LibraryRepository` 未改。

## 门禁真实结果（逐命令）
| 命令 | 结果 |
|---|---|
| `:app:testDebugUnitTest` | **505 tests / 0 failures / 0 errors / 0 skipped**（87 类；含 CollectionViewModel 批量、BatchActionRegistry、BatchWriteCoordinator 套件） |
| `:app:lintDebug` | **0 errors / 18 warnings**（与基线一致） |
| `:app:assembleDebug` / `:app:assembleAndroidTest` | **BUILD SUCCESSFUL** |
| 设备 `CollectionBatchSelectionTest`（窄视口 1080x2340@440≈393dp） | **7 tests / 0 failures** |
| 设备 `CollectionBatchSelectionTest`（原生平板 2560x1600@320≈1280dp） | **7 tests / 0 failures** |
| 冷启动 ×3（Pixel_Tablet API36） | COLD / FATAL=0 / 前台 MainActivity / UI 正常；长按进入批量态、动作栏 8 项全部在屏 |

独立验收（成员B / team-result-verifier）：首轮 **FAIL**（窄视口动作栏 DELETE 离屏致 2 用例失败，属测试/视口健壮性）→ 修复（FlowRow + performScrollTo）→ 复验 **VERDICT: PASS**（两视口均 7/7）。

## 能力矩阵
| ID | 证据 |
|---|---|
| L14 多选移动/已读/星标/归档/删除一次执行；选择只存 ID | `CollectionViewModelTest`（只存 ID/全选/prune/退出）、`BatchWriteCoordinatorInstrumented`(6.1)、`CollectionBatchSelectionTest`（多选计数/动作栏）、设备端长按进入批量态 |
| L15 成功/跳过/失败真实分项，消失项跳过，失败不冒成功 | `CollectionViewModelTest.runBatchMapsPartialReport...ERROR`（部分失败）、`runBatchSkippedOnlyReportUsesInfoToneWithoutFailure`（跳过→INFO）；`BatchWriteCoordinator` SKIPPED 语义 |
| L29 返回分层 菜单/选择器→批量态→详情→页面历史 | `BatchActionRegistryTest.resolveCollectionBackTarget` 四档优先级 + `CollectionBatchSelectionTest.firstBackExitsSelectionThenBackFallsThroughToNavigation`（首次退批量态保留列表、再次下传导航） |
| L31 未验证整理动作不入菜单/注册表与矩阵一致 | `BatchActionRegistryTest`（注册表=BatchAction.values()、size8）+ `CollectionBatchSelectionTest.batchEntryHiddenWhenNoBatchRepository` |

## 设备复验（Android Studio 模拟器，硬性）
- 环境：AVD `Pixel_Tablet`（API36，Android 16），headless `-no-window -gpu swiftshader_indirect`。
- 双视口：`wm size 1080x2340 + wm density 440`（≈393dp）与 `wm size reset + wm density reset`（2560x1600@320≈1280dp）各跑 `connectedDebugAndroidTest CollectionBatchSelectionTest` → 均 7/7；结束后还原 as-found。
- 证据目录：`android/build/verify/batch-6.6/`（`reverify_narrow_result.xml`、`reverify_native_result.xml`、`reverify_coldstart.png`、`reverify_selection.png`、`reverify_report.md` 等）。

## 遗留 / 已知限制
- **M1（分页窗口收敛）**：`pruneSelection` 已有 API 与单测，但 Route 未对分页「已加载窗口」逐帧求交（分页仅持已加载页，全量可见 ID 求交会误删翻页外选中）。消失项在批量执行时由 `BatchWriteCoordinator` 分类为 SKIPPED，完成后退出选择；规格 Scenario 字面满足。整理页（6.7）整合分页窗口时统一处理。
- **M3**：批量 `actionBusy` 与详情/单条操作共用同一 busy 标志（互斥过宽，无功能错误）。
- **M4**：确认框/选择器关闭在 Route 单一 BackHandler 与内部组件（ModalBottomSheet/AlertDialog）自带 dismiss 间存在双处理路径（当前行为一致）。
- 批量「删除」= 软删除入回收站（可恢复）；彻底删除/回收站交互属 6.8。