# 业务依赖兼容性审查（collection 3.7 / 设计 B-08）

> 状态：**B-08 已获 Owner 批准（2026-12-21）——三库全部准入**；ICU4J 的 `Unicode-3.0` 已按 B-09 显式纳入 `verifyDependencyLicenses` allowlist（见 §7）。
> 平台范围：仅 Android 独立应用（Kotlin / Jetpack Compose / Room / DataStore / OkHttp / Gradle）。
> 本文在 [dependency-baseline.md](dependency-baseline.md)（既有依赖基线）基础上，为新增运行时候选依赖 **ICU4J / Jsoup / Coil** 提供实测证据与准入门槛材料：真实固定版本、许可、包体增量、启动影响与退出边界。所有数字来自本机真实构建（JDK 21 / AGP 8.13.1 / Kotlin 2.2.20 / compileSdk 36 / minSdk 26），非假定值。
> 配套阅读：[change-boundaries.md](change-boundaries.md)、[development-workflow.md](development-workflow.md)、[release.md](release.md)。

## 0. 结论速览

| 依赖 | 选定版本 | 许可 | allowlist | 运行时作用 | 包体（主制品，未压缩） |
|---|---|---|---|---|---|
| `com.ibm.icu:icu4j` | **79.1** | **Unicode-3.0** | ❌ 不在 Apache/BSD/MIT 内 | 5.2 中文标题拼音排序键（仅写时计算） | ≈ 14.55 MB（绝对主导） |
| `org.jsoup:jsoup` | **1.24.1** | MIT | ✅ | 9.x 浏览器书签 HTML 导入解析 | ≈ 0.57 MB |
| `io.coil-kt.coil3:coil-compose` | **3.3.0** | Apache-2.0 | ✅ | 8.x 阅读图片加载 | ≈ 0.60 MB（四个 AAR 合计） |

- **关键发现**：ICU4J 采用 **Unicode-3.0** 许可，超出当前 `verifyDependencyLicenses` 的 allowlist（仅 Apache-2.0 / BSD / MIT），**当前许可门禁因此按设计失败**。按红线要求，本次**不修改 allowlist、不绕过门禁**；扩展 allowlist 须作为 B-08/B-09 的**受批准决策**，由项目 Owner 显式签字后实施。
- **包体代价**：三库合计使 **debug APK +13.00 MB（+89.67%）**、**release APK +11.38 MB（+628%）**，其中 **ICU4J 贡献约 88%**。这是 ICU4J 决策的核心成本。
- **启动影响**：三库当前均**未接入业务代码**，冷启动路径不加载其类，影响近似为零；定性评估见第 5 节（冷启动**未实测**，原因已说明）。

## 1. 选定版本与选择理由

版本一律固定（`gradle/libs.versions.toml`，无 `+` / `latest` / 区间），由 `implementation` 进入 debug/release 运行时类路径，尚未被任何业务代码引用（探针目的）。

### 1.1 ICU4J — `com.ibm.icu:icu4j:79.1`
- **用途**：为 5.2「中文标题拼音排序键」提供 Unicode 级排序/转写能力（Any-Latin → Latin-ASCII），仅在写入时计算排序键，不进入交互热路径。
- **版本**：`79.1`（Maven Central 当前稳定线的最新正式版；纯 Java、无 Android 专属传递依赖，JDK 8+ 即可，`minSdk 26` / JDK 21 工具链兼容）。
- **许可**：`Unicode-3.0`（Unicode License v3，宽松、OSI 认可、与 GPL 兼容并要求保留版权与许可声明）。
- **传递依赖**：无（单体 jar）。

### 1.2 Jsoup — `org.jsoup:jsoup:1.24.1`
- **用途**：9.x「浏览器书签 HTML 导入」的 DOM 解析。
- **版本**：`1.24.1`（当前稳定最新正式版；纯 Java、无 Android 专属传递依赖，兼容 `minSdk 26`）。
- **许可**：MIT（宽松，列入 allowlist）。
- **传递依赖**：无（单体 jar）。

