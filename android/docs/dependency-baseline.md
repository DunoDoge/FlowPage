# 依赖兼容基线（Android 独立应用）

> 状态：草案（P0 契约地基，对应 [tasks.md 第 3.2 项](../../openspec/changes/android-app-foundation/tasks.md)）。
> 平台范围：仅 Android 独立应用（Kotlin / Jetpack Compose / Room / DataStore / OkHttp / Gradle）。
> 取值来源：本机兼容性探针实测（真实 `./gradlew :app:assembleDebug` / `:app:lintDebug` 通过），不填假定值。B-01 已批准基线：compileSdk/targetSdk = 36、minSdk = 26、build-tools = 36.0.0；B-03：applicationId = com.dunodoge.flowpage。版本一经锁定，禁止动态版本（无 `+`、`latest.release`、`[x,)` 区间），变更须走契约变更流程并重新实测。

本文与 [change-boundaries.md](change-boundaries.md)、[development-workflow.md](development-workflow.md) 配套：记录依赖用途、版本、许可、包体/启动影响、退出边界，以及锁/校验/许可门禁材料的当前状态。

## 1. 实测工具链组合

| 项 | 版本 | 说明 |
|---|---|---|
| Gradle | 8.13 | 经 Gradle Wrapper 分发（`gradle-8.13-bin`）；兼容 AGP 8.13.x |
| Android Gradle Plugin (AGP) | 8.13.1 | 支持 compileSdk 36 |
| Kotlin | 2.2.20 | 含 Compose / Serialization 编译插件 |
| KSP | 2.2.20-2.0.4 | 前缀与 Kotlin 2.2.20 严格匹配 |
| 构建 JDK | 21.0.10（LTS） | Gradle `jvmToolchain(21)` + `compileOptions = VERSION_21` |
| compileSdk / targetSdk / minSdk | 36 / 36 / 26 | 来自 B-01 |
| build-tools | 36.0.0 | 来自 B-01 |

> 说明：本机初始 `JAVA_HOME` 指向一套 JDK 25（过新）。构建通过将 Gradle 构建 JDK 固定到可用的 JDK 21（本机为 Android Studio 自带 JBR 21.0.10）满足「构建 JDK 目标 = 21 LTS」，编译目标亦为 21。

## 2. 依赖清单（逐项）

> 「包体/启动影响」为定性评估，精确字节归因与冷启动/滚动计时在性能验收（tasks 14.2/14.3）中量化，此处不虚构数字。测试依赖不进入 release 运行时包体。

### 2.1 运行时（生产）

| 依赖 | 用途 | 版本 | 许可 | 包体/启动影响 | 退出边界 |
|---|---|---|---|---|---|
| Compose BOM | 统一 Compose 组件版本基线 | 2025.12.00 | Apache-2.0 | —（仅约束，无运行时代码） | 移除则各 Compose 库须单独钉版本 |
| compose ui / foundation / material3 | 声明式 UI、布局与基础控件 | ui/foundation 1.10.0；material3 1.4.0 | Apache-2.0 | 中-高：APK 与首帧渲染主要成本 | 若需极简可退自绘轻量控件，成本高、不推荐 |
| compose ui-tooling (debug) | 预览与调试工具（仅 debug） | 1.10.0（BOM） | Apache-2.0 | 无（debug 专用，不进 release） | 移除无 release 影响 |
| navigation-compose | 一级目的地导航与返回栈 | 2.9.6 | Apache-2.0 | 低-中：少量类加载 | 可退手写导航状态机（成本高） |
| lifecycle-runtime-ktx | 生命周期与协程作用域 | 2.9.4 | Apache-2.0 | 低 | 难以移除（框架基础） |
| lifecycle-viewmodel-compose | Compose 中获取 ViewModel | 2.9.4 | Apache-2.0 | 低 | 需 ViewModel 方案时保留 |
| lifecycle-runtime-compose | Compose 感知生命周期（collectAsStateWithLifecycle） | 2.9.4 | Apache-2.0 | 低 | 可改手写 Flow 收集（增加样板） |
| activity-compose | Compose 承载 Activity | 1.11.0 | Apache-2.0 | 低-中 | 框架基础，难以移除 |
| androidx-core-ktx | 核心 Kotlin 扩展 | 1.17.0 | Apache-2.0 | 低 | 框架基础 |
| room-runtime / room-ktx | 本地关系数据库（唯一事实源） | 2.8.2 | Apache-2.0 | 中：SQLite 运行时 | 设计否决裸 SQLite/SQLDelight；退出成本高 |
| room-compiler（KSP） | 编译期 Room 代码生成 | 2.8.2 | Apache-2.0 | 无（编译期，不进 APK） | 随 Room 移除 |
| paging-runtime / paging-compose | 大列表分页加载 | 3.4.2 | Apache-2.0 | 低-中 | 可退手写分页（成本中） |
| datastore-preferences | 本机类型化偏好（唯一本机偏好存储，待 B-02 确认） | 1.1.7 | Apache-2.0 | 低 | 若 B-02 改 Room 设置表则可移除 |
| kotlinx-serialization-json | 版本化远端记录 JSON 序列化 | 1.9.0（应用）；编译插件内部 1.6.3 | Apache-2.0 | 低 | 可退手写解析（否决）；契约依赖 |
| okhttp | HTTP / WebDAV 传输基座 | 4.12.0 | Apache-2.0 | 中：网络栈，按需初始化 | 设计否决 HttpURLConnection；退出成本中 |

