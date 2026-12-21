# 验证记录：collection 5.2 排序与分组（schema v2→v3）

> 平台范围：仅 Android 独立应用。分支 `android/a/library-sort` → 快进合并入 `android/foundation-integration`（`main` 保持 `0fc7042`）。

## 提交
- `4479337` feat: bookmarks 增 createdAt/domainSortKey 列与 v3 迁移
- `33cfb46` feat: ICU4J 排序键与最新/最早/标题/域名全序及分组
- `875e1d6` test: 排序键/全序/分组/回填单测与迁移测试
- `4d31d90` docs: schema v3 记录
- `0cb1f9b` fix: BookmarkSummary 映射 domainSortKey

## 实现要点
- **持久排序键**（写时预计算，供 5.4 keyset 分页与 L30 性能）：`BookmarkSortKeys`（ICU4J `Any-Latn`→`Latin-ASCII`→ROOT 小写；title 空回落 host→url；首字母 A–Z 否则 `#`；domain=host 同源折叠）。
- **四种全序**：最新/最早(createdAt，回退 modifiedAt)、标题(titleSortKey，`#` 组末尾)、域名(domainSortKey)，均以 `id` 决胜；`LibraryQueryReducer.withSort` 改序 bump generation（同序 no-op）。
- **本机偏好**：SortSettings→DataStore，重启保持、不进同步（RemotePayloadWhitelistTest 断言键不出现在任何 Wire DTO）。
- **schema v3（MIGRATION_2_3，纯 additive）**：`ALTER TABLE bookmarks ADD createdAt INTEGER NOT NULL DEFAULT 0`、`ADD domainSortKey TEXT NOT NULL DEFAULT ''`，`UPDATE bookmarks SET createdAt=modifiedAt`；导出 `3.json`；`ALL=[MIGRATION_1_2, MIGRATION_2_3]`；无 destructive。幂等回填 `BookmarkSortKeyBackfill`。

## 门禁真实结果
| 命令 | 结果 |
|---|---|
| `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` | **BUILD SUCCESSFUL**；**377 tests / 0 failures / 0 errors**（新增 12）；lint 0 error / 19 warning |
| `:app:connectedDebugAndroidTest`（`DatabaseMigrationTest` + `CollectionSchemaInstrumentedTest`） | **Starting 14 tests on Pixel_Tablet(AVD) → BUILD SUCCESSFUL（14/14）**，含 v2→v3 迁移与 createdAt 回填、幂等排序键回填 |

## 能力矩阵
| ID | 证据 |
|---|---|
| L07 四全序/ID 决胜/分组 | LibraryReadMappingTest + BookmarkSortKeysTest |
| L08 拼音/大小写/空标题/# | BookmarkSortKeysTest（中文→zhong wen…/Z、café→cafe、空→host/E、123/★→#） |
| L09 本机偏好不同步/重建 generation | RemotePayloadWhitelistTest + ConditionReducer（withSort bump） |

## 延后
- 5.3 正文搜索、5.4 keyset Paging/SortCursor、5.5/5.6 LibraryScreen 排序控件与分组跳转 UI。