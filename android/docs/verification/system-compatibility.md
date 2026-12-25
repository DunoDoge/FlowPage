# 系统兼容矩阵验收（§12.5）

> 设备：`Pixel Tablet`（AVD，emulator-5554）/ Android 16 / **API 36** / **debug 构建** / app-debug.apk sha256
> `ce0b99…0693`；网络：本地离线等价（分享/SAF 查询本地解析）。
> 设备测试：`com.dunodoge.flowpage.system.SystemCompatibilityInstrumentedTest`（真实 app + 生产组件，ActivityScenario/UiDevice/生产类断言）。
> 口径：**C=自动化覆盖通过；M=人工证据；N=未覆盖/待真机**。未真实可行的子项（真实读屏走查、真实 chooser 目标发送、
> 跨窗口拖到不支持窗口、真实音频播放）如实标 N/待真机，不伪装。截图见 §5（`android/build/verify/system/fp-system/`）。

---

## 1. 结果总表（逐子项）

| # | 子项 | 方法/步骤 | 预期 | 实际 | 证据 | 状态 |
|---|---|---|---|---|---|---|
| 1 | 旋转 | `ActivityScenario.launch(MainActivity)`→`recreate()`→RESUMED | 不重复写、页面存活 | 重建后 activity 未 finishing；书签计数重建前后不变；同 operationId 重放不增行 | `rotationRecreateNoDuplicateWrite` / `PERF_SYS rotation noDuplicateWrite=true count=1` | **C** |
| 2 | 进程回收 | 真实进程死亡 + SavedStateHandle 恢复编辑现场 | 恢复草稿、无重复收藏、无旧响应覆盖 | `recreate()` 仅近似配置变更，**未真实杀进程**；SavedStateHandle 真机专项未跑 | —（未自动化） | **N（待真机）** |
| 3 | 系统返回 | 逐层返回（菜单→选择→批量→页签→app） | 逐层消化、状态保留、不吞返回 | 既有 `FlowPageAppNavigationTest` 覆盖导航栈返回；根页 back 正常退出 app（正确语义） | `FlowPageAppNavigationTest`（既有） | **C（既有覆盖）** |
| 4 | 读屏语义 | 关键页面 dump 层级 + contentDescription/role/焦点 | 关键节点有语义、48dp 热区 | home dump 27,257 字节、`content-desc` 节点 4、文本节点 14；组件 `testTag` 语义见既有用例 | `a11yHierarchyDumpAndBackHandled` / `PERF_SYS a11y contentDesc=4 textNodes=14` + `home_dump.xml` | **C（自动化语义）/ 人工读屏 N** |
| 5 | 200% 字体 | `settings put system font_scale 2.0`→重启→dump/截图 | 关键文字可读不截断 | 200% 下 home dump 文本可读（`☰ 资料库`/`流笺`/`收笺`/`搜索`/`排序：最新`），未崩溃 | `home_font200.png` / `home_font200_dump.xml` | **C** |
| 6 | 权限拒绝 | `PermissionGateway` 拒绝注入 | 仅降级受影响动作，其余可用 | 被拒动作=`Degraded`，无关动作=`Allowed`，授权后=`Allowed`；foundation 默认全允许 | `permissionDenialDegradesOnlyAction` / `PERF_SYS permission denyDegradesOnlyAffected=true` | **C** |
| 7 | 真实系统分享 | `queryIntentActivities(ACTION_SEND/text)` + 不误报 | 有目标才可发；取消/无目标不误报成功、数据不变 | emulator 解析到 **6** 个分享目标；未实际发送 → 本地计数不变、无虚假成功 | `systemShareNoChooserTargetNoFalseSuccess` / `PERF_SYS share chooserTargets=6 dataUnchanged=true` | **C（查询/不误报）/ 真实目标发送 N（待真机）** |
| 8 | 拖放 / SAF | 全量存储权限检查；ACTION_OPEN/CREATE_DOCUMENT 解析；取消零写 | 不用全量存储；取消零写入；跨窗口拖到不支持保持 N（无入口） | **不持有 `MANAGE_EXTERNAL_STORAGE`**；取消零写；emulator 无 SAF resolver（open/create target=0）；跨窗口拖放无自动化路径 | `safNoBroadStorageCancelNoWrite` / `PERF_SYS saf broadStorageGranted=false openTargets=0 createTargets=0` | **C（无越权/取消零写）/ SAF 选择器与跨窗口拖放 N（待真机）** |
| 9 | 媒体后台收口 | `MediaSessionController` 单实例 + 退后台 stop | 无双重声音、离开/退后台停止并释放 | 替换即停+释放旧实例（单实例）、`stop` 幂等（不重复停）、`release` 释放；模拟无真实音频 | `mediaSingleInstanceAndBackgroundStop` / `PERF_SYS media singleInstance=true stopIdempotent=true backgroundStopCalled=true` | **C（控制器模拟）/ 真实音频 N（待真机）** |

