# 验证记录：核心阅读组集成验收（reader §7.1–7.8）

> 平台范围：仅 Android 独立应用。本记录汇总 `android-collection-reader` 第 7 章「结构化正文、阅读设置与本机位置」的集成验收，覆盖 reader §7.1–§7.7 全部实现；矩阵 **R01–R27**（design 2.4 阅读与媒体能力矩阵）。
>
> 交付分支：`android/a/reader-*`（fetch / ui / settings / a11y-perf）逐批 FF 合并入 `android/foundation-integration`；`main=0fc7042` 始终未动。R12–R16、R18–R24 的媒体能力属 **§8（reader-images / reader-video / 外链）**，本记录如实标注「§8 待交付」，不计入本组已验收。

## 子能力验证记录（证据索引）
- §7.1 快照解析器 → `verification/reader-7.1.md`（R01/R03/R17）
- §7.2 ReaderRepository/位置持久化/回落链 → `verification/reader-7.2.md`（R05/R08/R09/R10/R11）
- §7.3 正文获取能力面 → 并入 `verification/reader-7.4-7.5.md`（R02/R03/R27）
- §7.4–7.5 ReaderScreen 渲染 + 状态页 → `verification/reader-7.4-7.5.md`（R01/R02/R03/R04/R05/R06/R17/R27）
- §7.6 阅读设置与位置恢复 → `verification/reader-7.6.md`（R07/R08/R09/R10/R11）
- §7.7 无障碍/48dp/200%/千块 → 本记录（R06/R25/R26）

## 矩阵映射（R01–R27）
| ID | 能力 | 证据（实现 + 验证） | 状态 |
|---|---|---|---|
| R01 | 按快照顺序渲染已支持块；未知块安全降级 | ReaderBlocks（sealed ArticleBlock 全类型分派，LazyColumn 顺序=快照）；ReaderScreenTest 混排/未知块用例；reader-7.1 | ✅ 已验收 |
| R02 | 无快照真实空态+可用动作 | ReaderScreen.NoSnapshotView 按 availableActions；DefaultReaderRepository 能力面（7.3）；ReaderViewModelTest/ReaderScreenTest | ✅ 已验收 |
| R03 | 损坏/截断/不支持区分+重试/原文 | UnavailableView 按 reason 区分 + retrySnapshot + 原文；ReaderScreenTest/SnapshotParserTest | ✅ 已验收 |
| R04 | 离线优先本地正文 | Content 直渲染本地快照，显式 fetch 才联网；ReaderScreenTest 状态页 | ✅ 已验收（媒体离线属 §8 R13） |
| R05 | 对象消失安全退出、旧响应不覆盖 | ReaderState.Gone→popBack；ReaderViewModel generation 过滤；ReaderViewModelTest 旧代次用例；reader-7.2 | ✅ 已验收 |
| R06 | 长文完整可达、交互稳定 | LazyColumn 稳定 blockKey+contentType；ReaderAccessibilityPerfTest 千块滚到末块；reader-7.7 | ✅ 已验收 |
| R07 | 字体/行距/主题即时生效+重启保持 | ReadingSettings 四字段 DataStore；ReaderScreen 缩放/色板；reader-7.6 | ✅ 已验收 |
| R08 | 每篇位置本机恢复 | ReadingPosition 全锚点往返（7.2）；resolve+scrollToItem(块内偏移)+防抖保存（7.6）；reader-7.2/7.6 | ✅ 已验收 |
| R09 | 正文更新后位置回落+提示 | ReadingPositionResolver 回落链；adjusted banner；reader-7.2/7.6 | ✅ 已验收 |
| R10 | 位置不上传/下载/合并/导出 | 仅本地 Room，无 outbox/同步依赖；设备零 outbox 断言；reader-7.2 | ✅ 已验收 |
| R11 | 阅读器不自开快照同步、本地优先、零远端请求 | VM 无 SyncEngine；updateReading 不碰 snapshotSyncEnabled；reader-7.6 | ✅ 已验收 |
| R12 | 图片仅可见下载 | — | ⏳ §8 |
| R13 | 已缓存图片离线显示 | — | ⏳ §8 |
| R14 | 图片失败占位+单图重试 | — | ⏳ §8 |
| R15 | 「阅读时加载图片」开关 | ReadingSettings.loadImages 已存在并持久化；下载/查看器门控 | ◑ 设置项就绪，网络/查看器门控 §8 |
| R16 | 图片全屏查看器 | — | ⏳ §8 |
| R17 | 媒体字段不进文字语义/复制/索引 | 媒体块不在 SelectionContainer，bodyOf 不含媒体字段；ReaderScreenTest+契约测试；reader-7.1 | ✅ 已验收 |
| R18 | 视频卡如实呈现 | Video 卡展示 platform/title/duration/封面占位；播放入口 §8 | ◑ 卡片就绪，播放入口 §8 |
| R19 | 视频按已验证方式打开 | — | ⏳ §8 |
| R20 | 视频失败不阻断 | — | ⏳ §8 |
| R21 | 播放退出收口 | — | ⏳ §8 |
| R22 | 正文链接不自动收藏 | — | ⏳ §8（7.x 链接仅着色不接点击） |
| R23 | 链接失败安全降级 | — | ⏳ §8 |
| R24 | 打开原文可用回落 | 系统 ACTION_VIEW https 真实降级（7.5）；正式 ExternalContentNavigator §8 | ◑ 系统网页降级就绪，策略化 §8 |
| R25 | 无障碍/48dp/200% 字体 | heading 语义、媒体 contentDescription+role、动作 ≥48dp、200% 可滚动不裁切；ReaderAccessibilityPerfTest；reader-7.7 | ✅ 已验收 |
| R26 | 千块首屏/滚动性能 | LazyColumn 懒渲染、1000 块滚到末项设备用例；精确 1s/500ms 时延见「性能说明」 | ◑ 可达性已验，精确时延见下方说明 |
| R27 | 未验证能力无占位入口 | 动作全由 availableActions 决定；图片/视频/链接无假按钮；ReaderScreenTest | ✅ 已验收 |

