# 诊断与安全（diagnostics-security）

> 状态：W6（tasks.md §13.1–13.4，任务 #26）实现。平台范围：仅 Android 独立应用（Kotlin / Compose / OkHttp）。
> 配套：[contracts.md](contracts.md)、[sync-states.md](sync-states.md)、[sync-recovery.md](sync-recovery.md)、
> [design.md ../../openspec/changes/android-app-foundation/design.md D19/D20](../../openspec/changes/android-app-foundation/design.md)。

本文固定诊断边界、四字段诊断模型、日志脱敏与 canary 安全验收，确保 URL、查询、正文、账号、认证头、
响应体与文件路径不能经任何出口泄漏。

## 1. 日志边界（13.1）

- `core/diagnostics/DiagnosticsLog` 只接受**固定事件码** `DiagnosticEvent` + 封闭 `AppErrorCode` 类别，
  API 无自由文本参数，因此无法拼接 URL/异常 message/正文。
- **release 默认关闭**：`FixedEventDiagnosticsLog.release()` 恒为 disabled；`NoopDiagnosticsLog` 不输出。
- debug 仅输出 `CODE` / `CODE category=`，不含原始异常 message、响应体、请求头或文件路径。

## 2. 诊断存储（13.2）

- `FileDiagnosticsRepository`（`core/diagnostics`）实现 `DiagnosticsRepository`：仅持久化 `SyncDiagnostic`
  的**四字段**——`result`(SyncResultKind) / `durationMillis` / `errorCategory`(AppErrorCode?) / `requestCount`。
- 本地有界：超过容量（默认 50）淘汰最旧；写入应用私有 `filesDir/diagnostics.jsonl`（NDJSON）。
- 离线可用：`observe()` 读内存态、`clear()` 删除文件并清空；**无任何上传/网络出口**。

## 3. 诊断 UI（13.3）

- `feature/sync/DiagnosticsSection`：离线展示每条「结果 · 耗时 · 错误类别 · 请求数」，提供**清除确认**对话框
  （仅删诊断，不影响本地库/outbox/冲突），并以 `contentDescription` 暴露可访问计数（“诊断共 N 条”）。
- 不新增任何联网/上传动作。

## 4. Retry-After 契约扩展（已批准，最小）

- `TransportResult` 新增 `responseHeaders: Map<String,String>`（默认空，向后兼容），**白名单**仅
  `retry-after`/`etag`/`last-modified`/`content-type`/`content-length`（`core/network/ResponseHeaders.exposed`）。
- `OkHttpWebDavClient` 填充白名单头；`FakeWebDavClient` 可注入失败头；`RetryPolicy` 精确读取 `Retry-After`
  （≤5s 按值等待、>5s 早停），仍受单请求最多 3 次约束。
- 记入 [contracts.md](contracts.md) §3.2（W6-R14-1）；主版本 v1 不变，需成员B 复核。

## 5. canary 安全验收（13.4）

`DiagnosticsCanaryTest` 注入 canary 秘密与 URL，断言：

| 出口 | 断言 |
|---|---|
| 固定事件日志 sink | 捕获串仅含事件码/错误类别，不含 canary/URL/`http` |
| release 日志 | 不产生任何输出 |
| 诊断文件 | NDJSON 仅含四字段键，内容不含 canary/URL |
| 传输日志 | 复用 W5-1 `NoSensitiveLoggingInterceptor` 断言（无 URL/头/体） |

结论：封闭 API 无承载自由文本/URL 的字段，canary 在日志、诊断文件、日志 sink 三处零命中。

## 6. 边界与遗留

- 诊断不含任何正文/凭据/URL/查询/文件路径；冲突审计（`SyncConflict`）同样只存双方 rev/ETag/时间/版本戳/胜者。
- 诊断 UI 组件已提供并可离线渲染；接入导航/设置页入口属后续 UI 装配（当前未改导航）。
- canary 覆盖日志/诊断/日志 sink；导出/分享白名单断言沿用各自既有测试与 [contracts.md](contracts.md) 脱敏约定。