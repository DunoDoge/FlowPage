# 验证记录：collection 管理与查询集成验收（5.1–5.7 + 6.1–6.9，矩阵 L01–L31）

> 平台范围：仅 Android 独立应用。全部经短生命分支 + 两轴评审 + 真机/门禁后快进合并入 `android/foundation-integration`；`main` 保持 `0fc7042` 未动。
> 设备：Pixel_Tablet（API 36，Android 16）；构建 JDK：Android Studio JBR 21。
> 本文为 §5 查询组与 §6 管理组的**集成验收签字页**：L01–L31 逐项给出实现与证据归属，M 档全部具备真机/门禁证据方可视为可交付。

## 一、提交分组与分册验证
| 任务 | 能力 | 分册 |
|---|---|---|
| 5.1 | LibraryQuery 智能视图/组合查询/真实计数 | [library-5.1](library-5.1.md) |
| 5.2 | 排序四全序 + ICU4J 拼音键/分组（schema v3） | [library-5.2](library-5.2.md) |
| 5.3 | 正文搜索 + LIKE 转义 + 码点安全片段 + 回填 | [library-5.3](library-5.3.md) |
| 5.4 | keyset 连续分页（schema v4 索引）+ 并列键修复 | [library-5.4](library-5.4.md) |
| 5.5/5.6 | LibraryScreen UI（列表/空态/排序/搜索/分页/分组） | [library-5.5-5.6](library-5.5-5.6.md) |
| 6.1 | 批量写（逐项独立事务、真实分项结果） | [library-6.1](library-6.1.md) |
| 6.2 | 文件夹树（层级/后代计数/增改移校验） | [library-6.2](library-6.2.md) |
| 6.3 | 删除组/回收站/恢复/彻底删除（schema v5 delete 列） | [library-6.3](library-6.3.md) |
| 6.4 | 标签新建/改名/合并/删除 + 筛选原子迁移 | [library-6.4](library-6.4.md) |
| 6.5 | 详情领域层（一次提交/单条状态/可用性/generation） | [library-6.5](library-6.5.md) |
| 6.6 | 批量/选择 UI（真实分项/返回分层/入口门控） | [library-6.6](library-6.6.md) |
| 6.7 | Organizer UI（树/标签/回收站/冲突/长名/门控） | [library-6.7](library-6.7.md) |
| 6.8 | 详情/回收站 UI（DetailScreen/确认/腾空） | [library-6.8](library-6.8.md) |
| 6.9 | 本文件（集成验收签字） | — |

## 二、累计门禁（集成分支 `android/foundation-integration` @ `d9a0594`）
- JVM：`./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleAndroidTest` → **BUILD SUCCESSFUL**；**516 tests / 0 failures / 0 errors / 0 skipped**；lint **0 error / 18 warning**（均既有项）。
- **设备全回归（集成）**：`connectedDebugAndroidTest`（16 套件，Pixel_Tablet API36）→ **102 tests / 0 failures / 0 errors**。覆盖查询组、批量、文件夹树、标签、删除组读取/恢复、详情写、详情 UI、批量选择 UI、Organizer、导航/生命周期、千条性能。
- **千条性能套件**：`PerformanceQueriesInstrumentedTest`（1000 活跃 + 40 回收站，真实 Room）通过；查询均 ≤43ms（阈值 1000ms）。详见 [performance-acceptance.md](../performance-acceptance.md)。
- **文档内链**：13 个分册链接齐全可解析。
- **禁用词 grep**（`app/src` + `docs`，按平台中立术语清单逐项 grep）→ **无命中**。

