# 验证记录：collection 5.1 LibraryQuery 智能视图/组合查询

> 平台范围：仅 Android 独立应用。分支 `android/a/library-query` → 快进合并入 `android/foundation-integration`（`main` 保持 `0fc7042`）。

## 提交
- `08b61fe` feat: 条件 reducer 与视图计数契约（additive）
- `234cc6e` feat: LibraryQuery 智能视图/组合查询与真实计数
- `5eb94b7` test: 查询引擎与条件 reducer 单测
- `1ac4c96` test: Room DAO/计数集成测试

## 实现要点
- `LibraryQueryEngine`（单一事实纯函数）：智能视图范围（ALL/UNREAD/STARRED 排除归档+回收站；ARCHIVED/TRASH 各自范围）；组合查询 smartView+folder(直属)+tag(关联)+keyword(title/url/summary/note 大小写不敏感子串)**取交集**；视图切换由封闭 `LibraryFilter` 保证互斥；视图计数由同一条件下的行数**真实派生**（不估算）。
- `LibraryQueryReducer` 纯函数：withSmartView/withFolder/withTag/withSearch + clearFolder/clearTag/clearSearch/clearAll，generation 仅在条件真变时 +1。
- `RoomLibraryRepository.observeLibrary/observeLibraryCounts/observeViewCounts`（additive 只读）；DAO 新增只读 Flow。列表只由已提交 `bookmarks` 表构建，outbox 未同步行不混入。
- 契约/模型/schema/migration/构建**零改动**（仅 additive 契约与只读 DAO）。

## 门禁真实结果
| 命令 | 结果 |
|---|---|
| `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` | **BUILD SUCCESSFUL**；**365 tests / 0 failures / 0 errors**（新增 Engine 16 + Reducer 6）；lint **0 error / 19 warning** |
| `:app:connectedDebugAndroidTest`（`LibraryQueryDaoInstrumentedTest`） | **Starting 5 tests on Pixel_Tablet(AVD) → BUILD SUCCESSFUL（5/5）** |

## 能力矩阵
| ID | 证据 |
|---|---|
| L01 列表真实性 | Room 行 + AndroidTest pendingSyncRowsNeverLeakIntoTheList |
| L02 计数真实/空态 | viewCountsAreRealPerViewNumbers + viewCountIsZeroForEmptyAndNeverFabricated |
| L05 智能视图范围/互斥 | switchingFromUnreadToArchivedClearsTheUnreadDimension + DAO 设备测试 |
| L06 组合交集/清除 | combinationIsIntersectionOfFolderTagAndKeyword + eachCondition 清除 + clearAll |

## 延后
- 5.2 排序/分组、5.3 正文搜索、5.4 Paging、5.5 LibraryScreen UI 未实现。