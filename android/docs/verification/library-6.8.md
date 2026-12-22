# 验证记录：collection 6.8 详情/回收站 UI（一次提交 · 已读/星标/归档 · 回收站确认 · 对象腾空）

> 平台范围：仅 Android 独立应用。开发分支 `android/a/detail-ui`（自 `android/foundation-integration` HEAD `ee3faeb` 切出），已 FF 合并入 `android/foundation-integration`（合并后 HEAD `3c24ae6`，领先 main 124 提交，`main=0fc7042` 未动）。矩阵：**L21-L29**。

## 提交
- `8cd92d5` feat(library): 6.8 详情正式 UI（DetailScreen 接 DetailViewModel：一次提交/已读星标归档/回收站确认/腾空）
- `015688f` test(library): 6.8 详情 UI 设备用例与一次提交/恢复单测
- `3c24ae6` fix(library): 6.8 预填详情现有标签，仅改标题/备注不再清空标签（评审 B1）

## 实现要点
- **接线**：`FeatureDependencies` 增 `detailRepository: DetailWriteRepository?`，`AppContainer` 接生产 `RoomLibraryRepository`；Collection 侧 factory 建 `DetailViewModel`。**选中事实源单一**：`CollectionViewModel.selectedId`（SavedStateHandle）仍是唯一写者，`LaunchedEffect(selectedId)` 单向镜像到 DetailViewModel（`selectBookmark/clearSelection`），无与批量 `selectedIds` 双写。
- **L21 一次提交**：详情表单将 title+note+folder+tags 组为 `DetailEdit` 一次 `updateDetail`；失败保留输入并显示错误；标题变化重排排序键。标签框**预填当前标签**（`BookmarkTagReader.tagNamesOf` + `DetailState.Available.tagNames`），仅改标题/备注保存不清空标签（B1 修复）。
- **L22/L23**：已读/未读、星标、归档切换走 `DetailViewModel.setRead/setStar/setArchive`（LOCAL-ONLY 本地即时），详情就地更新；归档不腾空。
- **L24**：回收站恢复 `restoreBookmark` 保留仍有效文件夹/标签/星标/归档/已读。
- **L25**：彻底删除 / 清空回收站经 `DeleteForeverConfirmDialog` 明示「将永久删除 N 项，不可恢复」（单条 N=1、清空 N=trashed 计数），取消零变化。
- **L26**：`DetailState.Unavailable`（无选中/软删/彻底删/墓碑行消失）不渲染正文与操作入口并安全关闭；软删选中在非回收站视图 `clearSelection`，列表/选择收敛。
- **L27**：`DetailViewModel` `flatMapLatest` + id+generation 双守卫，旧迟到响应不覆盖新对象。
- **L28**：详情标题/备注多行可滚动完整可读；列表侧单行省略。
- **L29**：详情用 `AppBottomSheet`，系统返回先关弹层（`clearSelection`），保留已提交结果与列表上下文。

## 契约 / schema 影响面
- **无 schema 变更**。
- 契约 additive：`BookmarkTagReader { tagNamesOf }` 只读窄口（Room/Fake 提供）；`DetailState.Available` 增 `tagNames` 默认字段；`DetailEdit`/`DetailWriteRepository` 语义不变（6.5 既有调用处不受影响）；`FeatureDependencies` 增可空 `detailRepository`；`CollectionViewModel` 增 `emptyTrash()`。

## 门禁真实结果（逐命令）
| 命令 | 结果 |
|---|---|
| `:app:testDebugUnitTest` | **516 tests / 0 failures / 0 errors / 0 skipped**（DetailViewModelTest 11；含一次提交/恢复/预填/守卫用例） |
| `:app:lintDebug` | **0 errors / 18 warnings**（与基线一致） |
| `:app:assembleDebug` / `:app:assembleAndroidTest` | **BUILD SUCCESSFUL** |
| 设备 `DetailScreenTest` + `DetailWriteInstrumentedTest`（connected） | **22 tests / 0 failures / 0 errors**（连跑 2 轮均 22/22） |
| 冷启动 ×3（Pixel_Tablet API36） | 均 COLD（3807/2963/2891ms）/ FATAL=0 / 前台 MainActivity / UI 正常 |
| 200% 字体 | COLD / FATAL=0 / 文字放大完整不重叠 |

## 能力矩阵
| ID | 证据 |
|---|---|
| L21 详情一次提交一致生效/失败保留输入/标题重排 | `DetailScreenTest.saveSubmitsTitleNoteFolderTagsInOneCommit`、`DetailWriteInstrumentedTest.updateDetailCommitsTitleNoteFolderAndTagsTogether`、`DetailViewModelTest.editFailureKeepsStoredObjectAndReturnsError` |
| L22 显式已读/未读本地即时 | `DetailWriteInstrumentedTest.singleBusinessStateChangesDoNotBumpRevOrEnqueueOutbox` |
| L23 星标/归档驱动视图、归档不腾空 | `singleBusinessStateChanges...` + `DetailViewModelTest.archivedSelectionStaysAvailable` |
| L24 回收站恢复保持状态 | `DetailViewModelTest.restoreAfterSoftDeleteKeepsBusinessState` |
| L25 彻底删除/清空明确不可恢复+数量、取消零变化 | `DeleteForeverConfirmDialog`（"永久删除 N 项，不可恢复"）+ `DetailScreenTest` 取消确认用例 |
| L26 对象消失全界面腾空 | `DetailWriteInstrumentedTest.softDeleteThenPurgeMakeObservationUnusable` + `DetailViewModelTest.softDeletedSelectionBecomesUnavailable/purgedSelectionBecomesUnavailable` |
| L27 旧响应不覆盖新对象 | `DetailViewModelTest.switchingSelectionDropsStaleResponseForOldObject/sameIdNewGenerationDropsStaleResponse` |
| L28 长名详情完整可读 | 详情多行可滚；`DetailScreenTest` 长文本用例 |
| L29 返回保留已提交结果 | `AppBottomSheet` onDismiss=clearSelection；列表上下文保留 |
| B1（标签不丢失，回归） | `DetailScreenTest.saveTitleOnlyKeepsExistingTags`、`explicitlyClearingTagsSavesEmptySet`、`editingTagsSavesNewValues`、`roomTagNamesOfReflectsCurrentTags` + `DetailViewModelTest.detailExposesCurrentTagNamesForPrefill` |

## 评审与验收记录
- 成员B 两轴评审 NEEDS_CHANGES：**B1【Blocker 数据丢失】**（详情标签框初始空 → 保存清空全部标签）已修复（`3c24ae6`，预填现有标签 + `BookmarkTagReader`）；Minor 记遗留。
- 设备验收（Lead 执行）：DetailScreenTest + DetailWriteInstrumentedTest 22/22×2；冷启动 3 轮稳定；200% 字体安全。注：前一验收子会话在跑用例前中断，改由 Lead 真实执行并留证（`android/build/verify/detail-ui-6.8/`）。

## 遗留 / 已知限制
- 详情标签输入「未改动时预填、保存不回写冗余」已由 B1 方案解决；标签框为逗号分隔文本输入（无 tag chips 选择器）。
- M2 恢复仅 fake 覆盖（真实 Room 语义依赖 6.3 删除组数据层）；M3 `emptyTrash` 成功消息不含数量（无害）；M4 桥接一帧延迟（可接受）。
- 批量选择「消失项随分页窗口 prune」仍未接 Route（沿 §6.6 M1 已知限制），本次保证详情腾空与单对象 L26 收敛。