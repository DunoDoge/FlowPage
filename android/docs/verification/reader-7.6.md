# 验证记录：reader 7.6 —— 阅读设置（字体/行距/主题）与位置恢复

> 平台范围：Android 独立应用。批次2 在短分支 `android/a/reader-settings`（base `android/foundation-integration` HEAD `62807cf`，含批次1）实现并 FF 合并。矩阵：**R07、R08、R09、R10、R11**。无 schema/迁移；不改冻结 `ReaderContracts`/`SnapshotDocument`。
>
> 过程：成员A 实现 → 成员B2 两轴评审 NEEDS_CHANGES（0 Blocker / 2 Major / 3 Minor）→ Lead 亲自修复 M1/M2/m1 → 复跑门禁 + 设备验收 → 合并。

## Git（`android/a/reader-settings`）
`9d14902` 设置持久化 / `e4c541a` 外观+位置实现 / `604c5df` 测试 / `805599b` 主题作用域 / `76c65a9` 评审 Major 修复 —— FF 合入 integration。

## 实现要点（矩阵证据）
- **R07 字体/行距/主题本机生效**：`ReadingSettings { fontScale, lineSpacing, theme: ReaderTheme(LIGHT/SEPIA/DARK), loadImages }` 持久化到 DataStore（本机、默认 fontScale/lineSpacing=1.0、theme=LIGHT、loadImages=true、越界与未知主题安全回落）；`ReaderScreen` 以 fontScale 乘字号、fontScale×lineSpacing 乘行高，正文区用 `ReaderTheme` 色板（独立于 app 深浅主题）；改动经 `updateReading` 持久化→settings 流回灌→正文即时预览；不改快照/URL。顶栏/提示条保持应用外壳色（不再误用阅读色板，Major M1 修复）。
- **R08 位置本机恢复（块内偏移）**：首次 Content 经 `ReadingPositionResolver.resolve` 得 Exact/Fallback/Start（`restoredHash` 守卫，媒体到达不重复跳）；屏幕 `scrollToItem(index, textOffset)` 落到块内像素偏移；滚动经 `snapshotFlow(firstVisibleItemIndex to firstVisibleItemScrollOffset)` 记录首个文字块 + 块内像素偏移为 `ReadingPosition(snapshotHash+blockKey+blockOrdinal+textOffset)`，交 `ReadingPositionRecorder` 防抖保存（仅 `readerRepository.savePosition`，本机）；ON_STOP/Dispose flush（独立 `flushScope`，VM 取消也保留末次位置，Major M2 + Minor m1 修复）。位置按 BookmarkId 隔离。
- **R09 失效回落+提示**：命中同 key 异快照→Fallback(同 key, clamp)；key 缺失→按 blockOrdinal 取最近文字块→Fallback；无文字块/无位置→Start；`restore.adjusted` 时显示「位置已调整到最近可读位置」banner。
- **R10 位置不同步**：只经 `ReaderRepository.savePosition`（本机 Room），VM/Route 无 outbox/同步依赖。
- **R11 不自开快照同步/零远端请求**：VM 构造无 SyncEngine；`updateReading` 只写 `reading.*` 键（仓库单测断言 `snapshotSyncEnabled` 不变）；阅读只读本地快照，获取正文为显式动作。

## 门禁真实结果
| 命令 | 结果 |
|---|---|
| `:app:testDebugUnitTest` | **598 tests / 0 failures / 0 errors / 0 skipped**（+14：ReaderViewModelTest 10→18、SettingsPreferencesMapperTest +3、PreferencesSettingsRepositoryTest +3） |
| `:app:lintDebug` | **0 errors / 18 warnings**（与基线一致） |
| `:app:assembleDebug` / `:app:assembleAndroidTest` | **BUILD SUCCESSFUL**（修复后复跑） |
| 定向 `connectedDebugAndroidTest`（`ReaderScreenTest`，Pixel_Tablet API36） | **16 tests / 0 failures / 0 errors** |
| 冷启动 | 无崩溃；截图 `android/build/verify/reader-7.6/home.png` |
| 禁用词 grep | 空 |

## 评审（成员B2 两轴）
首轮 **NEEDS_CHANGES（0 Blocker / 2 Major / 3 Minor）**，处置：
- **M1 已修**：顶栏标题误用阅读色板 → 改用 `AppTheme.colors`（顶栏在应用外壳，深色阅读主题+浅色外壳下可读）。
- **M2 已修**：`textOffset` 恒 0、位置仅块级 → 采集 `firstVisibleItemScrollOffset` 为块内像素偏移写入 `textOffset`，恢复 `scrollToItem(index, textOffset)` 落到块内；`ReaderRestore.textOffset` 不再死字段。
- **m1 已修**：flush 改用独立 `flushScope`，离开组合后仍能写末次位置。
- **m2 记录**：`ReaderSettingsSheet` 步进基于异步回灌值，极快连点可能丢步一档（体验级，后续可加本地乐观态）。
- **m3 记录**：缺 `SettingsViewModelTest`（`setLoadImages` 保留其它字段的回归由既有仓库/映射测试间接覆盖）。

## 已知限制 / 遗留
- 位置恢复为「块 + 块内像素偏移」，非字符偏移（Compose LazyColumn 原生能力）；D15 字符偏移以像素近似实现，长文段落内可精确落点。
- 主题仅作用正文区，顶栏/提示条保持应用外壳以保证对比度。
- 图片下载/视频播放/查看器/正式 `ExternalContentNavigator` 属 §8；阅读无障碍/千块性能属 7.7（下一批）。
- m2/m3 如上。