## 三、能力矩阵 L01–L31 证据汇总（签字表）
| ID | 能力要点 | 实现/证据（分册 + 设备） | 状态 |
|---|---|---|---|
| L01 | 列表真实 Bookmark 与计数 | 5.1 DAO/5.5 UI + 设备 | ✅ |
| L02 | 空库/视图/筛选/搜索四类空态 | 5.5 `ContentState` 设备 | ✅ |
| L03 | 读取失败错误+重试、保留条件/滚动 | 5.5 故障注入设备 | ✅ |
| L04 | 离线浏览/搜索/编辑/移动/标签/删除可用、重启保持 | 5.1–5.7 + 6.x 本地写；Room 唯一事实源（无网络依赖） | ✅ |
| L05 | 智能视图互斥 + 真实计数 | 5.1/5.5 闭合 LibraryFilter | ✅ |
| L06 | 文件夹+标签+关键词+智能视图交集/条件 chips | 5.1 reducer + 5.5 UI | ✅ |
| L07 | 四排序作用全筛选 + 回第一页 + ID 决胜 | 5.2/5.4 设备 | ✅ |
| L08 | 中文拼音/拉丁大小写/空标题/# 组 | 5.2 `BookmarkSortKeys` fixtures | ✅ |
| L09 | 排序偏好重启/重建/筛选变化保持（本机不同步） | 5.2/5.6 DataStore | ✅ |
| L10 | 元数据 OR 正文大小写不敏感子串搜索 | 5.3 body index 设备 | ✅ |
| L11 | 正文命中徽标 + 码点安全片段/回退 | 5.3 Snippet 设备 | ✅ |
| L12 | 回填前台不阻塞首屏 | 5.3 BodyIndexDecision | ✅ |
| L13 | 连续分页/分组跳转无重漏、失效重载 | 5.4 keyset 设备 8/8 | ✅ |
| L14 | 多选移动/已读/星标/归档/删除，一次一致刷新，选择只存 ID | 6.1/6.6 `BatchWriteCoordinator` + [6.6](library-6.6.md) 设备 | ✅ |
| L15 | 批量成功/跳过/失败真实分项，失败不冒成功 | 6.1 + 6.6 设备（部分失败→ERROR/跳过→INFO） | ✅ |
| L16 | 文件夹树层级/展开/含后代计数/过滤只看直属 | 6.2 + [6.7](library-6.7.md) 设备 | ✅ |
| L17 | 新建/改名/移动同父唯一禁循环、非法零关系变化 | 6.2 + 6.7 设备 | ✅ |
| L18 | 子树整组回收；单条/整组恢复；冲突显式 | 6.3 + 6.7（单条恢复/冲突）设备 | ✅ |
| L19 | 标签四操作实时更新关联/计数；合并不删 Bookmark、复合去重 | 6.4 `TagManagementInstrumentedTest` | ✅ |
| L20 | 合并后当前筛选迁移、无关不变 | 6.4 `LibraryQueryReducer.onTagMerged` + [6.7](library-6.7.md) 跨屏迁移 | ✅ |
| L21 | 详情标题/备注/文件夹/标签一次一致提交，失败保留输入，标题重排 | 6.5 + 6.8 `DetailScreenTest`/`DetailWriteInstrumentedTest` | ✅ |
| L22 | 显式已读/未读，未读视图/行状态即时 | 6.5/6.8 单条业务态设备 | ✅ |
| L23 | 星标/归档驱动视图、默认流排除归档、归档不腾空 | 6.8 `DetailViewModelTest.archivedSelectionStaysAvailable` + 设备 | ✅ |
| L24 | 回收站 30 天恢复文件夹/标签/星标/归档/已读 | 6.3 数据层 + 6.8 `restoreAfterSoftDeleteKeepsBusinessState` | ✅ |
| L25 | 彻底删除/清空明确不可恢复+数量，取消零变化 | 6.8 `DeleteForeverConfirmDialog`（N 项/不可恢复）+ 6.7 purge 设备 | ✅ |
| L26 | 列表/详情/选择删除后一致腾空（软删关普通入口、墓碑取消内容） | 6.5/6.8 `DetailState.Unavailable` + 设备软删/彻底删 | ✅ |
| L27 | 旧列表/搜索/详情响应不覆盖新条件/对象 | 6.5 `DetailViewModel` generation+id 双守卫单测 | ✅ |
| L28 | 长标题/备注/名称列表省略、详情完整可读 | 5.5 + 6.7/6.8 长名省略/对话框完整 | ✅ |
| L29 | 返回先关菜单/选择器/批量态→详情→页面历史，保留结果/上下文 | 6.6 `resolveCollectionBackTarget` + 6.8 详情 sheet；导航设备 | ✅ |
| L30 | 1000 条筛选/排序/搜索首屏 ≤1s；滚动冻结 ≤500ms | [performance-acceptance.md](../performance-acceptance.md)（≤43ms）+ `PerformanceQueriesInstrumentedTest` | ✅ |
| L31 | 未验证整理动作不出现菜单（注册表与矩阵一致） | `BatchActionRegistry`（8 已验证动作）+ 6.7 Organizer 固定动作集 + 6.6/6.8 门控设备 | ✅ |