### 1.3 Coil — `io.coil-kt.coil3:coil-compose:3.3.0`（选 Coil3）
- **用途**：8.x 阅读页图片加载（Compose 声明式图片组件）。
- **选型**：采用 **Coil3**（`io.coil-kt.coil3`，Kotlin Multiplatform 主线），而非旧版 Coil 2（`io.coil-kt:coil-compose:2.x`）。理由：Coil3 为当前维护主线、与 Kotlin 2.x / Compose 现代栈一致；本项目后续仅在 Android 目标消费其 Android 变体。
- **版本 `3.3.0` 的硬约束（关键）**：Coil3 各版本对 Kotlin stdlib 的要求如下，编译器（Kotlin 2.2.20）无法读取**更新元数据版本**的库，故必须下选中兼容版本：

  | Coil3 版本 | 依赖 kotlin-stdlib | 与本工程 Kotlin 2.2.20 兼容 |
  |---|---|---|
  | 3.7.0 | 2.5.0 | ❌ 元数据过新，不可用 |
  | 3.6.0 | 2.4.10 | ❌ |
  | 3.5.0 | 2.4.0 | ❌ |
  | 3.4.0 | 2.3.10 | ❌ |
  | **3.3.0** | **2.2.0** | ✅ **选此**（≤ 2.2.20） |
  | 3.2.0 | 2.1.20 | ✅（更旧，无收益） |

  因此 **Coil3 3.3.0** 是与本工程 Kotlin 2.2.20 兼容的最新稳定版。`coil-compose-core:3.3.0` 声明对 JetBrains Compose `foundation:1.8.2` 的依赖，低于本项目 Compose BOM `2025.12.00`（foundation 1.10.0），Gradle 取高版本，**无冲突**。
- **许可**：Apache-2.0（列入 allowlist）。
- **传递依赖**：`coil` / `coil-core` / `coil-compose-core` 及其 `-android` 变体；传递的 okio/coroutines 为既有或兼容版本。
- **升级窗口**：当 Kotlin 升级到 ≥ 2.3 后可评估升级到 Coil3 3.4+；升级 3.7.x 需 Kotlin stdlib ≥ 2.5.0。

## 2. 包体增量实测

基线取自**同一份代码、未加入新依赖**的产物（经 `git stash` 临时回退依赖声明后重建确认：release 基线与既有产物字节完全一致，证明代码无漂移，基线公平）。

| 构建类型 | 基线字节 | 加入三库后字节 | 增量字节 | 增量（MB） | 增幅 |
|---|---:|---:|---:|---:|---:|
| debug `app-debug.apk` | 15,201,028 | 28,832,516 | 13,631,488 | **+13.00 MB** | +89.67% |
| release `app-release.apk` | 1,900,352 | 13,835,684 | 11,935,332 | **+11.38 MB** | +628.06% |

- debug 不混淆、不裁剪，最接近「全量制品」；release 经 R8 混淆 + 资源裁剪，仍保留约 11.38 MB 增量，说明增量主要来自**难以裁剪的数据型代码（ICU4J）**，而非可被 R8 移除的普通类。
- **逐库归因（主制品未压缩体积，作归因基准）**：
  - ICU4J `icu4j-79.1.jar` = 15,257,985 B（≈ 14.55 MB）；
  - Jsoup `jsoup-1.24.1.jar` = 594,871 B（≈ 0.57 MB）；
  - Coil3 `coil-compose-android` 13,529 B + `coil-core-android` 471,284 B + `coil-android` 8,762 B + `coil-compose-core-android` 134,177 B = 627,752 B（≈ 0.60 MB）。
  - 结论：**ICU4J 约占合计制品的 88%**，是包体增量的绝对主导；Jsoup、Coil 均为亚 MB 级。实测 debug 增量 13.00 MB 与 ICU4J 单库体量高度吻合。

## 3. 启动影响

