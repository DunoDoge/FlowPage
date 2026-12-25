# 发布说明与发布门禁（Android 独立应用）

> 状态：W8 发布合规（tasks.md §15.1–15.7）交付物。平台范围：仅 Android 独立应用
> （Kotlin / Jetpack Compose / Room / DataStore / OkHttp / Gradle）。
> 配套：[privacy.md](privacy.md)、[rollback.md](rollback.md)、[ci-review.md](ci-review.md)、
> [dependency-baseline.md](dependency-baseline.md)、[build.md](build.md)。

本文固定发布身份、构建类型分流、签名责任、发布门禁、产物与许可清单、支持边界和发布检查单。

## 1. 发布身份与版本（B-03）

| 项 | 值 |
|---|---|
| applicationId | `com.dunodoge.flowpage` |
| versionCode | `1` |
| versionName | `1.0.0` |
| compileSdk / targetSdk / minSdk | 36 / 36 / 26 |
| 构建 JDK | 21（`jvmToolchain(21)` + `VERSION_21`） |

applicationId、版本号均为固定值，不填假定占位；发布门禁会在不一致时失败（`verifyReleaseSigning`）。

## 2. debug / release 分流（15.1 / 设计 D20）

| 维度 | debug | release |
|---|---|---|
| 代码压缩（R8） | 关闭 | 开启（`isMinifyEnabled = true`） |
| 资源压缩 | 关闭 | 开启（`isShrinkResources = true`） |
| keep 规则 | 不需要 | `app/proguard-rules.pro` 最小实测规则（序列化 DTO / 枚举 / OkHttp 可选依赖告警） |
| 网络明文 | 受控替换：默认禁明文，仅允许 `localhost` / `127.0.0.1` / `10.0.2.2` 本机测试端点（`src/debug/res/xml/network_security_config.xml`） | 仅 HTTPS：`app/src/main/res/xml/network_security_config.xml` 全部禁明文 |
| 调试日志 | 可开（固定事件码，无自由文本） | 关闭（`NoopDiagnosticsLog` / `FixedEventDiagnosticsLog.release()` 恒静默） |
| fake / 测试后门 / 调试服务 | 可用（仅测试源集与共享测试源集） | 不含：测试替身只编译进 `src/sharedTest` 与 `src/test` / `src/androidTest`，`main` 不引用；`verifyReleaseNoDebugArtifacts` 再对 APK dex 断言无 fake 类 |

- 共享测试替身（`core/contracts/fake`）位于 `app/src/sharedTest/`，被 JVM 单测与设备仪器测试共同使用，
  **不进入 `main`，因此不进入 release**。生产装配 `FeatureDependencies.production(...)` 只接受调用方传入的
  真实 `SyncEngine`，不再默认回退到 fake。
- 网络安全配置分流通过同名资源覆盖实现：release 用 `src/main` 的“仅 HTTPS”，debug 用 `src/debug` 的受控明文白名单。

## 3. 签名与密钥管理（B-03）

- **责任**：正式发布签名密钥由项目 Owner 拥有并本地保管；keystore 与密码**绝不入库**
  （`.gitignore` 已忽略 `*.jks` / `*.keystore` / `keystore.properties` / `local.properties`）。
- **注入方式**：构建从环境变量优先读取，其次读被忽略的 `keystore.properties`：
  `FLOWPAGE_RELEASE_STORE_FILE` / `FLOWPAGE_RELEASE_STORE_PASSWORD` /
  `FLOWPAGE_RELEASE_KEY_ALIAS` / `FLOWPAGE_RELEASE_KEY_PASSWORD`。CI 只经 CI secret 注入，明文不落盘。
- **禁 debug 证书兜底**：缺少正式参数时 release 不签名（产物为 `app-release-unsigned.apk`），
  `verifyReleaseSigning` 直接失败；从不回退到 Android 调试证书。
- **本地跑通门禁**：`scripts/create-local-release-keystore.sh` 生成仅供本机门禁使用的本地 keystore
  与 `keystore.properties`（均被忽略、不入库）。正式发布前必须由 Owner 用其正式密钥替换。
- **签名校验**：`verifyReleaseSigning` 在组装后调用 SDK `apksigner verify --print-certs`：以退出码 0 判定
  通过，并断言签名证书 DN 不是 `CN=Android Debug`。

## 4. 发布门禁命令（在 `android/` 下执行）

