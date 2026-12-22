# 验证记录：collection 6.5 详情领域层（一次提交 / 显式状态 / 对象可用性 / generation 守卫）

> 平台范围：仅 Android 独立应用。开发分支 `android/a/detail`（自 `android/foundation-integration` HEAD `29abc1c` 切出），已 FF 合并入 `android/foundation-integration`（合并后 HEAD `988a0d1`，领先 main 104 提交，`main=0fc7042` 未动）。矩阵：**L21、L22、L23、L26、L27**。UI（DetailScreen/ViewModel 生产接线）属 6.8，本任务只做数据/领域层与可测试 VM 逻辑，不暴露 UI 入口。

## 提交
- `b088ba2` feat(library): 6.5 详情一次提交与单条已读星标归档
- `98208f1` test(library): 6.5 DetailViewModel generation 守卫与详情写设备用例
- `988a0d1` fix(library): 6.5 标签变更纳入同步意图并回读返回详情（评审 Blocker B1 修复）

## 实现要点
- **L21 一次一致提交**：`LibraryWriteCoordinator.updateDetail(id, DetailEdit, op)` 在 `runIdempotent` 单事务一次写 title（变化时 `BookmarkSortKeys` 重算并 `updateSortKeys` 重排）+ folder（`update()` foundation 列）+ note（`updateNote`）+ tags（仅变化时 `deleteForBookmark+attachTags` 整体替换）。返回对象回读，`titleInitial/titleSortKey/note/rev` 均为新值；编辑失败（对象不存在）零变化。
- **版本/outbox 口径（B-04）**：`note` 为 LOCAL-ONLY → 纯 note 变更不 bump、不产 outbox；tag 关系内嵌 bookmark payload → **tags 集合变化纳入 versionBumped**，与 title/folder 变化一样 `rev+1/modifiedAt=now` 并产 1 条 BOOKMARK outbox（对齐 `replaceTags` 与 6.4 merge/delete）。
- **L22/L23 单条业务态**：`setReadState/setStarred/setArchived` 读当前三列只改目标维度、`updateBusinessState` 直写；LOCAL-ONLY，不动 `rev/modifiedAt`、不产 outbox；对象不存在返回 `LOCAL_WRITE_FAILED`。归档后详情仍 `Available`（不腾空），默认流由查询层排除归档。
- **L26/L27 DetailViewModel + DetailState**：`DetailState` sealed（`Unavailable` / `Loading(generation)` / `Available(bookmark, selectionGeneration)`）；`DetailViewModel` 用 `selectedId + selectionGeneration` 单状态流，`flatMapLatest` + `id+generation filter` 双守卫；切对象/同 id 新 generation 递增，旧迟到响应丢弃不覆盖；`bookmark==null`（彻底删/墓碑=行消失）或 `deletedAt!=null`（软删）→ `Unavailable`（关普通入口），普通星标/已读/归档变化原地更新 `Available`。
- **支撑修复**：`EntityMappers` 补 `Bookmark` 双向映射 `summary/note/readState/starred/archived/titleInitial/titleSortKey`（此前 `observeBookmark` 读回的业务列恒为默认值——同类于 6.3 的 deletionGroupId 映射缺陷）。

## 契约 / schema 影响面
- **无 schema 变更**：未改 DB 版本/列/migration；`BookmarkDao.updateNote` 复用既有 `note` 列（参数化 UPDATE）。
- 契约 additive：`DetailEdit`（title/note/folderId/tagNames）+ 独立接口 `DetailWriteRepository : LibraryRepository`（updateDetail/setReadState/setStarred/setArchived）。独立接口避免波及既有 `FakeCollectionRepository` 等实现者；`RoomLibraryRepository` 与 `FakeLibraryRepository` 实现之，写路径仍委托同一 `LibraryWriteCoordinator`。

## 门禁真实结果（逐命令）
| 命令 | 结果 |
|---|---|
| `./gradlew :app:testDebugUnitTest` | **BUILD SUCCESSFUL**；**498 tests / 0 failures / 0 errors / 0 skipped**（86 测试类；较 6.4 的 490 新增 DetailViewModelTest 8 + DetailWrite 相关） |
| `./gradlew :app:lintDebug` | **0 errors / 18 warnings**（与基线一致） |
| `./gradlew :app:assembleDebug` / `:app:assembleAndroidTest` | **BUILD SUCCESSFUL** |
| 设备 `connectedDebugAndroidTest`（DetailWriteInstrumentedTest） | **7 tests / 0 failures / 0 errors**（连跑 2 轮确定性一致） |
| 冷启动 3 轮（force-stop + `am start -W`） | 均 `COLD`、FATAL EXCEPTION=0、前台 `com.dunodoge.flowpage/.app.MainActivity`、主界面正常渲染 |

