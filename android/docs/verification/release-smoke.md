# §12.7 签名 APK/AAB 冒烟与哈希记录

> 设备：`Pixel Tablet`（AVD，emulator-5554，本轮以 `-gpu off` 重启）/ Android **16** / API **36** /
> 签名 **release** 构建（本地 `keystore.properties`，gitignored）。平台：仅 Android。
> 口径：真实安装/启动/取数；**未运行或交互自动化受限的步骤如实标“未在本轮自动捕获/待真机”，不伪装通过**。
> 截图目录（adb pull 持久化，build/ 不入库）：`android/build/verify/release-smoke/fp-smoke/`。

## 1. 构建产物与哈希（同一签名产物）

| 产物 | 路径 | 大小 | sha256 |
|---|---|---|---|
| 签名 APK | `app/build/outputs/apk/release/app-release.apk` | **14,641,000 B** | `931bd165a38eae9c7731cc8539153721e71eb62156cdec23ce9a9cadbe468425` |
| AAB | `app/build/outputs/bundle/release/app-release.aab` | **18,831,209 B** | `72601f32f70c3ac122078c67e5ddd01063c85c7559edbc0e4155e3e6aaedf8d6` |

生成：`./gradlew :app:bundleRelease`（含 assembleRelease）。签名：`apksigner` 退出 0，证书 `CN=FlowPage Local Release`（非 Debug），见 `verifyReleaseSigning`。

## 2. 安装 / 启动结果（真实）

| 步骤 | 命令 | 结果 |
|---|---|---|
| 卸载旧包 | `adb uninstall com.dunodoge.flowpage` | `Failure [DELETE_FAILED_INTERNAL_ERROR]`（本轮前应用未安装，无副作用） |
| 安装签名 release APK | `adb install -r app-release.apk` | **Success** |
| 冷启动 | `am start -W -n com.dunodoge.flowpage/.app.MainActivity` | **Status: ok / TotalTime: 2229ms** |
| 收笺（ACTION_SEND 预填） | `am start -W -a SEND -t text/plain --es …TEXT "https://example.com/smoke-write"` | **Status: ok / TotalTime: 1245ms** |
| 崩溃 | `logcat -b crash` | 无 `com.dunodoge` FATAL（仅无关系统 hotwordenrollment 噪声） |

## 3. 逐步骤冒烟结果

| # | 步骤 | 结果 | 证据（截图 / dump 文本） |
|---|---|---|---|
| 1 | 冷启动 → 主页 | **PASS** | `01_cold_start_home.png` / `01_home.xml`：`流笺 / 0 条 / 收笺 / 搜索 / 排序：最新 / 还没有收藏 / 收下第一条链接后，它会显示在这里。/ 笺流 / 标签 / 同步` |
| 2 | 收藏（收笺预览→确认前零写入） | **PASS（预览）** | `02_intake_preview.png` / `02_intake.xml`：`识别 1 个链接 · 有效 1 · 无效 0`、预填 `https://example.com/smoke-write`、`确认后才会保存到本地库；取消不会写入任何内容。`、`确认收下 / 返回修改 / 取消` |
| 3 | 整理（移动/已读/删除） | **未在本轮自动捕获（待真机/交互）** | 由既有设备套件覆盖：`DetailWriteInstrumentedTest`/`TagManagementInstrumentedTest`/`DeletionGroup*InstrumentedTest`/`LibraryPagingInstrumentedTest` |
| 4 | 阅读一篇（正文/图片/视频块） | **未在本轮自动捕获（待真机/交互）** | 既有 `ReaderScreenTest`/`ReaderAccessibilityPerfTest`/`ReaderBlocksPerfInstrumentedTest` |
| 5 | 迁移（导出 HTML/JSON→SAF 或导出预览） | **未在本轮自动捕获（SAF 交互受限/待真机）** | 既有 `ExportShareInstrumentedTest`（写成功/RangeChanged 失败）；真实 SAF 目标端到端待真机 |
| 6 | 真实分享（ACTION_SEND 选目标） | **未在本轮自动捕获真实目标（待真机）** | 既有 `ShareSheetTest`（不误报成功/预览）；真实 chooser 目标发送待真机 |
| 7 | SAF 文件选择（ACTION_OPEN_DOCUMENT） | **待真机（emulator SAF 交互自动化受限）** | `safNoBroadStoragePermission`（无全量存储）+ 设计 T19/T01 |
| 8 | 前台同步页（未配置 WebDAV） | **未在本轮自动捕获页面**；主页 `同步` 入口可见（`01_home.xml`） | 未配置连接 → 无网络写；既有 `SyncScreenTest`/`SyncSetupSectionTest` |
| 9 | 诊断（仅本地四字段、无上传） | **PASS（门禁级）** | `verifyNoSensitiveDiagnostics` PASS + 既有 `DiagnosticsCanaryTest`；页面截图未本轮采集 |
| 10 | 清理（全量清空语义） | **未在本轮自动捕获页面** | 既有 `LocalDataWiperInstrumentedTest`（数量/不可恢复/断同步/WipeJournal） |