> 注：`kotlinx-serialization-json` 在应用运行时类路径解析为 **1.9.0**；依赖锁中出现的 `1.6.3` 仅为 Kotlin Serialization 编译器插件自身 classpath，不属于应用依赖。

### 2.2 测试（不进入 release）

| 依赖 | 用途 | 版本 | 许可 | 影响 | 退出边界 |
|---|---|---|---|---|---|
| junit | JVM 单元测试框架 | 4.13.2 | EPL-1.0 | 无（test） | 可评估迁 JUnit5（本期不做） |
| kotlinx-coroutines-test | 协程与调度测试 | 1.10.2 | Apache-2.0 | 无（test/androidTest） | 随测试体系 |
| turbine | Flow 断言测试 | 1.2.1 | Apache-2.0 | 无（test） | 可改手工收集（增加样板） |
| okhttp mockwebserver | HTTP/WebDAV 请求精确断言 | 4.12.0 | Apache-2.0 | 无（test） | 随 OkHttp |
| androidx.test:core / runner / rules | Android 测试基础与 JUnit 规则 | 1.6.1 / 1.6.2 / 1.6.1 | Apache-2.0 | 无（androidTest） | 随测试体系 |
| androidx.test.ext:junit | AndroidX JUnit4 扩展 | 1.2.1 | Apache-2.0 | 无（androidTest） | 随测试体系 |
| compose ui-test-junit4 / ui-test-manifest | Compose 语义与 UI 测试 | ui-test 1.10.0（BOM） | Apache-2.0 | 无（androidTest/debug） | 随 Compose |
| androidx.test.uiautomator | 系统级交互（分享/返回/权限）UI 测试 | 2.3.0 | Apache-2.0 | 无（androidTest） | 随测试体系 |
| room-testing | MigrationTestHelper 迁移测试 | 2.8.2 | Apache-2.0 | 无（androidTest） | 随 Room |

### 2.3 构建期工具（不进入应用包）

| 工具 | 用途 | 版本 | 许可 | 退出边界 |
|---|---|---|---|---|
| AGP | Android 构建插件 | 8.13.1 | Apache-2.0 | 随构建基线 |
| Kotlin Gradle Plugin / Compose / Serialization 插件 | 编译与代码生成 | 2.2.20 | Apache-2.0 | 随 Kotlin |
| KSP Gradle Plugin | Room 注解处理 | 2.2.20-2.0.4 | Apache-2.0 | 随 Kotlin/Room |
| Gradle License Report Plugin | 生成 release 依赖许可报告 | 3.1.6 | Apache-2.0 | 可移除（仅门禁材料） |

## 3. 版本对齐说明与关键决策

- **Compose 采用 BOM 对齐到 2025.12.00**：该 BOM 把 compose ui/foundation 归一到 1.10.0、material3 到 1.4.0。先前实测发现使用较低 BOM 时，debug 因 Compose 原子组的「Overscroll 回归防护」约束被提升到 1.10.0，而 release 停留在 1.9.2，造成 debug/release 版本漂移；改用 2025.12.00 后所有配置统一为 1.10.0，已通过锁文件核验。
- **KSP 与 Kotlin 严格匹配**：`2.2.20-2.0.4` 前缀对应 Kotlin 2.2.20，禁止跨版本混用。
- **kotlin-stdlib-common 处理**：该模块无 JVM 产物，若被 Gradle 依赖锁定误记入图，会导致 `Did not resolve ... which is part of the dependency lock state`。已在 `app/build.gradle.kts` 用 `modules { module("org.jetbrains.kotlin:kotlin-stdlib-common") { replacedBy("org.jetbrains.kotlin:kotlin-stdlib") } }` 声明替代关系将其移出解析图与锁。
- **无动态版本**：全部依赖为固定版本，锁文件与校验元数据均已生成（见第 4 节）。

