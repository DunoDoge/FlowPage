# 验证记录：reader 8.1 —— 图片可见加载（ImageRepository / Coil / 视口门控）

> 平台范围：Android 独立应用。批次A（§8.1）在短分支 `android/a/media-images`（base `android/foundation-integration` HEAD `214403f`）实现并 FF 合并。矩阵：**R12、R13、R14、R15**。不改冻结 `ImageRepository` 契约、无 schema。

## Git
`73f7c76` Coil 图片加载核心 / `fdf68b5` Reader 接线+DI / `99a2254` 测试 —— FF 合入 integration。

## 实现要点（矩阵证据）
- **R12 仅可见下载/禁预取**：`ReaderVisibilityTracker` 据 `LazyListState.layoutInfo` 真实视口相交判定可见 blockKey 集合；`ImageBlock` 仅在「可见 + loadImages 开 + 有 ownerBookmarkId」时订阅 `ImageRepository.observeImage`，非可见/无仓库只静态占位零请求；Compose 预取组合不触发下载。
- **R13 缓存可用不跳位**：字节落 `context.cacheDir/reader_images/<sha256>.img`（可重建、原子写、命中判定），命中直接解码零网络；图片状态共用 aspectRatio 框架，加载完成仅在块内替换内容，文字不位移。
- **R14 失败稳定占位 + 单图重试**：`Unavailable(OFFLINE/DECODE_FAILED/NOT_FOUND)` 文案 + 单图「重试」（仅该 imageId，经 `repository.retry`，不自动循环）。
- **R15 开关默认开/关闭零下载**：`loadImages` 关时 `observeImage` 直接 `Hidden`，loader 零调用；Hidden 仅「图片已隐藏」占位，无 AsyncImage/重试/查看器入口。
- **DI**：AppContainer 单实例 `coil3.ImageLoader` + `CoilReaderImageLoader(pageFetchTransport[8MB,无凭据,跟随重定向])` + `CoilImageRepository(settingsRepository)`；`FeatureDependencies.imageRepository` 可空（UI 测试 null 时静态占位不造假图）。

## 门禁真实结果
| 命令 | 结果 |
|---|---|
| `:app:testDebugUnitTest` | **611 tests / 0 failures / 0 errors / 0 skipped**（+13：CoilImageRepositoryTest 5、ReaderImageCacheTest 5、ReaderVisibilityTrackerTest 3） |
| `:app:lintDebug` | **0 errors / 18 warnings**（与基线一致） |
| `:app:assembleDebug` / `:app:assembleAndroidTest` | **BUILD SUCCESSFUL** |
| 定向 `connectedDebugAndroidTest`（ImageLoadingInstrumentedTest + ReaderScreenTest，Pixel_Tablet API36） | **20 tests / 0 failures / 0 errors** |
| 禁用词 grep | 空 |

## 已知限制 / 遗留
- 图片全屏查看器入口属 **§8.4**（本任务不做，Hidden/Any 状态均无查看器入口）。
- 图片下载沿用 8MB 上限与通用 UA（未做平台 Referer 特化）；超大/防盗链图按失败占位进入重试。
- 8.1 单独验收由 Lead 复核 + 设备实跑；成员B 两轴评审与 R12–R27 媒体矩阵整体签字并入 **§8.6 媒体集成验收**。