独立验收（成员B / team-result-verifier，强制 `--rerun-tasks --no-build-cache`）：`VERDICT: PASS`。

## 能力矩阵
| ID | 证据 |
|---|---|
| L21 详情编辑标题/备注/文件夹/标签一次一致提交；失败保留输入；标题重排 | `DetailWriteInstrumentedTest.updateDetailCommitsTitleNoteFolderAndTagsTogether`（单事务、titleInitial 重排、返回新 sortKey）、`updateDetailOnMissingObjectFailsWithoutSideEffects`；`DetailViewModelTest.editFailureKeepsStoredObjectAndReturnsError` |
| L22 显式已读/未读，离线本地即时 | `DetailWriteInstrumentedTest.singleBusinessStateChangesDoNotBumpRevOrEnqueueOutbox`（rev 不变、0 outbox）；`setReadState` 直写 |
| L23 星标/归档驱动视图、默认流排除归档 | `singleBusinessStateChanges...`（star/archive 本地即时）；`DetailViewModelTest.archivedSelectionStaysAvailable`（归档后仍 Available，不腾空） |
| L26 对象删除/不可用后一致腾空（软删关普通入口、墓碑取消内容） | `DetailWriteInstrumentedTest.softDeleteThenPurgeMakeObservationUnusable`（软删 deletedAt→Unavailable、彻底删行消失→Unavailable）；`DetailViewModelTest.softDeletedSelectionBecomesUnavailable`/`purgedSelectionBecomesUnavailable` |
| L27 旧列表/搜索/详情响应不覆盖新条件/对象（generation+id 守卫） | `DetailViewModelTest.switchingSelectionDropsStaleResponseForOldObject`、`sameIdNewGenerationDropsStaleResponse`（旧迟到响应丢弃） |
| B-04 tag 关系随 bookmark payload 同步（评审 Blocker B1 修复点） | `DetailWriteInstrumentedTest.tagOnlyChangeBumpsRevAndEnqueuesOneOutbox`（仅标签变更 → rev=2 且恰 1 条 BOOKMARK outbox） |

## 评审与修复记录（成员B 两轴评审 NEEDS_CHANGES → 复验 PASS）
- **B1【Blocker】**：初版 `updateDetail` 把 tags 视为 local-only，纯标签变更不 bump/不产 outbox，违反 B-04 且与 `replaceTags`/6.4 冲突。修复：计算 `tagsChanged`（当前 `tagIdsOf`→nameKey 集 vs `edit.tagNames` nameKey 集），`versionBumped = title||folder||tags`，仅变化才重建关联；补设备用例。
- **M2**：返回对象 sortKey 为旧值 → 改为 execute 末尾回读 `findById().toModel()`。
- **M5**：补 `archivedSelectionStaysAvailable`、`sameIdNewGenerationDropsStaleResponse`、仅标签变更 outbox 用例、编辑失败零变化用例。
- Standards/Spec 其余项（单事务、业务态不动 rev、generation 守卫、平台中立、无 schema 变更、未破坏 5.6）均 PASS。

## 设备复验（Android Studio 模拟器，硬性）
- 环境：AVD `Pixel_Tablet`（API36，Android 16），headless `-no-window -gpu swiftshader_indirect`，`sys.boot_completed=1`。
- 流程：`assembleDebug` → `adb install -r` → `am start -W` 冷启动 ×3 → 定向 `connectedDebugAndroidTest`（DetailWriteInstrumentedTest）×2 → `VERDICT: PASS`。
- 证据目录：`android/build/verify/detail-6.5/`（`b_coldstart.png`、`b_coldstart_dump.xml`、`b_connected_run.log`、`b_connected_result.xml`(7/0/0)、`b_unit_detailvm_result.xml`(8/0)、`b_verification_report.md`）。

## 遗留 / 已知限制
- **M3（既有同步口径遗留）**：`attachTags` 新建 tag 时不产 TAG upsert；与 6.4 的 TAG 远端删除意图同属标签远端一致性议题，转同步章节统一处理。
- **M4 / 6.8 接线**：`DetailViewModel` 未接入生产导航/DI；`AppContainer/LocalDataModule` 目前暴露 `LibraryRepository`，6.8 建 DetailScreen 时需暴露 `DetailWriteRepository` 子接口并接线。6.5 不暴露 UI 入口（未验证能力无入口）。
- L27 守卫与归档不腾空为纯 VM 逻辑，由 JVM 单测（DetailViewModelTest）覆盖；androidTest 覆盖真实 Room 写语义与可用性判定，二者互补。