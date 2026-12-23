# 验证记录：核心阅读组 + 媒体组集成验收（reader §7–§8）

> 平台范围：仅 Android 独立应用。本记录汇总 `android-collection-reader` 第 7 章（结构化正文/阅读设置/本机位置）与第 8 章（可见图片/查看器/视频/安全外链）的集成验收，覆盖 **R01–R27** 全矩阵（design 2.4）。
>
> 交付经 `android/a/reader-*`、`android/a/media-*` 逐批实现、评审、设备验收后 FF 合并入 `android/foundation-integration`；`main=0fc7042` 始终未动。

## 子能力验证记录（证据索引）
- §7.1 快照解析器 → `reader-7.1.md`（R01/R03/R17）
- §7.2 ReaderRepository/位置持久化/回落链 → `reader-7.2.md`（R05/R08/R09/R10/R11）
- §7.3–7.5 获取能力/渲染/状态页 → `reader-7.4-7.5.md`（R01/R02/R03/R04/R05/R06/R17/R27）
- §7.6 阅读设置与位置恢复 → `reader-7.6.md`（R07/R08/R09/R10/R11）
- §7.7 无障碍/48dp/200%/千块 → 本记录（R06/R25/R26）
- §8.1 图片可见加载 → `reader-8.1.md`（R12/R13/R14/R15）
- §8.2 外链强类型策略 → `reader-8.2.md`（R18/R19/R20/R22/R23/R24/R27）
- §8.4 图片全屏查看器 → `reader-8.4.md`（R12/R13/R14/R15/R16/R25）
- §8.3+§8.5 媒体播放/安全外链 UI + 生命周期 → `reader-8.3-8.5.md`（R18/R19/R20/R21/R22/R23/R24/R25/R27）

## 矩阵映射（R01–R27，全量）
| ID | 能力 | 证据 | 状态 |
|---|---|---|---|
| R01 | 按快照顺序渲染已支持块、未知块安全降级 | ReaderBlocks + ReaderScreenTest；reader-7.1/-7.4-7.5 | ✅ |
| R02 | 无快照真实空态+可用动作 | NoSnapshotView + 能力面(7.3)；reader-7.4-7.5 | ✅ |
| R03 | 损坏/截断/不支持区分+重试/原文 | UnavailableView；reader-7.4-7.5 | ✅ |
| R04 | 离线优先本地正文 | Content 直渲染本地快照；reader-7.4-7.5/8.1 | ✅ |
| R05 | 对象消失安全退出、旧响应不覆盖 | Gone→popBack + generation；reader-7.2 | ✅ |
| R06 | 长文完整可达、交互稳定 | LazyColumn 稳定 key；千块设备用例 | ✅ |
| R07 | 字体/行距/主题即时生效+重启保持 | ReadingSettings DataStore；reader-7.6 | ✅ |
| R08 | 每篇位置本机恢复（块+块内偏移） | 全锚点往返 + resolve/scrollToItem；reader-7.2/7.6 | ✅ |
| R09 | 正文更新后位置回落+提示 | ReadingPositionResolver + adjusted；reader-7.2/7.6 | ✅ |
| R10 | 位置不上传/下载/合并/导出 | 仅本地 Room、零 outbox；reader-7.2 | ✅ |
| R11 | 不自开快照同步、本地优先、零远端 | VM 无 SyncEngine；reader-7.6 | ✅ |
| R12 | 图片仅可见下载、禁预取 | ReaderVisibilityTracker + ImageBlock；reader-8.1 | ✅ |
| R13 | 已缓存图片离线显示、不跳位 | ReaderImageCache + aspectRatio 占位；reader-8.1 | ✅ |
| R14 | 图片失败稳定占位+单图重试 | Unavailable(kind)+retry；reader-8.1 | ✅ |
| R15 | 「阅读时加载图片」开关零下载 | Hidden 状态+loader 零调用；reader-8.1/8.4 | ✅ |
| R16 | 仅本篇图片全屏查看器 | ImageViewer（缩放/长图/切图/恢复锚点）；reader-8.4 | ✅ |
| R17 | 媒体字段不进文字语义/复制/索引 | 媒体块不在 SelectionContainer；reader-7.1 | ✅ |
| R18 | 视频卡如实呈现、无地址无动作 | VideoBlock + VideoOpenPolicy；reader-8.2/8.3-8.5 | ✅ |
| R19 | 视频按已验证方式打开（Embedded/PlayPage/无假内嵌） | VideoOpenPolicy + 内嵌 WebView/外链；reader-8.2/8.3-8.5 | ✅ |
| R20 | 播放失败不阻断、不伪装、保留上下文 | message-only + MediaSession；reader-8.3-8.5 | ✅ |
| R21 | 关闭/离开/退后台停止音频、无双重声 | MediaSessionController 单实例；reader-8.3-8.5 | ✅ |
| R22 | 正文链接临时层不自动收藏 | ExternalContent 临时 WebView、不写 Bookmark；reader-8.3-8.5 | ✅ |
| R23 | 链接失败安全降级 | 真实错误 + 浏览器回落；reader-8.3-8.5 | ✅ |
| R24 | 打开原文/链接可用回落、未知 scheme 确认 | navigator OriginalPage/HttpLink + scheme 确认；reader-8.2/8.3-8.5 | ✅ |
| R25 | 无障碍/48dp/200% 字体 | heading/role/48dp/可滚动；reader-7.7/8.4/8.3-8.5 | ✅ |
| R26 | 千块首屏/滚动性能 | LazyColumn 懒渲染 + 1000 块可达设备用例；精确时延见「性能说明」 | ◑ 可达性✅，精确时延性能专项 |
| R27 | 未验证能力无占位入口 | 动作由状态/策略决定；reader-7.4-7.5/8.2/8.3-8.5 | ✅ |

