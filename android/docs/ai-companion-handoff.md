# AI Companion 交接冻结（§13.4）

> 面向 `android-ai-companion` 的交接基线。**冻结**以下契约与产物；后续变更只基于此处已交接的契约做**增量**。
> 平台：仅 Android（Kotlin / Jetpack Compose / Room + KSP / OkHttp / Gradle）。基线分支 `android/a/handoff`（源自 `foundation-integration@7ec0047`）。

## 1. 领域模型与接口（冻结）

- **契约总览**：[docs/contracts.md](contracts.md)。
- **强类型 ID**：[core/model](../app/src/main/java/com/dunodoge/flowpage/core/model)（`BookmarkId`/`FolderId`/`TagId`/`ConnectionId`/`DraftId` 等 value class；禁止裸 `String` 传 ID）。
- **核心契约接口**：[core/contracts](../app/src/main/java/com/dunodoge/flowpage/core/contracts)（`LibraryRepository`/`ReaderRepository`/`SyncEngine`/`WebDavTransport`/`RemotePayload`/`ImageRepository`/`SafTarget` 等）。单一数据通路：UI 只依赖 `FlowRepository`/`LibraryRepository`，Room 为唯一事实源；无平行本地/远端写通路。

## 2. Schema 与迁移（冻结）

- **Room v1 基线 + 显式迁移**：`FlowPageDatabase`，显式 `MIGRATION_*`（**严禁** `fallbackToDestructiveMigration`），见 [database-migrations.md](database-migrations.md)。
- **导出 schema（KSP 导出，committed）**：[app/schemas/…FlowPageDatabase/](../app/schemas/com.dunodoge.flowpage.core.database.FlowPageDatabase/)（`1.json`…`5.json`，v1 起逐版显式迁移；当前 schemaVersion=5）。

## 3. Fixtures（冻结）

- **Golden fixtures**：[app/src/test/resources/fixtures](../app/src/test/resources/fixtures)。
- **四组性能数据集 + 故障注入**：[sharedTest/.../perf](../app/src/sharedTest/java/com/dunodoge/flowpage/perf)：
  `IntakeDataset`(1000) / `PerformanceDataset`(1000) / `ReaderDataset`(1000 块) / `TransferDataset`(1000) / `FaultInjection`（transport/timeout/parse-truncation）。
  均有 JVM 校验测试（确定性/唯一/守恒/往返）。

## 4. 构建哈希（同一 RC 产物，唯一权威）

| 产物 | 大小 | sha256 |
|---|---|---|
| 签名 APK `app-release.apk` | **14,641,000 B** | `931bd165a38eae9c7731cc8539153721e71eb62156cdec23ce9a9cadbe468425` |
| AAB `app-release.aab` | **18,831,209 B** | `72601f32f70c3ac122078c67e5ddd01063c85c7559edbc0e4155e3e6aaedf8d6` |

> 证书 `CN=FlowPage Local Release`（非 Debug，本地 keystore，gitignored）；正式发布须 Owner 正式密钥替换。apksigner 退出 0（`verifyReleaseSigning` PASS）。

## 5. 入口注册表（四组能力门控）

- **单点开关**：`RELEASED_FEATURE_GROUPS` BuildConfig → [FeatureGroup](../app/src/main/java/com/dunodoge/flowpage/feature/shell/FeatureGroup.kt)（`INTAKE`/`LIBRARY`/`READER`/`TRANSFER` = I/L/R/T）+ `ReleaseFeatureGates`。
- **入口装配/隐藏**：[FeatureDependencies](../app/src/main/java/com/dunodoge/flowpage/feature/shell/FeatureDependencies.kt) `production(releasedGroups=…)`：未释放组依赖置 null → 入口隐藏、无占位。`AppContainer` 传入 `ReleaseFeatureGates.released`。
- **门禁**：`verifyReleaseFeatureGating`（release 仅列已知组、debug ⊇ release、无 destructive fallback/占位）；`verifyReleaseNoDebugArtifacts`（release 无 fake）。

## 6. 已知限制（含待真机清单，如实）

| 项 | 状态 | 证据 |
|---|---|---|
| 滚动冻结 ≤500ms（L30、R26） | **N（软件 GPU 未达标，待真机复测）** | [performance.md §10.4/§11.4](verification/performance.md) |
| 真实双端同步（双向编辑/删除恢复/冲突/快照 opt-in/B-03 字段/位置隔离） | **N（emulator 出网 OFFLINE，待真机联网）** | [sync-acceptance.md](verification/sync-acceptance.md) |
| 签名产物完整端到端 UI（阅读/整理/迁移导出预览/诊断/清理） | **N（emulator UI 自动化未到达，待真机）** | [release-smoke.md §8](verification/release-smoke.md) |
| 真实 chooser 分享目标 / 真实 SAF 选择器 / 真实 WebDAV 远端 / 真人读屏(TalkBack) | **N（待真机）** | system-compatibility.md / release-smoke.md |
| 视频真实播放/真实音频（R19/R20/R21 真实端） | 真实音频待真机（控制器/JVM 级已 M） | system-compatibility.md |

## 7. 后续变更边界（必须遵守）

- **不得**启用未确认的 AI / 语义搜索 / 自动写库入口——这些能力未交付、未验证，保持 N 且无入口。
- 只基于本文件与 [docs/contracts.md](contracts.md) / [rc-matrix-106.md](verification/rc-matrix-106.md) 已交接的契约做**增量**；新增规格外能力先走范围/契约变更评审。
- 回滚仅隐藏问题组入口（`RELEASED_FEATURE_GROUPS` 移除 token），**不删表、不清库、不删远端**（保留 schema 与用户数据）。
- 任何改生产代码的变更须跑 Debug+Release 门禁与 `verifyReleaseCompliance`（详见 [release.md](release.md)、[integration.md](verification/integration.md)）。