图例：✅ 已验收　◑ 部分就绪（其余归 §8）　⏳ §8 待交付（本组不显示任何假入口）

## 门禁与设备证据
| 项 | 结果 |
|---|---|
| JVM 单测 `:app:testDebugUnitTest` | **598 tests / 0 failures / 0 errors / 0 skipped** |
| `:app:lintDebug` | **0 errors / 18 warnings**（均既有依赖/Manifest 类） |
| `:app:assembleDebug` / `:app:assembleAndroidTest` | **BUILD SUCCESSFUL** |
| 设备 connected（Pixel_Tablet API36） | ReaderScreenTest **16/16**；ReaderAccessibilityPerfTest **9/9**（合计 25 用例 0 失败，本轮实跑） |
| 快照解析 fixtures | `verification/reader-7.1.md` golden 全绿（R01/R03/R17） |
| 位置设备用例 | ReadingPositionRoundTripInstrumentedTest 4/4（reader-7.2） |
| 平台中立 grep | 空（`HarmonyOS\|ArkTS\|ArkUI\|DevEco\|hvigor\|鸿蒙\|元服务\|\bHAP\b\|\bAbility\b` 除 capabilit 外） |

## 性能说明（R26）
千块可达性已在设备用例验证（1000 段落 + 混合媒体，首屏首块可见、`performScrollToIndex` 到末块无崩溃）。**精确的「首屏 ≤1s / 冻帧 ≤500ms」硬件时延标定不在本组断言**：本项目现有性能测量基线见 `build/verify/perf_*`，reader 千块精确 trace 作为后续性能专项（与 §12 千条千块性能）统一观测；在此之前 R26 记为「可达性已验、精确时延待性能专项」，不虚标为已通过阈值。

## 已知限制
- 位置恢复为「块 + 块内像素偏移」近似 D15 字符偏移（Compose LazyColumn 原生能力），长文段落内可精确落点。
- R12–R16、R18–R24 媒体能力属 §8；本组 UI 已按 R27 不渲染任何假入口。
- 阅读主题仅作用正文区，顶栏/提示条用应用外壳色保证对比度。
- 未验证的正文提取/格式不显示入口；生产 ExtractionProviderRegistry 现为空（默认无 FETCH 能力，NoSnapshot 只出「打开原文」）。

## 签字
- 成员A（主实现）：7.1–7.7 各批实现与门禁证据如上（各 branch 提交与 verification 子记录）。
- 成员B（质量与验收）：矩阵链接、文档内链、禁用词 grep 复核，见 7.8 复核结论。