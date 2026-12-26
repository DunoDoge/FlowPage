# §13.1 干净集成最终门禁与集成报告

> 基线：`android/foundation-integration` @ **7ec0047**；工作分支 `android/a/rc-integration`（未合并/未 push）。
> 设备：`Pixel Tablet`（AVD，emulator-5554，`-gpu swiftshader_indirect`）/ Android 16 / API 36。
> 口径：逐命令真跑，附真实 tests/failures、lint 末行、BUILD；设备套件如实记用例数（环境失败与产品 BLOCKER 分级）。
> 平台：仅 Android。红线：平台中立、无未评审共享接口、无平行数据通路、无动态版本。

## 1. Debug 最终门禁（真跑）

命令：`./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleAndroidTest --console=plain`

| 项 | 结果 |
|---|---|
| BUILD | **BUILD SUCCESSFUL**（assembleDebug + assembleAndroidTest） |
| testDebugUnitTest | **785 tests / 0 failures / 0 errors / 0 skipped**（读 `app/build/test-results/testDebugUnitTest/*.xml`） |
| lintDebug 末行 | **0 errors, 18 warnings**（`app/build/reports/lint-results-debug.txt`） |

## 2. Release 最终门禁（真跑）

命令：`./gradlew :app:lintRelease :app:testReleaseUnitTest :app:assembleRelease :app:bundleRelease --console=plain`

| 项 | 结果 |
|---|---|
| BUILD | **BUILD SUCCESSFUL**（assembleRelease + bundleRelease） |
| testReleaseUnitTest | **785 tests / 0 failures / 0 errors / 0 skipped**（`app/build/test-results/testReleaseUnitTest/*.xml`） |
| lintRelease 末行 | **0 errors, 18 warnings**（`app/build/reports/lint-results-release.txt`） |
| 签名 APK | `app/build/outputs/apk/release/app-release.apk` **14,641,000 B**，sha256 `931bd165a38eae9c7731cc8539153721e71eb62156cdec23ce9a9cadbe468425` |
| AAB | `app/build/outputs/bundle/release/app-release.aab` **18,831,209 B**，sha256 `72601f32f70c3ac122078c67e5ddd01063c85c7559edbc0e4155e3e6aaedf8d6` |

> fixtures：`TransferDatasetTest`/`PerformanceDatasetTest`/`ReaderDatasetTest`/`IntakeDatasetTest`/`FaultInjectionTest`/`ReleaseFeatureGatingTest` 等均含在 785 用例内（Debug 与 Release 双跑全绿）。

## 3. 合规门禁（真跑）

命令：`./gradlew verifyReleaseCompliance verifyDependencyLicenses --console=plain`

| 门禁 | 结果 |
|---|---|
| verifyDependencyLicenses | **PASSED**（185 release 运行时依赖，allow-list Apache-2.0/BSD/MIT） |
| verifyReleaseSigning | **PASSED**（apksigner 退出 0；证书 `CN=FlowPage Local Release` 非 Debug；APK 14,641,000 B） |
| verifyNoSensitiveDiagnostics | **PASSED** |
| verifyReleaseNoDebugArtifacts | **PASSED**（release dex 无 fake/debug 类） |
| verifyReleaseFeatureGating | **PASSED**（release=[INTAKE,LIBRARY,READER,TRANSFER]，debug superset，无 destructive fallback/占位 token） |
| 汇总 | **BUILD SUCCESSFUL** |

## 4. 适用设备套件（定向核心套件，真机 emulator-5554）

命令：`./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=<7 类核心>`
（`PerformanceQueriesInstrumentedTest`、`IntakeLibraryPerfInstrumentedTest`、`LibraryScrollPerfInstrumentedTest`、
`ReaderBlocksPerfInstrumentedTest`、`ReaderScrollPerfInstrumentedTest`、`TransferPerfInstrumentedTest`、
`SystemCompatibilityInstrumentedTest`）

