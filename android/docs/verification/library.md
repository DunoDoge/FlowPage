# 验证记录：collection 查询组（5.1–5.7，矩阵 L01–L30）

> 平台范围：仅 Android 独立应用。全部经短生命分支 + 两轴评审 + 真机/门禁后快进合并入 `android/foundation-integration`；`main` 保持 `0fc7042` 未动。
> 设备：Pixel_Tablet（API 36）；JDK：Android Studio JBR 21。

## 提交分组与分册验证
| 任务 | 能力 | 分册 |
|---|---|---|
| 5.1 | LibraryQuery 智能视图/组合查询/真实计数 | library-5.1.md |
| 5.2 | 排序四全序 + ICU4J 拼音键/分组（schema v3） | library-5.2.md |
| 5.3 | 正文搜索 + LIKE 转义 + 码点安全片段 + 回填 | library-5.3.md |
| 5.4 | keyset 连续分页（schema v4 索引）+ 并列键缺陷修复 | library-5.4.md |
| 5.5/5.6 | LibraryScreen UI（列表/空态/排序/搜索/分页/分组） | library-5.5-5.6.md |
| 5.7 | 本文件（集成验收） | — |

## 累计门禁（集成分支 `68cc73d`）
- JVM：`./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleAndroidTest` → **BUILD SUCCESSFUL**；**449 tests / 0 failures / 0 errors**；lint **0 error / 18 warning**（均既有项）。
- 设备回归（查询组）：`LibraryQueryDaoInstrumentedTest`、`LibraryPagingInstrumentedTest`、`CollectionScreenStateTest` 均在 Pixel_Tablet 通过（详见分册；含 1000 行四排序无重漏/总序一致、EXPLAIN 走索引、UI 9/9）。

## 能力矩阵 L01–L30 证据汇总（组级）
| ID | 能力 | 证据（分册/设备） |
|---|---|---|
| L01 列表真实 | Room Flow 列表 | 5.1 DAO/5.5 UI + 设备 |
| L02 计数真实/空态 | observeViewCounts、空态不伪造 | 5.1/5.5 + 设备 |
| L03 四类空态 | Loading/EmptyLibrary/NoResults/FilteredEmpty | 5.5 设备 9/9 |
| L04 READ_ERROR | 错误优先于空态、保留条件 | 5.5 设备 |
| L05 智能视图互斥 | 闭合 LibraryFilter | 5.1/5.5 |
| L06 组合交集/清除 | reducer + chips | 5.1/5.5 |
| L07 四排序/ID 决胜 | keyset/memory 一致 | 5.2/5.4 设备 |
| L08 拼音/大小写/空标题/# | BookmarkSortKeys fixtures | 5.2 |
| L09 本机偏好不同步 | DataStore + 白名单 | 5.2/5.6 |
| L10 正文独有命中 | body index search | 5.3 设备 |
| L11 码点片段/回退 | Snippet + 回退 | 5.3 设备 |
| L12 回填不阻塞 | BodyIndexDecision | 5.3 |
| L13 查询计划/索引 | EXPLAIN USING INDEX | 5.4 设备 |
| L14-L30 其余（批量/树/详情/删除等） | — | **属 §6 管理组，本文不签为完成** |
| L27 分页无重漏/全序 | 1000 行设备 | 5.4 设备 8/8 |
| L28 长文本省略不改原值 | UI 省略/原值 | 5.5 |
| L30 千条不一次加载 | keyset + 索引计划 | 5.4 设备 |

> 说明：L14–L26 多数属 §6 管理组（批量/文件夹树/标签/详情/回收站/删除恢复），本文不作完成声明；M/C 档位不因代码存在而自动完成。

## 已知限制
- 5.4 仅向下连续追加（prevKey=null，不支持向上 prepend）；分组跳转播种新 Pager；滚动位置恢复留 5.6 后续微调。
- 分组索引条「无数据字母禁用」精细态、标签 chip 选择入口属 §6。
- 0 边界 createdAt 排序由写路径兜底 + SortConsistencyTest 固定。