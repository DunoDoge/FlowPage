# 同步状态机与状态页（sync-states）

> 状态：W5-2（tasks.md §11.3/§11.6）实现。平台范围：仅 Android 独立应用（Kotlin / Compose）。
> 配套：[contracts.md](contracts.md)、[sync-recovery.md](sync-recovery.md)、
> [design.md ../../openspec/changes/android-app-foundation/design.md D13](../../openspec/changes/android-app-foundation/design.md)。

本文固定同步状态机的封闭状态集合、触发与呈现规则，确保「任何失败/待处理都不汇总为全部成功」。

## 1. 状态集合（封闭枚举 `SyncUiState`）

| 状态 | 含义 | 进入条件 |
|---|---|---|
| `UNCONFIGURED` | 未配置连接 | 无有效已验证连接 |
| `OFFLINE` | 离线 | 已配置但本机无网络 / 请求按有界网络错误收尾 |
| `IDLE` | 空闲（保留上轮真实计数） | 上一轮完成且无 pending/conflict/failed |
| `SYNCING` | 同步中 | 一轮已开始且已通过配置+联网门控 |
| `PARTIAL` | 部分完成 | 本轮存在 pending/conflict/failed，或非特定可重试错误 |
| `AUTH_FAILED` | 认证失败 | 401（停止后续远端写，仅要求重新认证） |
| `RATE_LIMITED` | 被限流 | 429 且重试耗尽/早停 |
| `SERVICE_ERROR` | 服务异常 | 502/503/504 且重试耗尽 |

状态是唯一事实源 `DefaultSyncEngine.state: StateFlow<SyncUiState>`，由本轮结果确定性派生（见下）。

## 2. 触发与单飞

- 手动（`SyncTrigger.MANUAL`）与前台自动（`SyncTrigger.FOREGROUND_AUTO`）复用同一 `DefaultSyncEngine`。
- **single-flight / Mutex**：并发 `requestSync` 不启动第二轮，共享当前轮的 `CompletableDeferred` 并返回同一结果；轮体只执行一次。
- **门控顺序**：先配置、再联网。未配置直接 `UNCONFIGURED`（返回零计数成功，不派发请求）；离线直接 `OFFLINE`（返回 `OFFLINE` 失败，不派发请求）。
- **后台安全**：自动轮只在应用前台触发（接线在应用生命周期层）；手动轮可在明确生命周期作用域内继续，但不得派生后台自动轮。取消通过协程取消传播（`CancellationException` 不吞掉）。

## 3. 真实计数（`SyncRunResult.counts`）

- `succeeded` 只统计真正完成对账的记录；`pending`/`conflicts`/`failed` 各自独立计数，绝不并入成功。
- `SyncCounts.isFullSuccess` 仅当 `pending==conflicts==failed==0` 成立；`errors: Map<AppErrorCode,Int>` 只聚合封闭错误码。
- 状态页（`feature/sync` 的 `syncStateLabel`/`syncCountsSummary`）按上述语义呈现，`IDLE` 保留上一轮真实计数。

## 4. 状态派生规则（`DefaultSyncEngine`）

- 失败：`AUTHENTICATION_FAILED→AUTH_FAILED`、`OFFLINE→OFFLINE`、`RATE_LIMITED→RATE_LIMITED`、`SERVICE_UNAVAILABLE→SERVICE_ERROR`、其余→`PARTIAL`。
- 成功：本轮 `pending/conflicts/failed` 任一非零→`PARTIAL`，否则 `IDLE`。

## 5. 非阻塞本地内容

本地列表/搜索/编辑不因连接异常被阻塞：同步状态只影响同步页与指示器，UI 始终可读本地事实源。