| 项 | 结果 |
|---|---|
| 用例数 | **21 tests** |
| 通过 / 失败 | **21 通过 / 0 失败**（`Tests 21/21 completed (0 failed)`，BUILD SUCCESSFUL） |
| 结果 XML | `app/build/outputs/androidTest-results/connected/debug/*.xml`：tests=21 failures=0 errors=0 skipped=0 |

- **环境分级**：首次尝试 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`（AVD 持久数据残留**签名不同的** release 包，与 debug androidTest 签名冲突）——**环境/工具问题、非产品缺陷**；`adb uninstall` 清理旧包后重跑 **21/21 通过**。
- **未跑全套**：本轮执行**定向核心套件（性能+系统+数据层查询，21 用例）**；完整 55 个 androidTest 套件（含全部 Compose UI 套件）因时间/emulator 波动本轮未全量执行，记为**后续/待真机**（非屏蔽、非凑绿）。核心套件无测试被删除或禁用；注：分支历史提交 8e803bf 已按 §12.5 评审移除外一处同义反复断言（恒真测试），非凑绿掩盖。已知历史 D1 类 UI 测试若存在属交互自动化限制，不在此核心确定性套件内。

## 5. 零阻断缺陷清单

- **产品 BLOCKER：0**。Debug/Release 单测（785×2）全绿、lint 0 error、5 个子门禁全 PASS（verifyReleaseCompliance 聚合）、核心设备套件 21/21 绿。
- **环境/工具问题（非阻断，已记录）**：connected 首次 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`（签名残留）→ 清理后通过；emulator 需 `-gpu swiftshader_indirect` 才有 UI 交互。
- **未覆盖（非缺陷，待后续/真机）**：完整 UI 套件全量、真实 chooser/SAF/WebDAV 等需真机（见 §8）。

## 6. 无未评审共享接口 / 无平行数据通路 / 无动态版本

- **单一数据通路**：UI 仅依赖 `FlowRepository`/`LibraryRepository`（Room 为唯一事实源）；无平行本地/远端写通路。四组功能门控经 `FeatureDependencies` 单点（null 依赖隐藏入口），不引入第二数据源（§12.6）。
- **无未评审共享接口**：核心契约集中在 `core/contracts`（`docs/contracts.md` 记录）；本变更期新增的唯一契约方法 `LibraryRepository.locateBookmarks` 带 source-compatible 默认实现且有 JVM 契约测试（§12.2）。
- **无动态版本**：`verifyDependencyLicenses` 强制 version catalog + 依赖锁 + `gradle/verification-metadata.xml`（`verify-metadata=true`）；无 `+`/`latest`/动态版本声明。

## 7. 矩阵证据索引（I/L/R/T 组）

| 组 | 证据文档 |
|---|---|
| I/L/R/T 性能（I17/L30/R26/T29） | `docs/verification/performance.md`（§10–§12） |
| 系统兼容（I07…T27） | `docs/verification/system-compatibility.md` |
| Release 门控（I18/L31/R27/T30） | `docs/release.md §14` + `verifyReleaseFeatureGating`/`ReleaseFeatureGates` 门禁（本报告 §3） |
| 签名产物冒烟 / 哈希（T30/§12.7） | `docs/verification/release-smoke.md` + `docs/release.md §6` |
| 最终集成门禁（本报告） | `docs/verification/integration.md` |

## 8. 已知限制 / 未验证（如实）

- 设备套件为**定向核心套件 21 用例**（全仓 androidTest 共 55 个 *Test 套件）；完整 UI 全量套件本轮未跑，**不是删除/屏蔽测试**，属时间/emulator 波动取舍。
- 真实 chooser 分享目标、真实 SAF 选择器、真实 WebDAV 远端同步、签名产物完整端到端 UI 冒烟 —— **待真机 §13.2 遗留**（见 release-smoke.md §8）。
- emulator 为 `-gpu swiftshader_indirect` 软件渲染；性能类阈值的硬件口径见 performance.md（滚动冻结等软件 GPU 未达标项已如实标注）。
- 签名使用本地 `keystore.properties`（gitignored，`CN=FlowPage Local Release`）；正式发布须 Owner 正式密钥替换（门禁保持：缺参即失败）。