## 4. 发布门禁材料当前状态

| 材料 | 状态 | 说明 |
|---|---|---|
| Gradle 依赖锁定（dependency locking） | ✅ 已启用 | `app/build.gradle.kts` 配置 `dependencyLocking { lockAllConfigurations() }`；生成 `app/gradle.lockfile` 与 `settings-gradle.lockfile`，覆盖 debug/release/单测/androidTest 及 KSP 等配置。纯 `assembleDebug`/`lintDebug` 在锁定状态下通过。 |
| 依赖校验元数据（dependency verification） | ✅ 已生成并生效 | `gradle/verification-metadata.xml`（SHA-256），构建时校验制品完整性；`clean` 从零构建在锁 + 校验下通过。 |
| 许可报告插件 | ✅ 最小可用 | 应用 Gradle License Report Plugin 3.1.6；`./gradlew :app:generateLicenseReport` 产出 `app/build/reports/dependency-license/index.html`（含依赖与许可清单）。 |
| 许可 allowlist 与自动阻断 | ✅ 已落地（15.2） | Gradle License Report 从 `releaseRuntimeClasspath` 生成 HTML+JSON（`licenses.json`）；`verifyDependencyLicenses` 强制 allowlist（Apache-2.0 / BSD / MIT），并校验 version catalog（无动态版本）、依赖锁定、`gradle/verification-metadata.xml`（`verify-metadata=true`）与许可报告完整性；未知/不允许许可或缺报告即阻断。实测 150 个 release 运行时依赖全部合规，GPL 负例被阻断。 |

> FAQ：许可报告插件依赖读取 POM 元数据；已将其解析纳入校验元数据生成，故 `generateLicenseReport` 在依赖校验下可通过。

## 5. 对 lint 版本更新提示的采纳决策

`lintDebug` 当前 **0 error / 14 warning**（均为告警，不阻断；`lintDebug` 通过）。告警类型：`NewerVersionAvailable` × 7、`GradleDependency` × 5、`AndroidGradlePluginVersion` × 1、`MissingApplicationIcon` × 1。

对 lint 建议的若干更新版本，**本期不采纳**，理由：平台以「实测可用组合优先」，未经兼容性重测的版本升级会引入不可控风险，且 #3 目标是冻结可复现基线而非追新。

| lint 建议更新 | 当前锁定 | 决策与理由 |
|---|---|---|
| Gradle 8.14.9 | 8.13 | 不采纳。8.13 与 AGP 8.13.x/Kotlin 2.2.20 已实测通过；升级 Gradle 需重跑全量门禁与设备验证，留待后续评估。 |
| androidx.core:core-ktx 1.18.0 | 1.17.0 | 不采纳。仅补丁级更新，风险低但无收益；保持实测组合。 |
| Kotlin 2.5.0（含 Compose/Serialization 插件） | 2.2.20 | 不采纳。Kotlin 大版本升级连带 KSP/Compose 编译器需整体重测，超出本期基线冻结范围。 |
| MissingApplicationIcon | 未设置图标 | 接受为告警。骨架阶段无应用图标不影响构建与安装；应用图标规范与资源在后续 UI/发布任务补齐。 |

> 后续任何采纳更新都必须同步重生成锁文件与校验元数据、重跑 `assembleDebug`/`lintDebug`（及设备门禁），并走契约变更流程。

## 6. 文档自检

本文在合入前完成两项自检并记录结果（由成员B 主持复核）：

- **全量 Markdown 内链检查**：遍历仓库内全部 Markdown 的相对链接，逐一验证目标文件存在，不遗留死链或指向未创建文件的链接。
- **禁用词 grep**：对文档正文与示例执行平台术语扫描，确保仅描述 Android 独立应用，不出现其它移动平台的框架、构建工具、包格式或运行时组件名称。

## 7. 待确认项

- B-02：本机偏好事实存储边界（DataStore 与 Room 唯一权威）——影响 `datastore-preferences` 是否长期保留。
- B-05：golden fixtures 正式版本（含序列化字段类型）——决定 `kotlinx-serialization` 版本演进基线。
- B-09（已确认）：许可 allowlist = Apache-2.0 / BSD / MIT 等宽松许可；隐私说明与发布检查签字人 = 项目 Owner。已落地为 `verifyDependencyLicenses`。
- 其余 B-01～B-11 见 [tasks.md 第 1 组](../../openspec/changes/android-app-foundation/tasks.md)。