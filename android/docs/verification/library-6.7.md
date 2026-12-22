# 验证记录：collection 6.7 Organizer UI（文件夹树 · 标签管理 · 回收站恢复冲突 · 长名称 · 入口门控）

> 平台范围：仅 Android 独立应用。开发分支 `android/a/organizer`（自 `android/foundation-integration` HEAD `1c4baa8` 切出），已 FF 合并入 `android/foundation-integration`（合并后 HEAD `9c6dfec`，领先 main 120 提交，`main=0fc7042` 未动）。矩阵：**L16、L17、L18、L19、L20、L28、L31**。

## 提交
- `660a3dd` feat(library): 6.7 删除组读取与 Organizer 仓储窄接口（阶段一数据层）
- `b75c8d4` test(library): 6.7 删除组读取与恢复冲突设备用例
- `49ebf73` feat(library): 6.7 L20 标签筛选迁移总线并接入 Collection
- `a7d1825` feat(library): 6.7 Organizer 三段界面与导航入口
- `5ea0601` test(library): 6.7 Organizer 视图模型与界面用例
- `c33622f` feat(library): 6.7 L18 删除组成员读取与单条恢复数据口（评审 B1）
- `24f9520` feat(library): 6.7 Organizer 单条恢复与文件夹改名/移动 UI（评审 M1/M2）
- `efb5278` test(library): 6.7 单条恢复/改名/移动用例与成员读取设备用例
- `9c6dfec` test(library): 6.7 修复 OrganizerScreenTest 同用例双 setContent（设备验收发现）

## 实现要点
- **数据层补口（阶段一）**：新增 `DeletionGroupSummary(groupId, rootFolderName?, folderCount, bookmarkCount)` + `observeDeletionGroups()`（combine 已删 folder/bookmark 聚合，root=组内最上层 folder 名，纯书签组 null）；`DeletionGroupMember(bookmarkId, title)` + `observeDeletionGroupMembers(groupId)`（单条恢复成员读取）；窄接口 `OrganizerRepository`（observeDeletionGroups/observeDeletionGroupMembers/observeFolders/observeTagCounts + deleteFolderTree/restoreDeletionGroup/purgeDeletionGroup/emptyTrash + createTag/renameTag/mergeTag/deleteTag）由 `RoomLibraryRepository`/`FakeLibraryRepository` 实现，`LocalDataModule/AppContainer/FeatureDependencies` 暴露。
- **L16 文件夹树**：`visibleFolders`（祖先展开才可见）+ 层级缩进 + `subtreeBookmarkCount` 含后代计数；点文件夹回调 `onOpenFolder`→回笺流经 `CollectionViewModel.applyFolderFilter` 按 folderId 过滤**只显直属**（复用现有查询，无并行查询）；箭头下钻。
- **L17 新建/改名/移动**：走 `createFolder/renameFolder/moveFolder`；重名/移入自身或子孙由仓储返回稳定错误→可读消息、**零关系变化**（单测断言）。
- **L18 回收站与恢复**：删除组卡片（rootFolderName/计数）；**整组恢复** + **单条恢复**（展开组→`observeDeletionGroupMembers` 列成员→`restoreSingle` 调 `RestoreCommand(groupId, bookmarkIds=setOf(id))` 恢复该书签+仍有效祖先、其余留回收站）；彻底删除/清空（确认，不可恢复提示含数量）；恢复同名冲突→`RestoreConflictPrompt` 显式改名重试或取消，**绝不静默改归属**。
- **L19 标签管理**：列表+计数、新建/改名/合并/删除实时更新（复用 6.4 数据层，合并不删书签、复合关联去重）。
- **L20 跨屏迁移**：`TagFilterMigrationBus`（SharedFlow replay=1）——Organizer 合并成功 emit `TagMergeOutcome.filterMigration`；`CollectionViewModel` init 收集并经 `LibraryQueryReducer.onTagMerged` 对持久化 query 迁移（源→目标 + queryGeneration+1），合并后当前标签筛选不意外为空。
- **L28**：树/标签/组名列表 `maxLines=1 + TextOverflow.Ellipsis`；改名/冲突对话框展示**完整名称**。
- **L31**：`organizerRepository=null` 时 Collection「整理」入口隐藏、Organizer 显示不可用；动作均来自固定已验证集合，无占位。

## 契约 / schema 影响面
- **无 schema 变更**（未改 DB 版本/实体列/migration；deletionGroupId/deletedAt 列已存在）。
- 契约 additive：`DeletionGroupSummary`、`DeletionGroupMember`（LibraryContracts）、`OrganizerRepository`（CollectionContracts）；DAOs 仅新增参数化 `@Query` 与投影。`TagFilterMigrationBus` 为进程内非持久件。