- **实测状态**：**冷启动未实测**。原因：本机当前无已连接设备，前台启动 `Pixel_Tablet` 模拟器需长时间驻留且会阻塞本执行环境；按任务约定「若设备/时间不允许，给出定性评估并明确标注未实测」，此处不做数字虚报。
- **定性评估（按库加载时机）**：
  - **三库均未接入业务代码**，App 冷启动入口与其类无引用关系，类加载器不会在启动路径触达它们，**当前冷启动开销≈0**。
  - 接入后：**Jsoup** 仅在导入动作时实例化解析器，启动无关；**Coil3** 的 `SingletonImageLoader` 在首次请求图片时才初始化（首帧无可视图片即不触发），启动不加载；**ICU4J** 的拼音排序键在写入路径首次使用时才构建 `Collator`/`Transliterator` 并加载 ICU 数据（典型为几十毫秒级、落在写时而非启动时）。
  - 因此即便全部接入，**冷启动（TotalTime）预计无显著增加**；唯一需在接入后回归观测的是 ICU4J 首次使用的瞬时开销，应以「首次保存含中文标题书签」路径单独测，不作为启动门禁指标。

## 4. 许可审查与 allowlist 结论

- 许可证由 `generateLicenseReport`（`releaseRuntimeClasspath`，含传递依赖）产出 `licenses.json`，`verifyDependencyLicenses` 依据 allowlist 自动核验。
- 本次报告共核验 **185** 个 release 运行时依赖：

  | 依赖 | 报告许可 | allowlist 判定 |
  |---|---|---|
  | `io.coil-kt.coil3:*:3.3.0` | The Apache License, Version 2.0 | ✅ 通过 |
  | `org.jsoup:jsoup:1.24.1` | The MIT License | ✅ 通过 |
  | `com.ibm.icu:icu4j:79.1` | **Unicode-3.0** | ❌ **不通过** |

- `verifyDependencyLicenses` 实测输出：`checked 185 release runtime dependencies against the allow-list (Apache-2.0 / BSD / MIT).` → **BUILD FAILED**，唯一问题为：
  `Dependency 'com.ibm.icu:icu4j:79.1' has unknown or disallowed license: Unicode-3.0`。
- **判定与建议**：Unicode-3.0 属宽松许可（允许商用/修改/再分发，需保留声明），业界常见，但**不在当前 allowlist**。按红线，本次**不改 allowlist、不绕过**；是否准入由项目 Owner 作为 **B-08**（依赖准入）与 **B-09**（许可策略）的**受批准决策**处理：若批准，则由 Owner 主导**显式扩展** `verifyDependencyLicenses` 的 allowlist 以匹配 `Unicode`（并保留其版权/许可声明），此为**经批准的决策变更**，不是静默修改。

## 5. 逐库汇总表

| 依赖 | 用途 | 版本 | 许可 | 包体增量 | 启动影响 | 退出边界 | allowlist 结论 |
|---|---|---|---|---|---|---|---|
| ICU4J | 5.2 中文标题拼音排序键（写时） | 79.1 | Unicode-3.0 | debug/release 增量的 ≈88%（单库 jar ≈14.55 MB） | 未接入≈0；接入后首次写时构建排序器，启动不受影响 | 移除需替代拼音/排序方案（`java.text.Collator` 能力有限或换轻量拼音库，需另审），退出成本高 | ❌ 超出现有 allowlist，需 Owner 批准 |
| Jsoup | 9.x 书签 HTML 导入解析 | 1.24.1 | MIT | 亚 MB（jar ≈0.57 MB） | 无（仅导入时加载） | 可退手写解析（脆弱、成本中高），作用域局限于导入，退出成本中 | ✅ 通过 |
| Coil3 | 8.x 阅读图片加载 | 3.3.0 | Apache-2.0 | 亚 MB（AAR 合计 ≈0.60 MB） | 无（首图请求时才初始化加载器） | 可换其他图片加载或手写，退出成本中；升级受 Kotlin 版本约束（≥2.3 才可上 3.4+） | ✅ 通过 |

## 6. 推荐依赖清单

