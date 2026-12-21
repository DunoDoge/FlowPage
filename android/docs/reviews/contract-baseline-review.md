# 契约基线双人复核（contract-baseline v1）— 复签版

> 状态：成员B 复签结论 —— **SIGNED-OFF（contract-baseline v1）**（对应 [tasks.md 第 4.6 项](../../../openspec/changes/android-app-foundation/tasks.md)；首轮复核为 tasks #13，本次为修复后复签 tasks #15）。
> 平台范围：仅 Android 独立应用（Kotlin / Jetpack Compose / Room / DataStore / OkHttp / Gradle / JUnit4）。
> 复核对象：`core/model`（含新增 [NameKey.kt](../../app/src/main/java/com/dunodoge/flowpage/core/model/NameKey.kt)）、`core/contracts`（[LibraryContracts.kt](../../app/src/main/java/com/dunodoge/flowpage/core/contracts/LibraryContracts.kt)、[SyncContracts.kt](../../app/src/main/java/com/dunodoge/flowpage/core/contracts/SyncContracts.kt) 等）、`fake/`、相关测试与 fixtures、[contracts.md](../contracts.md)、[error-model.md](../error-model.md)；参考 [design.md 3.2/3.3/3.4 与 D 决策](../../../openspec/changes/android-app-foundation/design.md)。
> 边界：本复签**未改动任何生产代码**，仅依据成员A 修复后的实际文件（含 fake 实现与用例）逐项核对闭环。

---

## 1. 复核方法

针对首轮 6 个问题（B-1/B-2/B-3/N-1/N-2/N-3）逐项实际读取修复后的**实现 + fake + 用例 + fixtures + 文档**核对，不止看声明；并回归检查是否引入新问题。未运行构建/测试（验证归后续验证阶段）。

---

## 2. 首轮问题 → 复签闭环对照

| ID | 首轮问题 | 修复落点（已实读） | 核验证据 | 结论 |
|---|---|---|---|---|
| B-1 | B-06 删除/恢复语义未落地（成员上移根级、恢复无效归属落根级） | [LibraryContracts.kt](../../app/src/main/java/com/dunodoge/flowpage/core/contracts/LibraryContracts.kt) `softDeleteFolder`/`restoreBookmark` 后置条件；[FakeLibraryRepository.kt](../../app/src/main/java/com/dunodoge/flowpage/core/contracts/fake/FakeLibraryRepository.kt) 对应实现 | `softDeleteFolder` 对 `folderId==id` 的成员书签置 `folderId=null` 并升 rev、不软删书签；`restoreBookmark` 对缺失/已删父级回落 `null`。用例：[softDeleteFolderMovesMembersToRootWithoutCascade](../../app/src/test/java/com/dunodoge/flowpage/core/contracts/LibraryRepositoryContractTest.kt)、`restoreBookmarkWithInvalidFolderFallsBackToRoot`、`restoreBookmarkWithValidFolderKeepsFolder` 均断言行为。 | ✅ 闭环 |
| B-2 | `RemoteRecord` 无法承载授权元数据，`applyRemote` 后置条件不可实现 | [SyncContracts.kt](../../app/src/main/java/com/dunodoge/flowpage/core/contracts/SyncContracts.kt) 新增 `sealed interface RemoteEntityPayload{Bookmark/Folder/Tag}` + `RemoteRecord.payload` 及 `init` 校验（非删除必携类型匹配 payload）；[FakeSyncLocalStore.kt](../../app/src/main/java/com/dunodoge/flowpage/core/contracts/fake/FakeSyncLocalStore.kt) `applyFields` 依 payload 回写/删除 | `applyFields` 按 payload 写入 `appliedBookmarks/Folders/Tags`；用例 [applyRemoteWritesAuthorizedFields](../../app/src/test/java/com/dunodoge/flowpage/core/contracts/SyncLocalStoreContractTest.kt) 断言 bookmark url/title/tagIds、folder name、tag name 真实落地；`applyRemoteDoesNotEnqueueEchoOutbox` 保持无回声。`init` 拒绝类型不匹配。 | ✅ 闭环 |
| B-3 | `createFolder` 未强制同父唯一 | [LibraryContracts.kt](../../app/src/main/java/com/dunodoge/flowpage/core/contracts/LibraryContracts.kt) `createFolder` 后置条件；[FakeLibraryRepository.kt](../../app/src/main/java/com/dunodoge/flowpage/core/contracts/fake/FakeLibraryRepository.kt) `createFolder` | `createFolder` 以 `NameKey.of` 计算并检查同父 `nameKey` 冲突返回 `FOLDER_NAME_CONFLICT`（含软删记录，符合回收站重名约束）。用例：[createFolderSameParentNameConflict](../../app/src/test/java/com/dunodoge/flowpage/core/contracts/LibraryRepositoryContractTest.kt)（含空白变体 `"  工作  "`）、`createFolderSameNameUnderDifferentParentsIsAllowed`。 | ✅ 闭环 |
| N-1 | `SaveResult` 与 `SaveBookmarkOutcome` 平行 DTO | `SaveResult.kt` 已删除（文件不存在）；仅保留 `SaveBookmarkOutcome`（失败经 `AppResult.Failure`）；[contracts.md](../contracts.md) §2.5、[error-model.md](../error-model.md) §1 已统一口径 | 全仓 `SaveResult` 无源码/测试残留（仅文档注明「N-1 已删除平行 SaveResult」）；`ErrorModelTest` 不再含 `SaveResultTest`。 | ✅ 闭环 |
| N-2 | nameKey 决策「Unicode case fold」与 fixture/实现用 lowercase 不一致 | 新增 [NameKey.kt](../../app/src/main/java/com/dunodoge/flowpage/core/model/NameKey.kt)（`NameKey.of` = trim + 空白折叠 + `lowercase(Locale.ROOT)` + ß→ss/连字/词尾 sigma 折叠）；[namekeys_v1.json](../../app/src/test/resources/fixtures/json/namekeys_v1.json) 增补 `Straße→strasse`、`ﬁle→file`、`ﬀ→ff` 边界 | [NameKeyTest.kt](../../app/src/test/java/com/dunodoge/flowpage/core/model/NameKeyTest.kt) 覆盖空白折叠、ß、连字；[GoldenFixturesTest.nameKeyCasesCollapseAndFold](../../app/src/test/java/com/dunodoge/flowpage/core/testing/GoldenFixturesTest.kt) 直接以 `NameKey.of` 校验 fixture 全量用例。 | ✅ 闭环 |
| N-3 | `lowercase()` 受默认 Locale 影响 | [NameKey.kt](../../app/src/main/java/com/dunodoge/flowpage/core/model/NameKey.kt) 显式 `lowercase(Locale.ROOT)` | [NameKeyTest.usesRootLocaleNotDeviceLocale](../../app/src/test/java/com/dunodoge/flowpage/core/model/NameKeyTest.kt) 断言 `NameKey.of("I") == "i"` 并注释说明土耳其语风险；`FakeLibraryRepository.nameKeyOf` 统一改走 `NameKey.of`。 | ✅ 闭环 |

