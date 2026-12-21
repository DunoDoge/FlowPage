# 验证记录：collection 5.5 / 5.6 LibraryScreen UI（列表/空态/排序/搜索/分页）

> 平台范围：仅 Android 独立应用。分支 `android/a/library-ui` → 快进合并入 `android/foundation-integration`（`main` 保持 `0fc7042`）。

## 提交
- `71ef71a` feat: 暴露 keyset 分页/视图计数 feed 并接线到组合根
- `a33a2e6` feat: 5.5/5.6 LibraryScreen 真实分页/空态/错误/排序/搜索/分组
- `671a871` test: 5.5/5.6 LibraryScreen 状态分类与 Compose UI 测试
- `e7ea4ff` feat: 5.6 排序偏好接入 SettingsRepository（L09）
- （Lead 修）test: bodyHit 测试改用 unmerged 语义树（`useUnmergedTree=true`）——测试健壮性修正，非产品缺陷

## 实现要点
- **5.5（L01–L06）**：真实列表/计数来自 Room Flow（observeViewCounts）；sealed `LibraryListState`（Loading/EmptyLibrary/NoResults/FilteredEmpty/ReadError/Content），READ_ERROR 优先于空态不伪装空库且保留条件；智能视图 chips（闭合 `LibraryFilter` 互斥）+ 条件 chips 逐项/全部清除。
- **5.6（L07–L13/L27/L28/L30）**：四排序（切换 bump generation + 回第一页）、标题 A–Z/# 分组头 + 索引条（`firstCursorOfTitleGroup` + `libraryPagingStartingAt` 真实游标）、正文命中徽标（`collection.bodyHit`+「正文命中」）与片段（空片段回退摘要仍显徽标）、`LazyPagingItems` 连续 keyset 分页（不一次加载全库）、长文本省略但底层原值、`flatMapLatest`+generation 隔离旧响应。
- 契约/schema/migration **零改动**；新增 `LibraryPagingFeed` 侧接口复用单一事实源（未自造并行查询）。

## 门禁真实结果
| 命令 | 结果 |
|---|---|
| `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleAndroidTest` | **BUILD SUCCESSFUL**；**449 tests / 0 failures / 0 errors**；lint 0 error / 18 warning |
| 设备 `CollectionScreenStateTest`（Pixel_Tablet API36） | 修复测试语义树查找后 **Starting 9 tests → BUILD SUCCESSFUL（9/9）**：列表/空库/无结果/筛选空/错误重试/200% 字体/智能视图 chips/分组索引/正文命中徽标+片段 |

## 能力矩阵
| ID | 证据 |
|---|---|
| L01-L06 | 列表/计数真实（Room Flow）、四类空态、READ_ERROR、智能视图互斥 + 条件 chips（Compose 测试 + 设备 9/9） |
| L07-L13/L27/L28/L30 | 四排序/分组跳转/正文徽标片段/连续分页/长文本省略原值/旧响应隔离（Compose 测试 + 5.4 设备分页测试） |

## 延后
- 5.7 查询组集成验收（verification/library.md 汇总 L01–L30）；分组索引「无数据字母禁用」精细态、标签 chip 选择入口属 §6。