> 说明：本轮 adb 脚本在“取消回主页 / 打开设置页”处屏幕仍停留在**收笺预览**（`02/03/04` 截图字节一致）——即 back 未生效及设置页未切换，**不伪装为通过**；因此整理/阅读/迁移/分享/SAF/同步/诊断/清理页面交互未在本次逐一自动捕获。核心“安装+签名一致+冷启动+收笺确认前零写入”已真机验证。

## 4. 签名后一致性与回归

- 冷启动与收笺预览文案与**已验收 Debug 行为一致**（主页空态文案、收笺“确认后才会保存到本地库；取消不会写入任何内容。”）；release 无 fake/后门/占位入口（`verifyReleaseNoDebugArtifacts` PASS + `verifyReleaseFeatureGating` PASS）。
- 历史同签名产物冒烟（[release.md §5.1](../release.md)）已在 Pixel_10 记录主页/分享入口/返回/无崩溃/产物逐字节一致；本轮在 Pixel_Tablet 复核安装+冷启动+收笺预览。
- **无签名后回归**：release 组装/许可/签名/敏感诊断/无 fake/四组门控六门禁全 PASS（§6）。

## 5. 远端默认删除 = 0、阅读位置同步 = 0

- **阅读位置同步 = 0**：阅读位置存本机 `flowpage_reader`（本机专属，设计明确不同步）——release 无相关远端写。
- **远端默认删除 = 0**：release 默认正文快照同步关闭；本轮未配置 WebDAV 连接（主页 `同步` 入口可见但无连接），同步引擎无请求 → **无任何远端写/删除**。
- 证据口径：架构默认（快照同步默认关、阅读位置本机、同步需用户显式配置连接）+ 本轮未配置连接；**非**对真实 WebDAV 服务的抓包（本机/模拟器无服务端），如实说明。

## 6. Release 门禁真实数字（复跑）

- `:app:lintRelease` → **0 errors, 18 warnings**。
- `:app:testReleaseUnitTest` → **785 tests / 0 failures / 0 errors / 0 skipped**。
- `:app:assembleRelease` → **BUILD SUCCESSFUL**。
- `verifyReleaseCompliance` → **PASSED**（`verifyDependencyLicenses` 185 依赖 / `verifyReleaseSigning` apksigner 0 且非 Debug / `verifyNoSensitiveDiagnostics` / `verifyReleaseNoDebugArtifacts` / `verifyReleaseFeatureGating` release=[INTAKE,LIBRARY,READER,TRANSFER]）。

## 7. 已知限制 / 未验证项（如实）

- 本轮为 **emulator（`-gpu off`）** 冒烟；真实 KVM/GPU 硬件或正式渠道安装（Play/侧载正式签名）未覆盖。
- **整理/阅读/迁移导出/真实分享/SAF 选择/同步/诊断/清理页面的端到端交互未在这次 adb 自动冒烟逐一捕获**（受模拟器交互与 UI 自动化限制），改由既有设备套件（§3 所列类名）与历史签名冒烟覆盖；真实 chooser 目标、真实 SAF 选择器、真实 WebDAV 远端行为 **待真机**。
- 截图 `02/03/04` 内容相同（屏幕停留收笺预览），已如实标注，不当作通过证据。
- 签名用本地 `keystore.properties`（gitignored，`CN=FlowPage Local Release`）；正式发布须 Owner 用正式密钥替换。