# 错误与结果模型（Android 独立应用）

> 状态：草案（P0 契约地基，对应 [tasks.md 第 4.2 项](../../openspec/changes/android-app-foundation/tasks.md)）。
> 平台范围：仅 Android 独立应用（Kotlin / Jetpack Compose / Room / DataStore / OkHttp / Gradle）。
> 取值来源：本机兼容性探针实测（`./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug` 通过）。错误分类对齐 [design.md §2.4](../../openspec/changes/android-app-foundation/design.md)。

本文件描述 `com.dunodoge.flowpage.core.contracts` 包中冻结的结果/错误/UI 状态契约，以及其对 UI 的泄露约束与部分完成、内容保留语义。依赖方向：`core/contracts → core/model`。

## 1. 类型清单

| 类型 | 形态 | 用途 |
|---|---|---|
| `AppResult<T>` | `sealed interface`：`Success(value)` / `Failure(error: AppError)` | 所有可失败操作的统一返回，调用方分支处理，不泄露原始异常 |
| `AppError` | `data class(code: AppErrorCode, operation: OperationKind, retryable: Boolean)` + `userMessage` | 稳定、用户安全的错误值；`userMessage` 仅由 `code` 派生 |
| `OperationKind` | 封闭枚举 | 产生错误的操作入口（保存/更新/移动/删除/恢复/文件夹/同步/快照/凭据/设置等） |
| `SaveBookmarkOutcome` | `sealed interface`：`Created(bookmark)` / `Existing(bookmarkId, folderPath)`（失败经 `AppResult.Failure`） | 收藏保存结果的唯一规范（N-1 已删除平行 `SaveResult`）；重复收藏返回其位置；失败保留用户输入 |
| `SyncCounts` | `data class(succeeded, pending, conflicts, failed, contentTransferRequests, errors)` | 一次同步运行的真实计数，`isFullSuccess` 仅在所有桶为空时成立 |
| `UiState<T>` | `sealed interface`：`Loading` / `Empty` / `FilteredEmpty` / `Offline` / `Content<T>` / `Error` | 通用页面状态骨架；离线与可重试错误非阻塞 |

## 2. 错误分类（对齐 design §2.4）

### 2.1 传输 / 网络类

| 场景 | 错误码 | retryable | 说明 |
|---|---|---|---|
| 设备离线 | `OFFLINE` | 是 | 有本地内容时非阻塞（`Content(connectivity=OFFLINE)`） |
| 连接中断/断开 | `NETWORK_INTERRUPTED` | 是 | 有界重试 |
| 超时 | `TIMEOUT` | 是 | 有界重试 |
| 认证失败（401） | `AUTHENTICATION_FAILED` | 否 | 停止写入、不自动重试，提示检查地址/账号 |
| 无权限（403） | `PERMISSION_DENIED` | 否 | 不重试 |
| 条件冲突（412） | `CONDITION_CONFLICT` | 否 | 不盲目重试，按整记录 LWW 收敛并记录冲突 |
| 限流（429） | `RATE_LIMITED` | 是 | 有界/降速后重试 |
| 服务不可用（502/503/504） | `SERVICE_UNAVAILABLE` | 是 | 有界重试 |
| 协议/响应异常 | `REMOTE_PROTOCOL_ERROR` | 否 | 逐 response 校验失败等 |

### 2.2 本地写入类

| 场景 | 错误码 | retryable |
|---|---|---|
| 本地数据库/事务写入失败 | `LOCAL_WRITE_FAILED` | 否（由调用方显式重试） |
| 同父文件夹重名 | `FOLDER_NAME_CONFLICT` | 否 |
| 文件夹移动到自身/子孙 | `FOLDER_CYCLE` | 否 |
| 操作 ID 与请求指纹不一致 | `OPERATION_ID_CONFLICT` | 否 |

### 2.3 快照类