---

## 2. 矩阵 ID 覆盖

| ID | 要求（design 摘要） | 覆盖子项 | 证据 | 状态 |
|---|---|---|---|---|
| I07 | 文本/链接分享进入预览，确认前零写入、取消无收藏 | #7 分享（不误报/数据不变）、#1 无重复写 | `systemShareNoChooserTargetNoFalseSuccess` / `rotationRecreateNoDuplicateWrite` | C |
| I08 | 点击粘贴才读剪贴板，无后台读取 | 既有剪贴板/粘贴用例（收笺 `PasteButton`） | 既有 `IntakeScreenTest` | C（既有） |
| I09 | 外部 HTTP 复统一确认流程，不绕校验 | 既有外部入口用例 | 既有 `ExternalContentInstrumentedTest` | C（既有） |
| I10 | 窗口外拖入复用收笺+去重，非链接零写 | #8 拖放（自动化路径缺失） | — | N（待真机） |
| L29 | 返回先关菜单/选择/批量再退，保留上下文 | #3 返回 | `FlowPageAppNavigationTest` | C |
| R19 | 视频仅验证内嵌/系统播放页 | 既有 reader-video 用例 | 既有 `ReaderScreenTest`/video | C（既有） |
| R20 | 播放失败保留位置+网页回落 | #9 媒体控制器（失败/离开释放） | `mediaSingleInstanceAndBackgroundStop` | C（控制器）/真实播放 N |
| R21 | 关闭/离开/退后台停音频，无双重声音 | #9 媒体单实例 | `mediaSingleInstanceAndBackgroundStop` | C（模拟） |
| R22 | 正文链接临时阅读不自动收藏，返回原位 | 既有 reader/external 用例 | 既有 `ExternalContentInstrumentedTest` | C（既有） |
| R23 | 链接失败保留正文；非 HTTP 明确确认 | 既有 external 用例 | 既有 `ExternalContentInstrumentedTest` | C（既有） |
| R24 | 打开原文用完整链接+系统网页回落 | #4 读屏语义/既有 | 既有 external | C（既有） |
| T01 | SAF/打开方式/文件分享直达导入预览，确认前零写入 | #8 SAF（无越权/取消零写）、既有导入用例 | `safNoBroadStorageCancelNoWrite`、`ImportCommitCoordinatorInstrumentedTest` | C |
| T14 | 仅 SAF 目标完整写入/关闭报成功，取消为取消/失败 | #8 SAF 取消零写 | `safNoBroadStorageCancelNoWrite`、既有 `ExportShareInstrumentedTest` | C（取消零写）/ 真实 SAF 目标 N |
| T16 | 行/详情/Reader 分享先预览含链接标题 | #7 分享 | `systemShareNoChooserTargetNoFalseSuccess` + 既有 `ShareSheetTest` | C |
| T17 | 批量分享为单行空格分隔完整链接文本 | 既有分享用例 | 既有 `ExportShareInstrumentedTest`/`ShareSheetTest` | C（既有） |
| T18 | 分享失败/取消不显示成功且可重试、数据不变 | #7 数据不变/不误报 | `systemShareNoChooserTargetNoFalseSuccess` | C |
| T19 | 文件交互只访问用户交付 URI，不申请全量存储 | #8 无全量存储权限 | `safNoBroadStorageCancelNoWrite` | C |
| T26 | 全量清理明示并可断同步 | 既有 wiper 用例 | 既有 `LocalDataWiperInstrumentedTest` | C（既有） |
| T27 | 清理失败保留未完成可重试（WipeJournal） | 既有 wiper 用例 | 既有 `LocalDataWiperInstrumentedTest` | C（既有） |

