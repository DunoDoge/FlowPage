# 构建、运行与门禁（Android 独立应用）

> 状态：草案（P0 契约地基，对应 [tasks.md 第 3.4 项](../../openspec/changes/android-app-foundation/tasks.md)）。
> 平台范围：仅 Android 独立应用（Kotlin / Jetpack Compose / Room / DataStore / OkHttp / Gradle）。
> 版本与依赖基线见 [dependency-baseline.md](dependency-baseline.md)；协作与分支见 [development-workflow.md](development-workflow.md)。

## 1. 环境前置

| 项 | 要求 |
|---|---|
| JDK | 21 LTS（构建与编译目标均为 21） |
| Android SDK | 已安装 `platforms;android-36` 与 `build-tools;36.0.0` |
| 环境变量 | `ANDROID_HOME`（或 `ANDROID_SDK_ROOT`）指向 SDK；`JAVA_HOME` 指向 JDK 21 |
| 设备/模拟器 | 真机或 AVD（本机有 `Pixel_10`、`Pixel_Tablet`） |

> 若本机 `JAVA_HOME` 指向过新的 JDK，可将其指向一座可用的 JDK 21；或在 Gradle 构建时把构建 JDK 固定到 JDK 21（工程已配置 `kotlin { jvmToolchain(21) }` 与 `compileOptions = VERSION_21`）。
> `local.properties`、keystore 与签名材料不入库（见 `.gitignore`），不要把本机路径或秘密提交。

## 2. 常用构建命令（在 `android/` 目录执行）

Windows 用 `gradlew.bat` 或 `./gradlew`（Git Bash）。下列命令均在工程根 `android/` 下执行。

```bash
# 一次拉齐依赖（首次或依赖变化后）
./gradlew help

# 构建 debug 产物（APK 输出：app/build/outputs/apk/debug/app-debug.apk）
./gradlew :app:assembleDebug

# JVM 单元测试
./gradlew :app:testDebugUnitTest

# 静态检查（lint）
./gradlew :app:lintDebug
```

**通用 Debug 门禁**（每个 PR / 每日集成的必过门禁）：

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

## 3. 安装与冷启动

```bash
# 方式一：Gradle 安装到已连接设备/模拟器
./gradlew :app:installDebug

# 方式二：手动安装已构建的 APK
adb install -r app/build/outputs/apk/debug/app-debug.apk

# 冷启动到本地界面
adb shell am start -n com.dunodoge.flowpage/.app.MainActivity
```

底座空壳的验收点：无网络、无账号即可启动到本地界面（本地空态），无强制登录、无无限加载、无启动集中权限申请、无后台同步配置。

## 4. 设备 / 仪器测试

```bash
# 构建仪器测试 APK
./gradlew :app:assembleDebugAndroidTest

# 在已连接设备/模拟器运行仪器测试（Compose UI Test / UI Automator 等）
./gradlew :app:connectedDebugAndroidTest
```

模拟器管理（Android SDK `emulator` 工具）：

```bash
emulator -list-avds                 # 列出已创建的 AVD
emulator -avd Pixel_10 &            # 启动 Pixel_10（后台）
adb wait-for-device                 # 等待设备就绪
adb devices                         # 确认设备已连接
```

> 设备/真机套件保留在本地基准设备执行，不上云 CI（见 [development-workflow.md](development-workflow.md) 质量门）。

## 5. Release 门禁（发布前）

```bash
./gradlew :app:lintRelease :app:testReleaseUnitTest :app:assembleRelease
# 需要 AAB 时：
./gradlew :app:bundleRelease
```

正式签名、许可 allowlist 与发布阈值已在 tasks 15.2/15.3 落地：签名门禁 `verifyReleaseSigning`、许可门禁 `verifyDependencyLicenses`（allowlist Apache-2.0 / BSD / MIT）；聚合门禁 `verifyReleaseCompliance`。详见 [release.md](release.md) 与 [dependency-baseline.md](dependency-baseline.md) 第 4 节。

## 6. 依赖锁定 / 校验 / 许可

```bash
# 仅在“有意变更依赖”时重写锁文件，并连同代码评审提交
./gradlew :app:dependencies --write-locks      # 或按需用真实构建任务生成锁
./gradlew --write-verification-metadata sha256 :app:assembleDebug :app:lintDebug

# 生成 release 依赖许可报告（输出：app/build/reports/dependency-license/index.html）
./gradlew :app:generateLicenseReport
```

> 锁文件 `app/gradle.lockfile`、`settings-gradle.lockfile` 与 `gradle/verification-metadata.xml` 必须与依赖变更同批更新并提交；日常构建无需带 `--write-locks`，否则会意外改动锁状态。许可 allowlist 与自动阻断已由 `verifyDependencyLicenses` 落地（见 [release.md](release.md)）。

## 7. 常见问题

- **构建报 JDK 版本不支持**：确认 `JAVA_HOME`/构建 JDK 为 21；不要用过高版本的 JDK 直接运行 Gradle 分发之外的工具。
- **找不到 SDK**：设置 `ANDROID_HOME` 指向含 `platforms;android-36` 与 `build-tools;36.0.0` 的 SDK 目录。
- **依赖校验失败**：确认未在无评审情况下改动依赖；如确属可信制品，按 Gradle 提示更新 `gradle/verification-metadata.xml` 并走契约变更流程。

## 8. 文档自检

本文在合入前完成两项自检并记录结果（由成员B 主持复核）：

- **全量 Markdown 内链检查**：遍历仓库内全部 Markdown 的相对链接，逐一验证目标文件存在，不遗留死链。
- **禁用词 grep**：对文档正文与示例执行平台术语扫描，确保仅描述 Android 独立应用，不出现其它移动平台的框架、构建工具、包格式或运行时组件名称。