| 依赖 | 建议 | 理由 |
|---|---|---|
| `org.jsoup:jsoup:1.24.1` | **推荐准入** | MIT、亚 MB、纯 Java、作用域清晰、风险低 |
| `io.coil-kt.coil3:coil-compose:3.3.0` | **推荐准入（钉版本）** | Apache-2.0、亚 MB；3.3.0 为 Kotlin 2.2.20 下最新可兼容稳定版，升级需随 Kotlin 升级重评 |
| `com.ibm.icu:icu4j:79.1` | **有条件准入** | 功能最契合 5.2 需求，但 (1) Unicode-3.0 需 Owner 批准并扩展 allowlist；(2) 约 11–13 MB 包体增量，须结合体积预算决策；如体积不可接受，可在 B-08 中改议替代方案（不得采用未评审的替代库） |

## 7. B-08 签核清单

> **Owner 决策（2026-12-21）**：批准**全部准入**——ICU4J 79.1 / Jsoup 1.24.1 / Coil3 3.3.0；授权将 `Unicode-3.0` 显式纳入 `verifyDependencyLicenses` allowlist（B-09，保留版权/许可声明）；接受 release +11.38 MB / debug +13.00 MB 增量。据此下列各项勾选，`verifyDependencyLicenses` 复跑已 **PASS**（185 依赖全合规）。

- [x] **许可例外**：批准 ICU4J 的 `Unicode-3.0` 许可，并在 `verifyDependencyLicenses` 的 allowlist 中显式加入 `Unicode` 许可族（B-09 决策，`app/build.gradle.kts` 定向匹配，保留其声明）。
- [x] **版本确认**：ICU4J `79.1`、Jsoup `1.24.1`、Coil3 `3.3.0` 三项固定版本获批（禁止动态版本/区间）。
- [x] **包体预算**：接受三库合计 release +11.38 MB / debug +13.00 MB 的增量（Owner 于 B-08 接受）。
- [x] **Coil 版本约束**：钉死 `3.3.0`，Kotlin 升级到 ≥2.3 后再评估 3.4+。
- [x] **范围约束**：三库在对应能力（5.2 / 8.x / 9.x）实现前保持「仅探针、不接业务」，测试依赖不进入 release 运行时。
- [x] **门禁材料**：`app/gradle.lockfile` 与 `gradle/verification-metadata.xml` 已纳入三库并复核（依赖校验保持开启，未降级）。
- [x] **门禁状态**：allowlist 扩展后 `verifyDependencyLicenses` 已 **PASS**（2026-12-21 复跑）。

## 8. 门禁实测记录（本机真实执行）

| 命令 | 结果 |
|---|---|
| `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` | **BUILD SUCCESSFUL**；单测 **244 个 / 0 失败 / 0 错误 / 0 跳过**（53 个套件文件）；lint **0 error / 19 warning**（其中 1 条为新依赖「coil 3.3.0 有更新版 3.7.0」提示，系有意不升级所致，其余为既有版本/工具类建议，均不阻断） |
| `./gradlew :app:assembleDebug --write-locks` | **BUILD SUCCESSFUL**（锁已持久化） |
| `./gradlew --write-verification-metadata sha256 :app:assembleDebug` | **BUILD SUCCESSFUL**（校验元数据已补齐，`verify-metadata=true` 保持开启） |
| `./gradlew :app:generateLicenseReport` | **BUILD SUCCESSFUL**（产出 `licenses.json` / `index.html`，185 个运行时依赖） |
| `./gradlew verifyDependencyLicenses` | **BUILD FAILED**（按设计）：唯一问题 `icu4j:79.1 → Unicode-3.0` 不在 allowlist，待 Owner 批准 |
| `./gradlew :app:assembleRelease` | **BUILD SUCCESSFUL**（用于 release 包体测量） |

## 9. 文档自检

- **全量 Markdown 内链检查**：本文所有相对链接（[dependency-baseline.md](dependency-baseline.md)、[change-boundaries.md](change-boundaries.md)、[development-workflow.md](development-workflow.md)、[release.md](release.md)）均指向 `android/docs/` 下真实存在的文件。
- **禁用词 grep**：本文正文与表格仅使用 Android 独立应用术语，不含其它移动平台的框架、构建工具、包格式或运行时组件名称。