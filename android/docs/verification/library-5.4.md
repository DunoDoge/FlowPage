# 验证记录：collection 5.4 连续分页（keyset Paging，含并列键缺陷修复）

> 平台范围：仅 Android 独立应用。分支 `android/a/library-paging` + 修复 `android/a/library-paging-fix` → 均快进合并入 `android/foundation-integration`（`main` 保持 `0fc7042`）。

## 提交
- 5.4：`50c7673`(v4 索引迁移) / `896dd14`(PagingSource+游标) / `c0adca8`(Repository 接线) / `a9eecb6`(单测+属性) / `70d9146`(千条+查询计划设备测试) / `0cc6628`(索引前缀 perf)
- 修复：`7f1ced7`(并列键内存/SQL 总序一致) / `5830913`(一致性测试) / `bbc2f86`(DAO 夹具适配)

## 实现要点
- keyset：四种排序（LATEST/EARLIEST=createdAt, id；TITLE=titleInitial␁titleSortKey, id 分 A–Z 与 # 两段；DOMAIN=domainSortKey, id）各带 `SortCursor`，永不 OFFSET、不一次加载全库；smartView+folder+tag+元数据 OR 正文子串全部下推 SQL。
- 失效/代际：Room `InvalidationTracker` 触发 `invalidate()`；`flatMapLatest` 取消旧 Pager；generation 不符返回 `LoadResult.Invalid`（旧结果不覆盖新条件）。
- schema v3→v4：仅新增 4 个排序索引（`CREATE INDEX IF NOT EXISTS`，无列/行变更），导出 `4.json`，`MIGRATION_3_4` 入 `ALL`。

## 关键缺陷（设备门禁捕获并已修复）
- **现象**：真机 `LibraryPagingInstrumentedTest.everySortPagesThousandRowsWithNoDuplicatesOrOmissions` 在 LATEST 失败（size/distinct 相等，仅总序不同）。
- **根因**：内存 `sortBookmarks` 用 `effectiveCreatedAt()`（`createdAt==0 → modifiedAt` 回退），SQL keyset/`SortCursorCodec` 用原始 `createdAt`；并列/0 值时两引擎总序不一致。
- **修复**：内存 LATEST/EARLIEST 改用**原始 createdAt**（与 SQL、游标边界一致），移除排序期回退；`createdAt==0` 兜底移至写路径（`RoomSyncLocalStore` 远端落库 0→modifiedAt/clock）；新增 `SortConsistencyTest` 固定并列键与 0 边界跨引擎一致性。设备测试种子保留 0 边界作真机回归。

## 门禁真实结果（集成分支）
| 命令 | 结果 |
|---|---|
| `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleAndroidTest` | **BUILD SUCCESSFUL**；**439 tests / 0 failures / 0 errors**；lint 0 error / 19 warning |
| 设备 `LibraryPagingInstrumentedTest`+`LibraryQueryDaoInstrumentedTest` | 修复后 **Starting 8 tests on Pixel_Tablet → BUILD SUCCESSFUL（8/8）**：1000 行四排序无重漏且总序=内存快照；EXPLAIN 各排序 `USING INDEX`、无 `SCAN bookmarks` |

## 能力矩阵
| ID | 证据 |
|---|---|
| L13 查询计划/索引 | `everySortPageQueryUsesAnIndexNotAFullTableScan`（设备 EXPLAIN 实证） |
| L27 分页无重漏/全序 | `everySortPagesThousandRowsWithNoDuplicatesOrOmissions`（设备 8/8） + 属性测试 |
| L30 千条不一次加载全库 | keyset + 索引计划 + 1000 行设备测试 |

## 延后
- 5.5 LibraryScreen 列表 UI、5.6 排序/搜索/分组跳转 UI、5.7 查询组集成验收。