# 验证记录：collection 6.4 标签管理（新建/改名/合并/删除 + 筛选原子迁移）

> 平台范围：仅 Android 独立应用。开发分支 `android/a/tag-management`（自 `android/foundation-integration` HEAD `ede0e52` 切出），已 FF 合并入 `android/foundation-integration`（合并后 HEAD `5398f23`，领先 main 100 提交，`main=0fc7042` 未动）。矩阵：**L19、L20**。

## 范围与语义（对照 design D11 / spec）
- **L19 标签新建/改名/合并/删除实时更新关联与计数**：合并不删 Bookmark；复合关联去重；删除标签只移除关联、不删 Bookmark。
- **L20 当前筛选随源标签合并原子迁移，无关标签不改筛选**：`LibraryQueryReducer.onTagMerged` 在当前筛选 tagId==源标签时迁移到目标并递增 generation，无关/null 不变。
- UI（Organizer 标签管理页面/操作入口）属 **6.7**，本任务只做数据层 + reducer，不新增 UI 入口，符合「未实现整理能力不提供占位入口」。

## 提交
- `b12063b` feat(library): 6.4 标签新建/改名/合并/删除单事务与关联去重
- `f31a7de` test(library): 6.4 reducer 筛选迁移与标签命令设备用例
- `7573f82` test(library): 修复 6.4 设备用例协程上下文（seed helper 声明 suspend）
- `5c12abd` fix(library): 6.4 标签改名同名短路 no-op 与 decodeTag 操作类型标注
- `5398f23` fix(library): 修复 Pager 复用 PagingSource 致冷启动崩溃（工厂每次返回新实例）——**真机验收发现的既有阻塞缺陷**，详见「修复记录」

## 实现要点
- **单写路径**：四个命令全部走 `LibraryWriteCoordinator` 的 `runIdempotent`（单事务 + operationId 幂等 + 失败整体回滚），不新增并行写路径/DAO。
  - `createTag`：trim；空名→`LOCAL_WRITE_FAILED`；`nameKey` 唯一、等名**复用**既有 Tag（幂等）；新建 `TagEntity(rev=1)`。
  - `renameTag`：目标缺失→`LOCAL_WRITE_FAILED`；与**其它** tag 的 nameKey 冲突→`TAG_NAME_CONFLICT` 且**零变化**（WriteAbort 回滚，无 receipt/outbox）；同名（含仅大小写差异）短路 no-op 不递增版本；否则更新 name/nameKey/rev+1。关联按 tag id 不变，不动 Bookmark。
  - `mergeTag`（单事务，顺序严格）：①对源标签的全部 bookmark 插入 `(bookmark,target)` 关联（`OnConflict.IGNORE` 去重，已含 target 的不生重复行）→②删除 `(bookmark,source)` 关联→③每个受影响 bookmark rev+1/modifiedAt→④删除源 tag 行。**绝不删 Bookmark**。每受影响 bookmark 产一条 BOOKMARK outbox（`subKey=BOOKMARK:<id>` 防 `(operationId,connectionId)` 主键冲突）。返回 `TagMergeOutcome(mergedBookmarkCount, filterMigration=TagFilterMigration(source,target))`。
  - `deleteTag`：删该 tag 的关联 + 删 tag 行 + 受影响 bookmark rev+1/modifiedAt + BOOKMARK outbox；**绝不删 Bookmark**；缺 tag 为幂等 no-op。
- **reducer（L20）**：`LibraryQueryReducer.onTagMerged(query, source, target)`——`query.tagId==source` 时返回 `copy(tagId=target, queryGeneration+1)`，否则原样返回。
- **同步口径**：`TAG` 为远端一等实体（`SyncEntityType.TAG`），`createTag`/`renameTag` 产 TAG upsert；`mergeTag`/`deleteTag` 按任务口径只产受影响 BOOKMARK outbox（见遗留）。

## 门禁真实结果（逐命令）
| 命令 | 结果 |
|---|---|
| `./gradlew :app:testDebugUnitTest` | **BUILD SUCCESSFUL**；**490 tests / 0 failures / 0 errors / 0 skipped**（85 测试类；较基线 488 新增 `LibraryQueryConditionReducerTest.onTagMerged*` 2 用例） |
| `./gradlew :app:lintDebug` | **0 errors / 18 warnings**（与基线一致，无新增） |
| `./gradlew :app:assembleDebug` | **BUILD SUCCESSFUL** |
| `./gradlew :app:assembleAndroidTest` | **BUILD SUCCESSFUL**（设备套件编译通过） |
| 设备 `connectedDebugAndroidTest`（TagManagementInstrumentedTest） | **8 tests / 0 failures / 0 errors**（连跑 2 轮确定性一致） |
| 设备 `connectedDebugAndroidTest`（TagManagement + LibraryPaging + LibraryRepository） | **26 tests / 0 failures / 0 errors** |
| 冷启动（3 轮 force-stop + `am start -W`） | 均 `LaunchState: COLD`、TotalTime ≈7.3–8.4s、FATAL EXCEPTION=0、前台 `com.dunodoge.flowpage/.app.MainActivity`；主界面正常渲染（截图+dump 存证） |
| `verifyDependencyLicenses` | PASS（依赖未变：ICU4J/Jsoup/Coil3） |

独立验收（成员B / team-result-verifier）对单测强制 `--rerun-tasks --no-build-cache` 实跑，`VERDICT: PASS`。

