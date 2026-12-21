# 同步恢复手册（sync-recovery）

> 状态：W5-2（tasks.md §11.2/§11.4，§12.7 恢复手册）实现。平台范围：仅 Android 独立应用。
> 配套：[sync-states.md](sync-states.md)、[webdav-contract.md](webdav-contract.md)、
> [design.md ../../openspec/changes/android-app-foundation/design.md D14/D16/D25](../../openspec/changes/android-app-foundation/design.md)。

本手册描述同步失败/中断/重启后的恢复语义，保证「失败、冲突、未处理项保留，绝不静默丢失，也绝不伪标成功」。

## 1. 持久化 outbox 与崩溃恢复

- 每次本地用户写在同一事务内写入 outbox（`operationId` 稳定、按连接隔离），远端来源写入不产生回声 outbox。
- 一轮开始时把遗留的 `IN_ROUND` 行复位为 `PENDING`（`RoomSyncLocalStore.recoverInRound()` / `OutboxDao.resetInRoundToPending()`），因此**进程被杀不会让队列永久卡死**，下次前台/手动即续传。
- 已发送但本地未确认的条目保持待处理，下一轮重传；重试不新增实体 ID、不新增 operationId。

## 2. 精确确认（operationId + targetVersion）

- `acknowledge(RemoteAck)` 仅在 `operationId + connectionId + targetVersion(modifiedAt/rev/writerId)` 全部匹配时才把条目置为 `COMPLETED`；否则返回 `OPERATION_ID_CONFLICT` 且条目保持待处理。
- 因此**旧响应不能完成新编辑**：同步期间再次编辑使目标版本前移，旧 ack 无法匹配新版本。

## 3. 待处理与冲突保留

- `retainPending(operationId, error)`：把条目恢复为 `PENDING` 并记录封闭错误码（如 `NETWORK_INTERRUPTED`），供下一轮继续。
- `retainConflict(conflict)`：写入本地可查询 `SyncConflict`（仅双方 rev/ETag、时间、版本戳与胜者，无 payload/URL/凭据）。
- 失败的 Folder 不阻塞其他 Folder 与 Bookmark 阶段（D25）；未处理项保留，下一轮从文件夹阶段重新开始，避免书签饥饿。

## 4. 认证失败与重新连接

- 401/403 停止本轮后续远端写且不自动重试；本地库、outbox、冲突全部保留。
- 重新认证只更新凭据（`CredentialStore.replace`），不清本地数据；随后下一次同步重新授权并作初始对账。
- 连接切换隔离：outbox 按 `connectionId` 隔离，旧连接队列不会被派发到新 origin；新连接需重新授权。

## 5. 清理

- `purgeExpired(now)` 仅删除 `COMPLETED` 且 `completedAt <= now` 的 outbox 行；待处理/冲突行永不被清理。
- 墓碑与冲突记录不参与 outbox 清理，长期保留。

## 6. 已实现范围与后续

- 状态机与协调（11.3）：`DefaultSyncEngine` single-flight/Mutex + 固定连接门控（配置/联网）+ 状态派生；`SyncTriggers` 在应用前台的 `ON_START` 与网络恢复时请求一轮（后台零自动请求），经 `AppContainer` 装配、`FeatureDependencies` 注入。
- 本地同步存储（11.1/11.2/11.4）：Room 同步表（SyncConnection/SyncRecord/SyncConflict/SnapshotSyncRecord）+ 连接隔离索引；`RoomSyncLocalStore` 有界/隔离 round snapshot、精确 ack（operationId+connection+targetVersion）、retain、`applyRemote` 无回声 outbox、LWW 旧记录 `StaleIgnored`、purge、`IN_ROUND→PENDING` 崩溃恢复；`LibraryWriteCoordinator` 本地授权写时同事务写/合并 outbox（同实体 PENDING 行替换，IN_ROUND 不覆盖）。
- 网络对账（12.1/12.2/12.3/12.4/12.5 核心）：`WebDavSyncRoundExecutor` 固定顺序（墓碑→Folder 下载→Bookmark 下载→Folder 上传→Bookmark 上传）；ETag 未变跳过内容 GET；条件写（create `If-None-Match: *` / update `If-Match`）；412 读远端 + 整记录 LWW 裁决（本地胜以新 ETag 重试一次、远端胜应用并留痕），`SyncConflict` 仅存双方 rev/ETag/时间/版本戳/胜者；401/403 停写不重试；可重试错误有界三次递增延迟；快照同步默认关闭时零快照流量。
- 快照同步（12.5）：默认关闭零流量；开启路径的 contentHash 增量上传与"本地缺失才拉取、本地已有不覆盖"在数据层（`SnapshotSyncRecord`）具备，完整开启流程待接 `SnapshotStore`。

## 7. 已知限制（契约/范围）

- `Retry-After` 精确覆盖暂不可在传输层实现：冻结的 `WebDavClient` 只返回封闭 `AppError`，不暴露响应头；当前对 `429/502/503/504/网络中断` 采用确定性有界三次递增重试，`Retry-After` 需 `WebDavClient` 契约扩展（已上报 lead）。
- 远端墓碑下载与"先建墓碑资源再删实体"的完整远端顺序、以及快照开启的全链路（快照正文流）留待与阅读/快照契约联调。
- 真实 WebDAV 连接配置（SyncConnection 持久化 + 凭据录入 UI）尚未接入，`AppContainer` 现以 `configured=null` 装配（状态 `UNCONFIGURED`，无网络动作）；连接就绪后注入即可启用真实对账。