## 门禁与设备证据（reader 组最终）
| 项 | 结果 |
|---|---|
| JVM 单测 `:app:testDebugUnitTest` | **647 tests / 0 failures / 0 errors / 0 skipped** |
| `:app:lintDebug` | **0 errors / 18 warnings**（均既有依赖/Manifest 类） |
| `:app:assembleDebug` / `:app:assembleAndroidTest` | **BUILD SUCCESSFUL** |
| 设备 connected（Pixel_Tablet API36，累计） | ReaderScreenTest 16、ReaderAccessibilityPerfTest 9、ReadingPosition RoundTrip 4、ImageLoading 4、ImageViewer 4、ExternalContent 5（各批定向实跑 0 失败；媒体批 25/25 回归同批通过） |
| 快照解析 fixtures | `reader-7.1.md` golden 全绿（R01/R03/R17） |
| 平台中立 grep | 空 |

## 性能说明（R26）
千块可达性已在设备用例验证（1000 段落 + 混合媒体，首屏首块可见、`performScrollToIndex` 到末块无崩溃）。**精确「首屏 ≤1s / 冻帧 ≤500ms」硬件时延标定不在本组断言**，归 §12 千条千块性能专项（`performance.md`），在此之前 R26 记「可达性已验、精确时延待性能专项」，不虚标。

## 已知限制
- 位置恢复为「块 + 块内像素偏移」近似 D15 字符偏移（Compose LazyColumn 原生能力）。
- 内嵌视频播放用已验证平台页 + 桌面 UA WebView（Bilibili 直链页）；各平台播放器细节/自动播放策略/真后台双实例以现有设备用例与策略为准，深入硬件矩阵随 §12/§13 复核。
- 阅读主题仅作用正文区；顶栏/提示条用应用外壳色保证对比度。

## 签字
- 成员A（主实现）：§7.1–§8.5 各批实现与门禁/设备证据如上（各分支提交 + 子记录）。
- 成员B（质量与验收）/Lead：矩阵链接、文档内链、禁用词 grep 与数字一致性复核通过（各批评审记录见对应子记录；媒体批整体验收由 Lead 按证据收敛）。