```bash
# Debug 门禁（每个 PR / 每日集成必过）
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug

# Release 门禁（发布前）
./gradlew :app:lintRelease :app:testReleaseUnitTest :app:assembleRelease
# 需要 AAB 时
./gradlew :app:bundleRelease

# 发布合规校验（许可 / 签名 / 敏感诊断 / release 无 fake）
./gradlew verifyReleaseCompliance
# 等价于以下四项：
./gradlew :app:verifyDependencyLicenses :app:verifyReleaseSigning \
          :app:verifyNoSensitiveDiagnostics :app:verifyReleaseNoDebugArtifacts
```

推荐直接用封装脚本：`scripts/pre-push-gate.sh`（本地快速门禁）与
`scripts/verify-release-gate.sh`（完整签名发布门禁）。

## 5. 本次门禁实测结果（真实命令输出）

| 门禁 | 命令 | 结果 |
|---|---|---|
| Debug 构建 / 单测 / lint | `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug` | ✅ BUILD SUCCESSFUL；45 套件 / **199** 用例，0 失败 |
| Release 构建 / 单测 / lint | `./gradlew :app:lintRelease :app:testReleaseUnitTest :app:assembleRelease` | ✅ BUILD SUCCESSFUL（R8 + 资源压缩 + 签名打包）；**199** 用例，0 失败 |
| AAB | `./gradlew :app:bundleRelease` | ✅ BUILD SUCCESSFUL |
| 许可 | `./gradlew :app:verifyDependencyLicenses` | ✅ 检查 150 个 release 运行时依赖，全部合规 |
| 签名 | `./gradlew :app:verifyReleaseSigning` | ✅ apksigner 退出码 0；证书 DN `CN=FlowPage Local Release, ...`（非 Debug） |
| 敏感诊断 + 备份 | `./gradlew :app:verifyNoSensitiveDiagnostics` | ✅ 通过 |
| release 无 fake | `./gradlew :app:verifyReleaseNoDebugArtifacts` | ✅ APK 无 fake/debug 类 |

负例（证明门禁会阻断，均已实测后恢复）：
- 注入 `GPL-3.0-only` 许可 → `verifyDependencyLicenses` FAILED（不允许许可）。
- 移除签名参数 → `verifyReleaseSigning` FAILED（缺正式签名材料，禁 debug 兜底）。
- 在诊断源码埋入 `password` 字段 → `verifyNoSensitiveDiagnostics` FAILED（敏感字段）。

### 5.1 签名产物冒烟（15.6，模拟器 Pixel_10 实测）

在 API 36 模拟器 `Pixel_10` 上对**签名 release APK** 执行冒烟（先卸载旧签名包避免签名不匹配）：

| 检查 | 实测结果 |
|---|---|
| 安装签名 APK | ✅ `Success`（旧包卸载后 `install -r` 成功） |
| 包身份 | ✅ `versionCode=1`、`versionName=1.0.0`、`minSdk=26`、`targetSdk=36` |
| 安装产物一致性 | ✅ 设备 `base.apk` 的 SHA-256 与本地签名产物**逐字节一致**（`6dcf7b30…`） |
| 离线冷启动 | ✅ `Status: ok`；主页语义文本「笺流 / 0 条 · 回收站 0 / 还没有收藏 / 收下第一条链接后，它会显示在这里。」渲染 |
| 导航入口 | ✅ 主页含「收藏 / 同步 / 设置」页签与「搜索 / 回收站 / 排序」入口（同步入口存在） |
| 分享入口（ACTION_SEND 冷启动预填 URL） | ✅ 渲染「收下分享的链接 / 确认后才会保存到本地库；取消不会写入任何内容。」，预填 `https://example.com/smoke-write`，含「收下 / 收下并分享 / 取消」 |
| 返回 | ✅ `adb shell input keyevent 4` 返回无崩溃 |
| 崩溃检查 | ✅ logcat 无 `FATAL EXCEPTION` / `ANR in com.dunodoge` |
| 诊断安全 | ✅ `verifyNoSensitiveDiagnostics` 通过 + 既有 `DiagnosticsCanaryTest` 覆盖（本地日志/诊断文件/日志 sink canary 零命中） |