| 场景 | 错误码 | retryable |
|---|---|---|
| 正文快照缺失 | `SNAPSHOT_MISSING` | 否（由用户“重新抓取”） |
| 正文快照损坏 | `SNAPSHOT_CORRUPT` | 否（由用户“重新抓取”） |

### 2.4 凭据类

| 场景 | 错误码 | retryable |
|---|---|---|
| 凭据不可用/解密失败 | `CREDENTIAL_UNAVAILABLE` | 否（提示重新连接） |

### 2.5 取消 / 版本类

| 场景 | 错误码 | retryable |
|---|---|---|
| 操作被取消 | `CANCELLED` | 否（下次前台再触发） |
| 数据主版本不受支持 | `UNSUPPORTED_SCHEMA` | 否（保留本地内容，不覆盖远端） |

> `AppErrorCode` 封闭定义在 `core/model`（领域词汇），`core/contracts` 复用；新增错误类别必须走契约变更流程。

## 3. UI 泄露约束（硬约束）

- UI **禁止**展示原始异常 message、HTTP 响应体、URL、账号、凭据或文件路径。UI 只能使用 `AppError.userMessage`（由 `code` 稳定派生）或自行按 `code` 映射文案。
- `AppError` 结构上不持有任何原始文本字段：`userMessage` 在 `code` 上做受控映射，从类型层阻止敏感信息落地与上屏。
- `SyncDiagnostic` / `SyncConflict`（core/model）同样禁止携带 payload/正文/URL/查询/凭据；诊断固定四字段（结果/耗时/错误类别/请求数）。

## 4. 部分完成与内容保留语义

- **同步计数不虚增**：`SyncCounts.succeeded` 只计真正对账成功的记录；`pending/conflicts/failed` 独立计数，`isFullSuccess` 仅在 `pending==conflicts==failed==0` 时为真。禁止把失败或待处理汇总为“全部成功”。
- **保存重复**：`SaveBookmarkOutcome.Existing(bookmarkId, folderPath)` 表示库中已存在等价书签，`folderPath` 提供其根→叶位置，UI 据此提示“已在库中 · 位于 X”，不得静默关闭。
- **保存失败保留输入**：`saveBookmark` 失败以 `AppResult.Failure(AppError)` 表示未持久化任何内容，调用方/UI 必须保留用户已输入的 URL/标题/标签，供其修正或重试；失败绝不丢弃已输入内容。
- **离线/错误不阻断本地内容**：当已有本地内容时，失败（含离线）映射为 `UiState.Content`（`connectivity`/`freshness`/`nonBlockingError` 承载非阻塞状态），不整屏替换内容；`UiState.Error` 仅在没有可用本地内容时使用。
- **空态区分**：`UiState.Empty`（初始空库，引导添加）与 `UiState.FilteredEmpty`（有内容但当前筛选无结果）为不同状态，文案与引导不同。

## 5. 测试与门禁

- JVM 单测（`app/src/test/.../core/contracts/ErrorModelTest.kt`）覆盖：`AppResult` 成功/失败、全错误码→`retryable`（对齐 2.4 重试策略）、全错误码 `userMessage` 非空且不含 url/凭据/exception、错误→UI 状态（离线→`Offline`、其余→`Error`）、失败在已有内容下→非阻塞 `Content` 且保留数据、`SyncCounts` 部分完成不虚增与负值拒绝。
- 门禁：`./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug` 必须通过。

## 6. 文档自检

本文在合入前完成两项自检并记录结果（由成员B 主持复核）：全量 Markdown 内链检查（相对链接目标存在、无死链）；禁用词 grep（仅描述 Android 独立应用，不含其它移动平台框架/构建工具/包格式/运行时组件名称）。

## 7. 待确认

- 各 `OperationKind` 与 `AppErrorCode` 到 UI 文案的最终映射（可迁移到资源）在 UI/设置任务细化。
- `SyncCounts.errors` 是否需要更细的错误分布（当前为 `code→count`）随同步实现（tasks 6.x）确认。