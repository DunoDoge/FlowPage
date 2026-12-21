# 测试运行说明（Android 独立应用）

> 状态：草案（P0 契约地基，对应 [tasks.md 第 3.3 项](../../openspec/changes/android-app-foundation/tasks.md)）。
> 平台范围：仅 Android 独立应用（Kotlin / Jetpack Compose / Room / DataStore / OkHttp / Gradle / JUnit4）。
> 依赖来源：测试依赖版本见 [dependency-baseline.md](dependency-baseline.md) 第 2.2 节；本文只描述测试基座的组织与运行方式，不复制版本号。

本文对应设计 [design.md D21（分层测试）](../../openspec/changes/android-app-foundation/design.md) 与 [D26（质量门）](../../openspec/changes/android-app-foundation/design.md)，并落实 [design.md 5.1 分层测试清单](../../openspec/changes/android-app-foundation/design.md) 中「JVM 单元 / 本地设备集成 / UI 与系统」三层的脚手架约定。

## 1. 源集布局

| 源集 | 目录 | 用途 | 运行环境 |
|---|---|---|---|
| JVM 单元测试 | `app/src/test/java` | 纯 Kotlin 逻辑：reducer、URL 规范化、LWW/outbox、错误映射、Flow 断言 | 本机 JVM，无真实网络/文件 |
| 设备测试 | `app/src/androidTest/java` | Room/SQLite、迁移、文件与权限、Compose UI 语义、UI Automator 系统交互 | 真机或模拟器（instrumented） |
| 共享测试 fixture | `app/src/sharedTest/java` | 同时编译进 `test` 与 `androidTest` 的测试替身与 fixture（fake clock、fakes、golden 数据） | 两处共用 |

`app/build.gradle.kts` 在 `android { sourceSets { ... } }` 中把 `src/sharedTest/java` 挂到 `test` 与 `androidTest` 两个源集上，因此共享 fixture 无需重复声明即可被两侧引用。

> 约束：`sharedTest` 只允许平台中立的 Kotlin（不得引用任何 Android API），否则 JVM 单元测试编译会失败。需要 Android 环境的 fixture 请放到 `androidTest`。

`testInstrumentationRunner` 已固定为 `androidx.test.runner.AndroidJUnitRunner`（见 `app/build.gradle.kts` 的 `defaultConfig`）。本项目统一使用 JUnit4，不引入 JUnit5。

## 2. 运行命令

以下命令均在 `android/` 目录执行；Windows 用 `gradlew.bat`，类 Unix 用 `./gradlew`。