冒烟证据：`app/build/smoke/release_share.png`（分享入口截图）、uiautomator 语义文本 dump（主页/分享页）。
本地 `androidTest` 仪器套件（写入 / Room 迁移 / 分享 / 返回 / 诊断）按 D21/D26 保留在基准设备本地执行，
本次签名产物冒烟聚焦“签名 + 启动 + 入口 + 无崩溃 + 产物一致”，未在该 release 产物上重跑整套仪器测试。

## 6. 产物与哈希

| 产物 | 路径 | 大小 | SHA-256 |
|---|---|---|---|
| 签名 APK | `app/build/outputs/apk/release/app-release.apk` | **14,641,000 B** | `931bd165a38eae9c7731cc8539153721e71eb62156cdec23ce9a9cadbe468425` |
| AAB | `app/build/outputs/bundle/release/app-release.aab` | **18,831,209 B** | `72601f32f70c3ac122078c67e5ddd01063c85c7559edbc0e4155e3e6aaedf8d6` |

> 哈希随每次构建/依赖变更而不同；发布时以当次 `sha256sum` 输出为准并登记到发布记录。
> **注**：以上为 §12.7 的权威产物；§5.1 早前冒烟使用的是**更早的构建**（APK `6dcf7b30…` / 1,688,520 B，
> AAB `c62b8d1d…` / 3,957,357 B），与本次 `931bd165…` 为**不同产物**，不可混作同一产物证据。

## 7. 依赖许可清单（15.2 / B-09）

- 许可 allowlist：**Apache-2.0 / BSD / MIT** 等宽松许可；未知或不在 allowlist 的许可一律阻断。
- 来源：Gradle License Report Plugin 3.1.6 从 `releaseRuntimeClasspath`（含传递依赖，无遗漏）生成
  `app/build/reports/dependency-license/{index.html,licenses.json}`。
- 本次 release 运行时依赖 **150** 个：Apache-2.0 系 149 个（`The Apache Software License, Version 2.0` /
  `The Apache License, Version 2.0` / `Apache-2.0`），BSD-3-Clause 1 个；无未知许可、无动态版本。
- 逐项依赖用途/版本/退出边界见 [dependency-baseline.md](dependency-baseline.md)；机器可读报告以当次
  `licenses.json` 为准，并由 `verifyDependencyLicenses` 强制校验 version catalog、依赖锁定、
  Gradle 校验元数据（`gradle/verification-metadata.xml`，`verify-metadata=true`）与许可报告的完整性。

## 8. 备份与设备迁移（15.4 / B-10）

- `AndroidManifest.xml`：`android:allowBackup="false"`、`android:fullBackupContent="false"`。
- **不承诺**设备迁移 / 云备份 / 备份恢复：应用未启用系统 Auto Backup，卸载或更换设备不会自动恢复
  本地收藏、快照与偏好，也不会自动恢复已加密的同步凭据（需重新连接）。凭据密文不进入任何备份范围。

## 9. 支持设备与服务边界

- 支持：Android 8.0（API 26）及以上的手机 / 平板；目标 API 36。
- 本地优先：无网络、无账号即可启动与使用本地收藏、浏览、编辑、回收站、清理缓存等核心能力。
- 远端同步：仅在用户于应用内配置 WebDAV 服务（HTTPS）后、且仅在前台手动触发时联网；无后台同步、无账号体系。
  网络安全配置对 release 强制 HTTPS，禁止明文。
- 诊断：仅本地四字段（结果 / 耗时 / 错误类别 / 请求数），无上传出口。

## 10. schema 与 fixtures 版本

- 本地数据库 Room schema：**v1**（`app/schemas/com.dunodoge.flowpage.core.database.FlowPageDatabase/1.json`，
  `exportSchema` 开启、显式 Migration、禁 destructive fallback）。
- golden fixtures：`fixtureVersion = 1`（`app/src/test/resources/fixtures/manifest.json`，内容为占位数据，
  不含真实账号/凭据/正文）。

## 11. 已知限制

- 目前基础装配中同步引擎以“未配置连接”状态运行（不发起真实网络请求）；**启用真实 WebDAV 同步时需补充
  `android.permission.INTERNET` 普通权限**（非运行时权限），网络安全配置已就绪并强制 HTTPS。
- 应用当前无应用图标（`MissingApplicationIcon` 为 lint 告警，不阻断）；图标规范在后续 UI 任务补齐。
- 图片/正文快照等阅读能力按既有能力规格执行；发布不含任何测试后门或调试服务。

## 12. 发布检查单

