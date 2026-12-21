# 验证记录：collection 收笺组（4.1–4.11，矩阵 I01–I18）

> 平台范围：仅 Android 独立应用（Kotlin / Jetpack Compose / Room / DataStore / OkHttp / Gradle）。
> 分支：全部经短生命分支开发、Lead 两轴评审后快进合并入 `android/foundation-integration`；`main` 保持 `0fc7042` 未动。
> 设备基线：Pixel_Tablet（API 36，emulator-5554）；构建 JDK：Android Studio JBR 21。

## 1. 分批次提交与验证文档
| 任务 | 内容 | 验证文档 |
|---|---|---|
| 4.1 | 私有 DraftStore + PrepareIntake | `4.1-intake-draft.md` |
| 4.2/4.3/4.4 | 链接提取/规范化+B-04 fixtures、预览查重两阶段、ConfirmIntake 事务/进度/守恒 | 见本文件 §2 |
| 4.5 | 提交后 Metadata/ArticleCapture + expectedVersion 守卫 | 见本文件 §2 |
| 4.6/4.7 | 单条/批量收笺 UI + AppContainer 装配 | `4.6-4.7-intake-ui.md` |
| 4.8/4.9 | 系统分享/外链/粘贴/拖放门控 | `4.8-4.9-intake-entry.md` |
| 4.10 | 正交状态收敛（离线/保存失败/抓取失败/重试/目标消失/进程恢复） | `4.10-intake-state.md` |

## 2. 累计门禁（集成分支实跑）
- JVM：`./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleAndroidTest` → **BUILD SUCCESSFUL**；**343 tests / 0 failures / 0 errors**；lint **0 error / 19 warning**（均既有项、非收笺）。
- 设备（Pixel_Tablet）：`connectedDebugAndroidTest` — `IntakeScreenTest` **17/17**、`SystemIntakeEntryInstrumentedTest` 全通过。
- 真实系统分享 E2E（`adb shell am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT https://example.com/e2e-share-flow -n .../.app.MainActivity`）：拉起收笺预览「识别 1 个链接 · 有效 1 · 无效 0…确认收下/返回修改/取消」，证据 `android/build/verify/4.11/01-share-intake.png|.xml`。

## 3. 能力矩阵 I01–I18 证据
| ID | 能力 | 证据 |
|---|---|---|
| I01 | 六来源统一草稿、确认后可见、取消零写 | PrepareIntakeUseCase + IntakeViewModel/IntakeScreenTest + 分享 E2E（取消不写） |
| I02 | 仅显式安全 scheme；拒绝无/危险 scheme 且可修正 | ExplicitHttpLinkExtractor + LinkNormalizer + B-04 fixtures + IntakeScreenTest |
| I03 | 规范化去 fragment/跟踪参数、保留内容参数、去重 | LinkNormalizer + intake_urls_v1.json fixtures + IntakeLinkGoldenFixturesTest |
| I04 | 重复返回当前文件夹/回收站位置 | LibraryRepository.locateBookmark + IntakePreviewUseCaseTest |
| I05 | 确认前零收藏事实/outbox、分项 | ConfirmIntakeUseCase 无 Repository 泄漏于 prepare；ConfirmIntakeUseCaseTest.conservation |
| I06 | 批量分项 NEW/EXISTING/INVALID/FAILED + 守恒 | ConfirmIntakeUseCaseTest.conservationAcrossMixedOutcomes + IntakeViewModelTest |
| I07 | 系统分享进入确认 | IntakeLaunch/Manifest SEND + SystemIntakeEntryInstrumentedTest + 真机分享 E2E |
| I08 | 粘贴仅用户点击读取、无后台 | AndroidClipboardTextSource.readClipboardText（一次性）+ IntakeViewModelTest paste 分支 |
| I09 | 外部链接交付复用单条/批量、不绕过校验 | Manifest VIEW(http/https) + MainActivity 二次拒绝 + SystemIntakeEntryInstrumentedTest |
| I10 | 外部拖放等价、窗口能力门控（当前 N 无入口） | IntakeDragDropCapability(生产空集)/DragDropPayloadParser + IntakeDragDropTest + nonLinkDrop 设备测试 |
| I11 | 空输入独立空态、确认禁用 | IntakeViewModel/IntakeScreenTest |
| I12 | 离线立即保存、如实待同步 | IntakeReducerTest/IntakeViewModelTest（offline: capture.calls=0, committed=1）|
| I13 | AI/抓取失败不阻塞、回退标题+重试 | DefaultCaptureUseCase + IntakeViewModelTest（打开原文/稍后重试）|
| I14 | 本地保存失败保留输入、同 operationId 重试至多一条 | IntakeReducerTest/IntakeViewModelTest + ConfirmIntakeUseCaseTest.operationId 稳定 |
| I15 | 超长输入不改变保存值、可核验完整链接 | ExplicitHttpLinkExtractorTest.longUrl + IntakeScreen「查看完整链接」 |
| I16 | 已有目标确认前消失按事实重判、不导航已删 | IntakePreviewUseCaseTest.disappearingTarget + Confirm 重读 Room |
| I17 | 千条批量可操作、真实进度、计数守恒 | IntakeScreenTest（LazyColumn 滚动）+ IntakeViewModelTest（真实进度折叠）|
| I18 | 未验证入口不呈现（拖放 N、无占位） | IntakeDragDropCapability 生产空集 → 不渲染拖放入口；无「敬请期待」占位 |

## 4. 入口审查（I18）
- 系统分享：Manifest `SEND` 仅 `text/plain`（不吞图片/文件）；外部链接：`VIEW` 仅 `http/https`（DEFAULT+BROWSABLE），其它 scheme/无 host 由 MainActivity 二次拒绝。
- 粘贴：仅显式点击读取一次，无 ClipboardManager 监听/后台读取。
- 拖放：B-01 未批准任何窗口形态 → `IntakeDragDropCapability.supportedFormFactors` 为空 → 不渲染任何拖放入口（level N）。
- 未验证收笺形式/智能增强：无入口、无「敬请期待」占位。

## 5. 已知限制
- I10 真机拖放保持 N，待 B-01 签署窗口形态后把形态加入 `supportedFormFactors` 即可开放（数据变更，不新增占位入口）。
- metadata/article 抓取在飞行模式走 Pending；ARTICLE 依赖已验证 `ExtractionProvider`，生产默认空→Unsupported（不伪造）。
- 4.5 抓取 transport 已在装配期用页面抓取专用（无凭据、允许重定向）客户端隔离。

## 6. 结论
收笺能力（I01–I18）在真实设备与 JVM 上均有可复现实证；M/C 档位不因代码存在自动视为完成，未验证形（I10 真机拖放）明确保留 N 且无入口。