---

## 3. 逐项复核要点结论（回归）

| # | 复核要点 | 结论 | 说明 |
|---|---|---|---|
| 1 | B-04 授权边界（仅批准字段；业务状态未误入） | PASS | `BookmarkPayload` 仅 url/title/folderId/deletedAt/tagIds；read/starred/archived 仍缺席；`RemoteEntityPayload` 仅封装这三类授权 payload。 |
| 2 | 本机不同步（LocalSettings/ReadingPosition/SyncDiagnostic/OperationReceipt/CredentialMaterial/本地路径） | PASS | 边界未变；`RemoteRecord.payload` 仅承载授权 payload，不含任何本机专属数据。 |
| 3 | B-05 线格式（VersionStamp 全序 / SyncEnvelope / schemaVersion=1 / URL 规范化 / nameKey） | PASS | VersionStamp、SyncEnvelope、schemaVersion=1 未变；nameKey 由 `NameKey.of` 统一并新增边界用例，N-2/N-3 已消解。 |
| 4 | B-06 删除语义（软删 30 天 / 墓碑防复活 / 回收站重名 / 恢复落根级 / 成员上移根级） | PASS | 首轮缺口（成员上移根级、恢复无效归属落根级、createFolder 同父唯一）已由 B-1/B-3 修复并有用例；回收站重名在 create/rename 两侧均覆盖软删记录；墓碑防复活与 Retention 未变。 |
| 5 | 错误模型（AppErrorCode 封闭 / 不泄露原始异常/URL/凭据） | PASS | 未变；18 码封闭、retryable/userMessage 派生、UI 映射测试齐备。 |
| 6 | 接口后置条件与 fake 语义（single-flight / 精确 ack / operationId 幂等 / 无回声 outbox / 诊断四字段 / 凭据脱敏） | PASS | 原有语义保持；`applyRemote` 现真正回写授权字段（B-2 闭环），无回声 outbox 保持。 |
| 7 | 契约测试覆盖（可替换性 + 后置条件；无平行 DTO / 无字符串 key 包） | PASS | `ContractBaselineTest` 8 fake 可替换性；新增 B-1/B-2/B-3 行为用例；`SaveResult` 平行 DTO 已删除；payload 均为强类型 data class。 |
| 8 | 平台中立 | PASS | 全量扫描无其它平台术语。 |

---

## 4. 结论

**结论：SIGNED-OFF（contract-baseline v1）。**

首轮 6 项问题（B-1/B-2/B-3/N-1/N-2/N-3）均已通过「契约后置 + fake 实现 + 用例/fixtures + 文档」四方一致地真正闭环；回归核对未发现新增阻断或回归问题。契约基线（`core/model`、`core/contracts`、`core/contracts/fake`、golden fixtures、`contracts.md`/`error-model.md`）具备冻结条件，可作为后续功能实现的消费基线。

> 复签即成员B 对 contract-baseline v1 的最终质量签核；后续任何契约语义变更须按 [contracts.md](../contracts.md) 第 3 节流程同步四处并双人评审、升版。

---

## 5. 自检说明

本文件合入前执行以下两项自检：

- **全量 Markdown 内链检查**：逐一验证本文件所有相对链接目标存在（`contracts.md`、`error-model.md`、`design.md`、`tasks.md`、`core/model/NameKey.kt`、`core/contracts/LibraryContracts.kt`、`core/contracts/SyncContracts.kt`、`fake/FakeLibraryRepository.kt`、`fake/FakeSyncLocalStore.kt`、`NameKeyTest.kt`、`LibraryRepositoryContractTest.kt`、`SyncLocalStoreContractTest.kt`、`GoldenFixturesTest.kt`、`namekeys_v1.json`），无死链、无指向已删除文件（`SaveResult.kt` 仅以文字提及、不作链接）。
- **禁用词 grep**：对本文件正文执行平台术语扫描，仅描述 Android 独立应用（Kotlin / Jetpack Compose / Room / DataStore / OkHttp / Gradle / JUnit4），不出现其它移动平台的框架、构建工具、包格式或运行时组件名称；扫描零命中。