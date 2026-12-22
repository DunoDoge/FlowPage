# 验证记录：collection 6.1 BatchWriteCoordinator（批量写）

> 平台范围：仅 Android 独立应用。分支 `android/a/batch-write` + 修复 `android/a/batch-write-fix`、`android/a/batch-write-fix2` → 均快进合并入 `android/foundation-integration`（`main` 保持 `0fc7042`）。

## 提交
- 6.1：`3d75212`/`af5109a`/`f316384`/`a3dfe41`/`0e1d0ce`
- 修复 v1：`b124143`/`0c71169`/`01d8747`
- 修复 v2：`0a94cbc`/`8f77674`/`06cc3fd`

## 实现要点
- `BatchWriteCoordinator.execute`：逐项按**最新事实**分类（事务内重读；消失或已软删非 DELETE → SKIPPED 零写），移动/删除复用 `LibraryWriteCoordinator` 幂等写路径（行+版本+outbox 同处该项事务），业务状态（已读/星标/归档）直写本地列（local-only，不 bump 版本、不发 outbox）；`BatchOperationReport` 保证 APPLIED+FAILED+SKIPPED=输入（守恒），支持 `convergeSelection()` 移除消失项。
- **事务隔离机制的三轮真机迭代（关键经验）**：
  1. 原始 SQL `SAVEPOINT/RELEASE` on `openHelper.writableDatabase` inside Room `withTransaction` → **破坏 Room 会话事务栈**，后续项丢失。
  2. Room 协程 `withTransaction` **嵌套** → 内层异常会**标记整事务回滚**，外层 catch 无法继续 → 失败项使后续成功项报 APPLIED 但未落库（静默部分提交）。
  3. **最终正确方案**：**每项各自一个独立顶层 `database.withTransaction`**（`RoomBatchItemExecutor.apply = database.withTransaction { applyOne(...) }`）——某项失败仅回滚该项并记 FAILED，其余各自提交；守恒/消失跳过/DB 级失败不报成功。
- **L15 刷新如实表述**：逐项独立事务下为 Room `InvalidationTracker` 合并通知 + 协程 Flow 合并发射（UI 合并刷新、不逐项闪烁），非“单事务单次刷新”；KDoc 与契约注释已如实更新（去 SAVEPOINT 措辞）。

## 门禁真实结果
| 命令 | 结果 |
|---|---|
| `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleAndroidTest` | **BUILD SUCCESSFUL**；**459 tests / 0 failures / 0 errors**；lint 0 error / 18 warning |
| 设备 `BatchWriteCoordinatorInstrumentedTest`（Pixel_Tablet API36） | **Starting 5 tests → BUILD SUCCESSFUL（5/5）**：混合结果守恒、消失跳过、单失败仅回滚该项（b APPLIED 且 folderId 落库）、DELETE 每连接一条 outbox、业务状态 local-only 无 outbox |

## 能力矩阵
| ID | 证据 |
|---|---|
| L14 批量真实分项/守恒/消失跳过 | 设备 5/5 + JVM 10 例 |
| L15 单项失败仅回滚/PARTIAL/合并刷新 | 设备单失败隔离用例 + JVM `unrecoverableItemFailureDoesNotRollBackOthers` |

## 延后
- 文件夹树 6.2、删除组/回收站恢复 6.3（按 D11 删组子树，先修订规格）、标签 6.4、详情 6.5、批量 UI/选择收敛接线 6.6。