> 说明：I08/I09/I22/R19/R22/R23/R24/T17/T26/T27 等由既有专项设备/UI 用例覆盖（本表引用其类名）；
> §12.5 新增的 `SystemCompatibilityInstrumentedTest` 补齐旋转/无重复写、读屏 dump、200% 字体、权限降级、媒体收口、
> 分享不误报、SAF 无越权/取消零写。

---

## 3. 缺陷闭环（关键不变量）

- **无重复写**：同 `operationId` 重放不增行；`ActivityScenario.recreate()` 前后书签计数不变（`count=1` 稳定）。
- **无旧响应覆盖**：`recreate` 后 activity 未 finishing，UI 由 `container` 单一事实源驱动；无并发写（幂等 operationId）。
- **后台音频**：`MediaSessionController` 单实例（attach 新即停+释放旧）、`stop` 幂等、退后台/离开 stop 被调用（模拟）。
- **无越权文件访问**：不持有 `MANAGE_EXTERNAL_STORAGE`；文件交互仅经用户交付 URI/SAF；取消零写入。
- **无虚假成功**：分享未实际发送 → 不报成功、本地数据不变；SAF 取消零写入。

---

## 4. 门禁 / connected 真实结果

- Debug 门禁 `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleAndroidTest` → **BUILD SUCCESSFUL**；单测 779/0/0/0；lint **0 errors, 18 warnings**。
- connected `SystemCompatibilityInstrumentedTest` → Pixel_Tablet(AVD)-16 **6/6 通过**（旋转/读屏/权限/媒体/分享/SAF）。原始 logcat：`build/perf_syscompat3.txt`（PERF_SYS）。

---

## 5. 截图与 dump 清单（人眼检查）

持久目录：`android/build/verify/system/fp-system/`（adb pull；connected 卸载前置已 pull）。

| 文件 | 内容 |
|---|---|
| `home.png` | 主页（1000+ 导航/收笺/搜索/排序）默认字号 |
| `home_font200.png` | 主页 **200% 字体**（关键文字可读不截断） |
| `home_dump.xml` | 主页 uiautomator 层级（关键节点语义） |
| `home_font200_dump.xml` | 200% 字体主页层级 |

> `build/` 为运行产物目录（不入库）；人工验看上述 png/xml。测试内 a11y dump 亦断言非空（27,257 字节）。

---

## 6. 未验证 / 待真机（如实）

- **真实进程死亡（SavedStateHandle 恢复编辑现场）**：#2 仅 `recreate()` 近似配置变更，真实杀进程未模拟 → N。
- **真实读屏（TalkBack 走查）**：#4 自动化语义 dump 覆盖 contentDescription/role；真人读屏终判 → N（人工）。
- **真实系统分享目标发送**：#7 emulator 解析到 6 个目标但未真实发送；真实 chooser 目标端到端 → N（待真机）。
- **跨窗口拖放 / 真实 SAF 选择器**：#8 emulator 无 SAF resolver（open/create=0），跨窗口拖放到不支持窗口无自动化/无入口 → N（待真机）。
- **真实音频播放**：#9 以 `MediaSessionController` 模拟验证 stop/释放/单实例；真实 WebView 音频退后台静音 → N（待真机）。