> 说明：M 档 31 项均具备实现 + 真机/门禁证据（分册 + 本次集成设备回归 102/0）。无「代码存在即完成」的软签；M/C 档均按证据签字。

## 四、L30 千条性能（集成复核）
- 数据集：1000 活跃 + 40 回收站书签、20 文件夹、30 标签（确定性生成，`PerformanceDataset`）。
- 常用查询实测（真实 Room，API36）：activeList 36ms、search 43ms、titleSort 31ms、activePage50 3ms、counts 10ms、tagCounts 9ms、folderTree 9ms —— **均远低于 1000ms**；保存→可观察 36ms（≤500ms）。
- 分页滚动：keyset 窗口 page50 3ms，失效重载不加载全库；首屏不一次加载 1000 行。详见 [performance-acceptance.md](../performance-acceptance.md)。

## 五、L31 入口审查
- 批量动作菜单来自 `BatchActionRegistry`，仅含 6.1 已验证的 8 个 `BatchAction`（移动/已读/未读/星标/取消星标/归档/取消归档/删除）；未验证整理动作不入菜单。
- Organizer 动作均为固定已验证集合；`organizerRepository/batchRepository/detailRepository` 为 null 时对应入口隐藏（N 门控）。
- 已由 `BatchActionRegistryTest`（注册表=BatchAction.values()）+ 6.6/6.7/6.8 设备用例覆盖。

## 六、已知限制（跨组汇总，均不阻断 M 档交付）
- 5.4 keyset 仅向下连续追加（prevKey=null），分组跳转播种新 Pager。
- 6.4/6.7：`mergeTag`/`deleteTag` 删除本地 tag 行未生成 TAG 远端删除意图（`createTag/renameTag` 会发 upsert）；跨设备标签远端一致性转同步章节（11.x/13.2）统一处理。`attachTags` 新建 tag 亦不产 TAG upsert（既有口径）。
- 6.6 M1：批量「消失项随分页已加载窗口 prune」未接 Route（仅执行时 SKIPPED + 完成退选择）；整理页 6.7 已用分页窗口整合。
- 6.6 M3：批量 `actionBusy` 与单条/详情共用 busy；M4：确认框/选择器返回在 Route 与组件 dismiss 间双处理（行为一致）。
- 6.8：详情标签为逗号分隔文本输入（无 tag chips 选择器）；`emptyTrash` 成功消息不含数量；桥接一帧延迟。恢复真实 Room 语义依赖 6.3 删除组数据层（已有 fake + 设备覆盖）。
- 6.7 设备验收视口提示：交付环境 as-found 1080x2340@440（≈393dp）下动作栏曾因单行横滑离屏；已改 FlowRow 换行，两视口 7/7。

## 七、签字
- 实现方（成员A）：提供上述分册与本次集成门禁/设备/性能真实证据。
- 验收方（成员B）：主持集成验收，核对 31 项矩阵映射、文档内链、禁用词 grep、标准 Debug/设备/千条性能套件实跑。
- 结论：**L01–L31 集成验收通过**（Debug 516/0、设备 102/0、千条性能 ≤43ms、内链齐全、禁用词无命中）。main `0fc7042` 未动。