1. `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug` 通过（199 用例）。
2. `./gradlew :app:lintRelease :app:testReleaseUnitTest :app:assembleRelease` 通过。
3. `./gradlew verifyReleaseCompliance` 四项全绿（许可 / 签名 / 敏感诊断 / 无 fake）。
4. 签名由 Owner 正式密钥完成；`apksigner verify` 退出码 0 且证书非 Debug。
5. 在基准设备安装签名 APK 完成冒烟（离线启动 / 写入 / 迁移 / 分享入口 / 同步入口 / 返回 / 诊断安全）。
6. 记录当次产物 SHA-256、schema v1、fixtures v1 与已知限制。
7. 隐私说明（[privacy.md](privacy.md)）与发布检查经 **项目 Owner** 签字。

## 13. 签字

| 角色 | 责任 | 签字人 |
|---|---|---|
| 隐私说明与发布检查 | 隐私声明、发布放行 | 项目 Owner（B-09） |
| 签名密钥保管 | 正式 release 密钥拥有与保管 | 项目 Owner（B-03） |
---

## 14. §12.6 四组功能开关门控与回滚

四组能力（I 收笺 / L 管理 / R 阅读 / T 转移）由 `RELEASED_FEATURE_GROUPS` BuildConfig 字段单点控制
（`FeatureGroup` + `ReleaseFeatureGates`，`feature/shell/FeatureGroup.kt`）；`FeatureDependencies.production(releasedGroups=...)`
对**未释放组**把其依赖置 null → 走既有「依赖为 null 即入口隐藏、无占位」语义**隐藏入口**，release 无 fake/占位入口。
`AppContainer` 传入 `ReleaseFeatureGates.released`（来自 BuildConfig）。

| 项 | 说明 |
|---|---|
| 构建字段 | `buildConfigField("String","RELEASED_FEATURE_GROUPS","\"INTAKE,LIBRARY,READER,TRANSFER\"")`（debug/release 均列全部已验收组） |
| 未通过项保持 N | 未列入字段的组：其入口在此构建隐藏（依赖 null），无占位、无虚假入口 |
| 回滚 | **仅从 release 列表移除 token**（隐藏该组入口）；不删表、不清库、不删远端记录，保留新 schema(v1) 与用户数据 |
| 门禁 | `verifyReleaseFeatureGating`（纳入 `verifyReleaseCompliance`）：release 仅列已知组、debug ⊇ release、无 `fallbackToDestructiveMigration`、入口源码无占位/调试 token；`ReleaseFeatureGatingTest` 覆盖解析/过滤逻辑 |
| 无 fake/后门 | 测试替身仅编译进 sharedTest/test/androidTest，main 不引用；`verifyReleaseNoDebugArtifacts` 断言 release dex 无 fake 类 |

矩阵证据：**I18/L31/R27/T30** —— 四组 release 开关单点（`FeatureGroup` / `RELEASED_FEATURE_GROUPS`）+ 未释放组入口隐藏
（`FeatureDependencies` null 依赖、无占位）+ release 无 fake（`verifyReleaseNoDebugArtifacts`）+ 回滚保留数据
（无 destructive fallback，`verifyReleaseFeatureGating`）。本批实际放行四组（均列于 `RELEASED_FEATURE_GROUPS`，因各组核心验收为 C）；
若某组验收未过，从 release 列表移除即可隐藏其入口（N）。
> **LIBRARY 回滚口径**：主列表（笺流 Home 的只读书签流）由基础壳数据源 `libraryRepository` 承载，**不随 LIBRARY 组门控**
> （否则回滚后应用将无内容可显示）；LIBRARY 组仅门控“管理”面（keyset 分页 / 批量 / 文件夹 / 标签 / 详情写入）。
> 因此从 release 列表移除 `LIBRARY` 时：管理入口隐藏，主列表仍只读可用，schema(v1) 与本地/远端数据保留。
>
> **门禁硬化（§12.6 review）**：`RELEASED_FEATURE_GROUPS` 从 build.gradle 的花括号配平块内抓取**原始 CSV**，
> 逐 token trim+大写归一后与 known 集合(INTAKE/LIBRARY/READER/TRANSFER)比较，**未知 token 非空即 FAIL**并列出；
> `fallbackToDestructiveMigration` 与占位/调试 token 扫描先剥注释，扫描面覆盖四组入口源；大小写口径与 `FeatureGroup.fromToken` 一致。