## 门禁真实结果（逐命令）
| 命令 | 结果 |
|---|---|
| `:app:testDebugUnitTest` | **513 tests / 0 failures / 0 errors / 0 skipped**（88 类；含 OrganizerViewModelTest 8、FolderTreeRulesTest 13、DeletionGroup* 等） |
| `:app:lintDebug` | **0 errors / 18 warnings**（与基线一致） |
| `:app:assembleDebug` / `:app:assembleAndroidTest` | **BUILD SUCCESSFUL** |
| 设备 `OrganizerScreenTest` + `DeletionGroupReadInstrumentedTest`（connected） | **10 tests / 0 failures / 0 errors**（两轮 + Lead 复核一轮均 10/10） |
| 冷启动 ×3（Pixel_Tablet API36） | COLD / FATAL=0 / 前台 MainActivity / 「整理」入口可达三页签 |
| 200% 字体抽检 | 主页/Organizer 文件夹页/回收站页正常渲染、文字完整不重叠 |

## 能力矩阵
| ID | 证据 |
|---|---|
| L16 树层级/展开/含后代计数/直属下钻 | `OrganizerViewModelTest`（树层级+subtreeBookmarkCount）、`OrganizerScreenTest.folderTreeRendersHierarchyAndNotifiesOnClick`、`applyFolderFilter` 直属过滤 |
| L17 新建/改名/移动同父唯一禁循环零变化 | `OrganizerViewModelTest.illegalRenameReportsErrorAndChangesNothing`、`illegalMoveIntoDescendantChangesNothing` |
| L18 子树回收/整组+单条恢复/冲突显式 | `DeletionGroupReadInstrumentedTest`（subtree delete→组计数/rootName；restore 冲突零应用；clean restore；**singleItemRestoreRevealsOneMemberAndKeepsOthersTrashed**）、`OrganizerScreenTest.expandedTrashGroupShowsMembersWithRestore` |
| L19 标签四操作实时计数不删书签 | 复用 6.4 数据层（`TagManagementInstrumentedTest`）+ Organizer `tagListShowsAndCreateFires` |
| L20 合并后筛选迁移不意外为空 | `OrganizerViewModelTest`（合并 emit→CollectionViewModel 迁移到 target） |
| L28 长名称省略详情完整 | `OrganizerScreenTest.longFolderNameIsTruncatedButPresent` + 改名/冲突对话框完整名 |
| L31 未验证动作无入口 | `OrganizerScreenTest.unavailableShowsMessageAndNoSections` + 生产接线入口可见 |

## 评审与设备验收记录
- 成员B 两轴评审首轮 **NEEDS_CHANGES**：Blocker B1（L18 单条恢复缺失）+ Major M1（改名 UI 死参数）/M2（移动 UI 缺失）+ Minor N3（bus replay）。均已修复（`c33622f`/`24f9520`/`efb5278`）。
- 设备验收首轮 **FAIL**：`OrganizerScreenTest.trashGroupCardAndConflictDialogRender` 同一 `@Test` 两次 `setContent` 致 `IllegalStateException: already set content`（**测试用例缺陷，非产品缺陷**；其余 9/10 用例 + 真机端到端冲突框均 PASS）。修复为单 setContent + mutableState 切换（`9c6dfec`），两轮 connected + Lead 复核均 **10/10**。

## 设备复验（Android Studio 模拟器，硬性）
- 环境：AVD `Pixel_Tablet`（API36，Android 16），as-found 视口 1080×2340@440。
- 证据目录：`android/build/verify/organizer-6.7/`（connected_run/rerun.log、connected_result.xml、coldstart/folder_tab/trash_tab/conflict_dialog/font200_*.png/dump、verification_report.md）。

## 遗留 / 已知限制
- **单条恢复成员列表仅书签**（`DeletionGroupMember.isFolder` 预留未用）：folder 级单条恢复走整组/祖先链逻辑；恢复子树单条书签（spec Scenario 主路径）已实现。
- **删除文件夹二次确认**用树节点名称 + `subtreeBookmarkCount` 作提示（`deleteFolderTree` 无独立只读 preview API）；如需真实 affectedCount 预览可后续补只读 preview 方法。
- **L20 总线进程内**（replay=1）：跨进程/重启的筛选迁移不在本机制范围（filter 本身随 SavedStateHandle 持久化）。
- Organizer 无分层 BackHandler（无批量/弹层临时态需特殊收束；对话框由 AlertDialog 自管 dismiss）。
- 单条恢复 folder 成员（子树中单独恢复某文件夹）留待需时扩展。