JVM 单元测试：

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:testReleaseUnitTest
```

设备测试（先编译、再在已连接的设备/模拟器上运行）：

```bash
./gradlew :app:assembleAndroidTest        # 只编译 androidTest，验证测试代码可构建
./gradlew :app:connectedDebugAndroidTest  # 在已连接设备上真实执行
```

标准 Debug 门禁（本地 pre-push 基线，对应 D26）：

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

涉及设备行为时在上述命令后追加 `:app:assembleAndroidTest`，并在基准设备执行 `:app:connectedDebugAndroidTest`。标准 Release 门禁另见 [design.md 第 6 节](../../openspec/changes/android-app-foundation/design.md)：`./gradlew :app:lintRelease :app:testReleaseUnitTest :app:assembleRelease`。

## 3. 测试分层与工具对应

与 [design.md 5.1](../../openspec/changes/android-app-foundation/design.md) 一致：

| 层级 | 工具 | 承担边界 |
|---|---|---|
| JVM 单元 | JUnit4 + kotlinx-coroutines-test + Turbine + fake clock | 纯逻辑与状态 reducer；确定性、无真实 IO；重复执行结果一致 |
| HTTP 契约 | OkHttp + MockWebServer | 精确断言方法、条件头、状态码与请求数；不把 mock 当真实服务兼容性 |
| 本地设备集成 | `androidTest` + 真实 Room/SQLite + MigrationTestHelper | 事务回滚、迁移、软删恢复、到期清理；不用 Robolectric 代替真实实现 |
| UI / 系统 | Compose UI Test + UI Automator | 语义与状态、系统分享/返回/权限；48dp 热区、读屏语义 |

设备与真机套件只在本地基准设备执行、不上 CI（[D26](../../openspec/changes/android-app-foundation/design.md)）。

## 4. 测试替身（fake）原则

依据 [design.md 5.1 末段](../../openspec/changes/android-app-foundation/design.md)：测试替身必须实现与生产**相同的接口**并验证后置条件。

- **接口一致**：fake 实现生产接口（如时间源 `Clock`），不新增平行类型，避免语义漂移；接口演进时同步更新 fake 与契约测试。
- **后置条件一致**：fake 成功后要满足与生产相同的可观察后置条件（状态变更、计数、持久化轨迹），不能只“返回一个值”。
- **失败不得被一律转为成功**：fake 绝不允许把所有失败路径都返回成功来让测试变绿。需要表达失败时要显式构造失败；UI 测试至少覆盖本地写失败、同步部分完成、认证失败三类失败路径。
- **不掩盖真实差异**：纯逻辑用 fake 提速；SQLite、Keystore、系统返回、真实条件写等必须走真实环境验证，不能用 fake 结论替代。

## 5. fake clock（测试时间源）

位置：`app/src/sharedTest/java/com/dunodoge/flowpage/testing/TestClock.kt`。

- `Clock`（`fun interface`）：可注入的时间源契约，暴露 `nowMillis(): Long`。生产组合根注入系统实现；测试注入假实现。
- `TestClock`：手动推进的 `Clock`，提供 `advanceBy(deltaMillis)` 与 `setTo(millis)`；时间不会自行前进，回退（负增量）会被拒绝，保证时间相关逻辑（重试退避、LWW 时间戳、到期清理、防抖）确定性可测。

用法示意（JVM 测试）：

```kotlin
val clock = TestClock(startMillis = 0L)
clock.advanceBy(1_000L)
// 断言依赖时间的逻辑在 nowMillis() == 1_000 时的行为
```

需要与协程虚拟时间协同时，`kotlinx-coroutines-test` 的 `TestCoroutineScheduler` 负责推进协程调度时间；`TestClock` 负责业务可见的墙钟时间，测试中两者按用例需要各自推进（避免把调度时间与业务时间混为一谈）。

## 6. 测试依赖不进入 release 运行时

- 所有测试库均以 `testImplementation` 或 `androidTestImplementation` 作用域声明；`ui-test-manifest`、`ui-tooling` 为 `debugImplementation`。它们都不会进入 release 运行时。
- 校验方式：`./gradlew :app:dependencies --configuration releaseRuntimeClasspath` 中不应出现 `junit`、`turbine`、`mockwebserver`、`androidx.test.*`、`androidx.compose.ui:ui-test-*`、`uiautomator`、`room-testing`；发布产物（`:app:assembleRelease`）中不含上述类。

## 7. 依赖锁与校验（新增/变更测试依赖时）

测试依赖已纳入依赖锁定（`app/gradle.lockfile`）与依赖校验元数据（`gradle/verification-metadata.xml`），见 [dependency-baseline.md](dependency-baseline.md) 第 4 节。新增或升级测试依赖时必须按 Gradle 正规方式更新，**禁止关闭校验绕过**：

```bash
# 重新解析并写回所有配置的锁文件
./gradlew --write-locks :app:dependencies

# 重新生成依赖校验元数据（SHA-256）
./gradlew --write-verification-metadata sha256 help
```

更新后须重跑标准 Debug 门禁（含 `:app:assembleAndroidTest`）确认锁与校验一致；如产生 `Did not resolve ... which is part of the dependency lock state` 之类报错，应补齐锁条目而非关闭 `dependencyLocking` 或校验。

## 8. 既有示例与后续补齐

- 示例 JVM 单元测试：`app/src/test/java/com/dunodoge/flowpage/SampleReducerFlowTest.kt`（JUnit4 + `runTest` + Turbine 验证 reducer 的确定性状态序列，并演示 `TestClock`）。
- 示例设备测试：`app/src/androidTest/java/com/dunodoge/flowpage/ExampleComposeUiTest.kt`（Compose UI Test 渲染并断言语义），仅用于验证设备测试栈可编译、可运行。
- `MigrationTestHelper`（`androidx.room:room-testing`）已接入，待 Room schema 导出与首个数据库版本落地后，于 `androidTest` 编写逐版本迁移测试（见 [design.md 5.1](../../openspec/changes/android-app-foundation/design.md) 的本地设备集成层）。
- `UI Automator` 已接入，待分享/返回/权限等系统交互页面就绪后补齐对应设备测试。