# 验证记录：reader 8.4 —— 仅本篇图片的全屏查看器

> 平台范围：Android 独立应用。批次（§8.4）在短分支 `android/a/media-viewer`（base `integration` HEAD `1a2555c`）实现并 FF 合并。矩阵：**R12、R13、R14、R15、R16、R25**。

## Git
`380cde8` 查看器核心 / `d3c62c4` 接线 / `b878db2` 测试 /（Lead 修复）`viewer.image` 标记移至滚动容器。

## 实现要点（矩阵证据）
- **R16 仅本篇图片查看器**：`ImageViewerViewModel` 的图片列表只取当前 `ReaderState.Content.document` 的 Image 块（稳定顺序、按 imageId 去重），不混其他 Bookmark；多图 next/previous 环绕、单图 `hasMultiple=false` 无计数/切换控件（无假切换）；覆盖层（`Box` 兄弟节点，等价 content cover）关闭仅移除，Reader 保持组合 → 恢复原阅读锚点、不重建、不改位置。
- **R12/R13/R14/R15**：ImageBlock 仅「可见 + 仓库存在」订阅；只有 `Cached` 才可点打开查看器（Hidden/Unavailable 不可打开）；查看器图片走同一 `ImageRepository`/缓存文件（离线可用）；Unavailable 单图「重试」；`loadImages` 关或 bookmark Gone → `exit` 立即关闭查看器。
- **R25 语义/触摸**：关闭/上一张/下一张 ≥48dp、带 contentDescription 与按钮角色；图片 alt 描述；多图计数可读；全屏深色自绘白字保证对比度。

## 门禁真实结果
| 命令 | 结果 |
|---|---|
| `:app:testDebugUnitTest` | **633 tests / 0 failures / 0 errors / 0 skipped**（+7 ImageViewerViewModelTest） |
| `:app:lintDebug` | **0 errors / 18 warnings**（与基线一致） |
| `:app:assembleDebug` / `:app:assembleAndroidTest` | **BUILD SUCCESSFUL** |
| 定向 `connectedDebugAndroidTest`（ImageViewerInstrumentedTest + ReaderScreenTest，Pixel_Tablet API36） | **20 tests / 0 failures / 0 errors**（首轮 `singleImageHasNoSwitchControls` 因 `viewer.image` 打在解码前的 AsyncImage（0 高）失败，修复为打在滚动容器后 20/20 全过） |
| 禁用词 grep | 空 |

## 挂载方式
`ReaderRoute` 内以 `Box` 将 `ImageViewerRoute` 作为 `ReaderScreen` 的覆盖层兄弟节点挂载：Reader 不重建、滚动/锚点保持；退出仅置 `viewerImageId=null` 移除层。ImageRepository 为空的纯 UI 测试无法进入 Cached，不留假入口。

## 遗留
- 视频卡/正文链接点击、ExternalContent 临时层与 MediaSessionController 属 **§8.3/§8.5**，本任务未接。
- 真机双指缩放/长图手势为设备渲染 + 交互覆盖；更深手势/性能细节随 §8.6 媒体集成验收统一确认。