## 能力矩阵
| ID | 证据 |
|---|---|
| L19 标签新建/改名/合并/删除实时更新关联与计数；合并不删 Bookmark；复合关联去重 | `TagManagementInstrumentedTest`（合并去重+目标计数=union(3)+保 Bookmark / 删标签只删关联+保 Bookmark / 重名零变化 / 正常改名 rev1→2 / 等名复用+同 opId 重放幂等+空名失败 / 合并删除版本递增且每书签一条 outbox / 重放不重复累加与 outbox）；`FakeCollectionRepository`/`CollectionRepositoryContractTest` 契约语义 |
| L20 当前筛选随源标签合并迁移，无关标签不改筛选 | `LibraryQueryConditionReducerTest.onTagMergedMigratesActiveFilterToTargetAndBumpsGeneration`（源→目标、gen 7→8）、`onTagMergedLeavesUnrelatedOrNullFilterUnchanged`（无关/null 不变）；`CollectionQueryBatchTest.tagMergeMigratesOnlyTheMatchingFilter` |

## 设备复验（Android Studio 模拟器，硬性）
- 环境：AVD `Pixel_Tablet`（API36，Android 16），headless `-no-window -gpu swiftshader_indirect` 启动，`sys.boot_completed=1`。
- 流程：`assembleDebug` → `adb install -r app-debug.apk` → `am start -W -n com.dunodoge.flowpage/.app.MainActivity` → `uiautomator dump` + `screencap` 留证 → 定向 `connectedDebugAndroidTest` → `VERDICT: PASS`。
- 证据目录：`android/build/verify/tag-6.4/`（`launch_fixed.png` 首屏渲染、`window_dump_fixed.xml`、`crash.txt`、成员 B 独立验收的 `b_coldstart.png`/`b_connected_result.xml`/`b_verification_report.md` 等）。

## 契约 / schema 影响面
- **无 schema 变更**：`tags` / `bookmark_tags` 表结构不变，DB 版本不变，无 migration（`FlowPageDatabase`/`DatabaseMigrations` 零 diff，设备迁移套件不受影响）。
- **契约（additive 封闭枚举）**：`AppErrorCode` 增 `TAG_NAME_CONFLICT`；`OperationKind` 增 `CREATE_TAG/RENAME_TAG/MERGE_TAG/DELETE_TAG`；`AppTokens.feedbackKindFor` 与 `ContractBaselineTest` 穷尽集已同步；`CollectionRepository` additive 增 `createTag`（唯一实现 `FakeCollectionRepository` 已补）。
- **生产仓库**：`RoomLibraryRepository` 增 concrete `createTag/renameTag/mergeTag/deleteTag`（委托 coordinator；与 6.1–6.3 一致只挂生产仓库，不改冻结基类继承关系）。
- **DAO**：`BookmarkTagDao` 增 `suspend bookmarkIdsOf(tagId)`（参数化查询）。

## 修复记录（验收中发现并闭环）
1. **设备用例编译失败**（`7573f82`）：`TagManagementInstrumentedTest` 的 seed helper 为普通函数却调用 suspend DAO。改为 `suspend fun`（均在 `runBlocking` 内调用）后编译通过。
2. **冷启动崩溃（既有阻塞缺陷，`5398f23`）**：`am start` 后应用立即 FATAL——`java.lang.IllegalStateException: An instance of PagingSource was re-used when Pager expected to create a new instance`（`PageFetcher.generateNewPagingSource`）。根因为 5.4 遗留的 `RoomLibraryRepository.pagingFlow` 用 `Pager { source }` 返回同一 `KeysetLibraryPagingSource` 实例；Paging 重新生成时要求工厂每次新建。改为工厂内每次 `new KeysetLibraryPagingSource`，并对当前活跃实例 `invalidate()`。**该缺陷与 6.4 标签逻辑无关**（`git diff` 证 `pagingFlow` 未被 6.4 改动），因 5.x/6.3 均未真机跑过整机 UI 而潜伏；修复后冷启动正常渲染，设备 26 用例全绿、单测 490/0 无回归。
3. **Minor 收尾（`5c12abd`）**：rename 同名短路 no-op（避免无谓 rev+1/TAG upsert）；`decodeTag` 错误分支按操作类型标注（不再固定 CREATE_TAG）。

## 遗留 / 已知限制
- **Major（跨任务遗留，不阻断 6.4 本地能力）**：`mergeTag`/`deleteTag` 删除本地 tag 行但未生成 TAG 远端删除意图（而 `createTag`/`renameTag` 会发 TAG upsert）。跨设备场景下源标签可能在远端成为孤儿或被条件性复活。design D11 未要求标签墓碑、6.4 验收（L19/L20 本地行为）未覆盖此项，**转 11.x/13.2 同步任务**在同步层补 TAG 删除/墓碑同步意图（可辅以 `subKey=TAG:<id>`）。
- **UI 未接入（属 6.7）**：`CollectionViewModel` 尚未接入标签管理动作去消费 `TagMergeOutcome.filterMigration`（`LibraryQueryReducer.onTagMerged` 行为层已就绪并被单测覆盖）；标签管理页面/入口在 6.7 Organizer 交付。
- 既有 Minor3：`TAG_NAME_CONFLICT` 在 intake/sync 的部分 `when` 走 `else` 兜底，无实际影响，未改动。