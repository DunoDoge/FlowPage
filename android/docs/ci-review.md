# CI 门禁与 Agent 审查（Android 独立应用）

> 状态：W8 发布合规（tasks.md §15.7 / 设计 D26）交付物。适用平台：仅 Android 独立应用
> （Kotlin / Jetpack Compose / Room / DataStore / OkHttp / Gradle / JUnit4）。
> 配套：[release.md](release.md)、[build.md](build.md)、`android/scripts/`、`android/ci/`。

本文件规定“本地 pre-push 门禁 → 远端 CI（仅 `android/` 的 JVM 单测 + lint + 依赖许可）→ PR Agent 审查 →
人工关键路径签字”的多段质量门。门禁只作用于 `android/` 工程；设备/真机套件保留在本地基准设备执行、不上云。

## 1. 三段式质量门

| 阶段 | 范围 | 触发 | 门禁内容 |
|---|---|---|---|
| 本地 pre-push | 开发者机器 | 每次 push 前（git hook） | Debug 构建 + JVM 单测 + lint + 许可 + 敏感诊断 |
| 远端 CI | 仅 `android/` | PR / 主分支 push（路径过滤 `android/**`） | JVM 单测 + lint + 许可 + 敏感诊断（**不含**设备/签名） |
| PR Agent 审查 | 变更集 | 每个 PR | 安全 / 规则 / 契约漂移 / 测试造假 一级筛查 |
| 人工签字 | 关键路径 | 发布/合入前 | 发布放行、隐私、签名、迁移由人签核 |

**关键约束**：任一 PR 未经 CI/Agent 审查与人工签核**不可合入**。Agent 审查通过**不替代**人工签字。

## 2. 本地 pre-push 门禁

- 脚本：`android/scripts/pre-push-gate.sh`
- 安装：`android/scripts/install-git-hooks.sh`（写入本仓 `.git/hooks/pre-push`）
- 命令（等价）：

```bash
cd android
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug \
          :app:verifyDependencyLicenses :app:verifyNoSensitiveDiagnostics
```

- 设备/仪器套件（`connectedDebugAndroidTest` 等）**不在** pre-push 运行，留在本地基准设备按需执行。

## 3. 远端 CI（仅 android/）

- 配置模板：`android/ci/github-actions-android.yml`（安装到仓库根 `.github/workflows/` 生效，路径过滤 `android/**`）。
- 内容：JDK 21 + Android SDK；`testDebugUnitTest`、`lintDebug`、`assembleDebug`、
  `verifyDependencyLicenses`、`verifyNoSensitiveDiagnostics`。
- **不**在每 PR 门禁中做 release 签名（签名材料仅经 CI secret 注入，用于显式发布作业），**不**上云跑设备/模拟器套件。
- 门禁范围限定 `android/`，不触碰仓库内既有非 Android 工程。

## 4. PR Agent 审查（一级筛查）

机读规则见 `android/ci/agent-review.md`，要点：

- **安全**：无秘密入库（keystore/密码/令牌/凭据）；诊断无上传出口与敏感字段；凭据仅在 Keystore（密文）；
  release 仅 HTTPS；备份保持关闭。
- **规则**：无动态版本；锁/校验元数据/许可报告随依赖变更同步；release 保持 R8 + 资源压缩，keep 规则最小；
  `main` 不含测试替身/调试后门。
- **契约漂移**：`core/contracts` / `model` / 线格式 / golden fixtures 变更对照契约文档并更新测试。
- **测试造假**：无删测试、无 `@Ignore` 规避、无弱化断言；门禁结果以真实命令输出为准（禁止自证通过）。

## 5. 门禁命令（统一事实源）

```bash
# 本地快速门禁
android/scripts/pre-push-gate.sh

# 完整签名发布门禁（发布前人工执行）
android/scripts/verify-release-gate.sh
```

对应 Gradle 任务：`verifyDependencyLicenses`、`verifyReleaseSigning`、
`verifyNoSensitiveDiagnostics`、`verifyReleaseNoDebugArtifacts`，聚合为 `verifyReleaseCompliance`。

## 6. 红/绿演示与专项扫描

- **红/绿 PR 演示**：一次故意引入不允许许可 / 缺失签名 / 敏感字段的 PR 应被门禁**阻断（红）**；
  恢复后重新通过（绿）。已实测负例：GPL 许可被 `verifyDependencyLicenses` 阻断；缺签名被
  `verifyReleaseSigning` 阻断；诊断埋 `password` 被 `verifyNoSensitiveDiagnostics` 阻断。
- **秘密 canary grep**：测试与门禁断言 canary 秘密/URL 不出现在日志、诊断文件与日志 sink
  （见 `DiagnosticsCanaryTest`）；提交前对 `android/` 做一次 canary 关键字扫描。
- **禁用词 grep**：对 `android/docs/` 与 `android/ci/` 执行平台术语扫描，确保仅 Android 词汇，
  不出现其它移动平台的框架/构建工具/包格式/运行时组件名称。检查集中在脚本里执行，避免文档本身
  混入被禁词汇：

```bash
android/scripts/check-forbidden-terms.sh
```

## 7. 秘密注入

- 签名证书/密码仅通过环境变量或 CI secret 注入（`FLOWPAGE_RELEASE_*`），仓库与文档只保留**无秘密说明**。
- keystore 文件与 `keystore.properties` 被 `.gitignore` 忽略，绝不提交。