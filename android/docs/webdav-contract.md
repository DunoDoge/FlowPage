# WebDAV 传输契约（webdav-contract）

> 状态：随 W5-1（tasks.md §10.1–§10.4）实现。平台范围：仅 Android 独立应用
> （Kotlin / OkHttp / Android XmlPullParser / kotlinx.serialization）。
> 配套：[contracts.md](contracts.md)、[credential-boundary.md](credential-boundary.md)、
> [dependency-baseline.md](dependency-baseline.md)、
> [design.md ../../openspec/changes/android-app-foundation/design.md D11/D12/D14](../../openspec/changes/android-app-foundation/design.md)。

本文说明 `core/network` 与 `core/sync` 的传输契约，以及 golden fixtures 如何同时驱动 XML 解析、
JSON 序列化与 MockWebServer 请求测试。

## 1. HTTP 基座（`core/network`）

- **统一 OkHttp 基座**（`OkHttpClientFactory`）：连接/读取超时、平台默认 TLS、**不自动跟随重定向**。
- **响应大小上限 + 流式读取**（`OkHttpTransport`）：按块读取并在超过 `maxResponseBytes`（默认 16MB）
  时归类 `REMOTE_PROTOCOL_ERROR`，不会把超大响应整体载入内存。
- **封闭传输结果**：`HttpTransport.execute` 只返回 `HttpOutcome.Response`（有界 `ByteArray` + 扁平头）
  或 `HttpOutcome.Failure`（封闭 `AppErrorCode`）。异常映射：超时→`TIMEOUT`、未知主机/拒绝连接→`OFFLINE`、
  其它 IO→`NETWORK_INTERRUPTED`、超限→`REMOTE_PROTOCOL_ERROR`。
- **无敏感日志**：`NoSensitiveLoggingInterceptor` 只发送固定事件码，永不记录 URL/认证头/响应体。

## 2. DAV multistatus 解析（`DavMultistatusParser`）

- 使用命名空间感知的 Android `XmlPullParser`（`PullParserEventReader` 开启 `FEATURE_PROCESS_NAMESPACES`），
  按 `DAV:` 命名空间 + 局部名识别 `multistatus` / `response` / `href` / `getetag` / `status`；**禁止正则解析**。
  JVM 测试用等价的 StAX reader 驱动同一解析核心，生产始终用 Android pull parser。
- **逐 `response` 独立状态**：绝不因为整体 HTTP 200 就把子资源当成功；每个 `response` 有自己的 `statusCode`。
- **href 安全解码 + 同源校验**（`DavHref`）：href 仅作服务器资源定位，**不作实体身份**；绝对 URL 必须与受信
  origin 完全一致，绝对/相对路径经 percent 解码后返回；跨源或不可解码的 href 返回 null（该 response 不被采信）。
- **ETag 合法性**：`getetag` 必须是带引号的 opaque 值才被接受；缺失或未加引号一律为 null，**不得**进入
  「已一致」状态。
- **坏 XML / 非法状态行**：解析异常或无法解析状态行时返回 `DavParseResult.Malformed`（`REMOTE_PROTOCOL_ERROR`）。

Golden XML fixtures（`app/src/test/resources/fixtures/xml/`）：`multistatus_normal`、
`multistatus_namespace_prefix`、`multistatus_mixed_status`、`multistatus_missing_etag`、
`multistatus_invalid_etag`、`multistatus_corrupted`。由 `DavMultistatusParserTest` 覆盖。

## 3. 严格 JSON DTO（`SyncWireCodec`）

- `@Serializable` 显式 DTO（`EnvelopeDto` + `Bookmark/Folder/TagPayloadDto`），编译期序列化，禁 `Map`/动态字段。
- **核心字段严格**：缺字段、错类型、空 `entityId`、`rev`/`modifiedAt` 越界均拒绝（`Rejected` / `REMOTE_PROTOCOL_ERROR`）；
  必需字段不借默认值掩盖缺失。
- **容忍未知可选字段**：同主版本内 `ignoreUnknownKeys = true`，未知字段忽略且不承诺往返保留。
- **未知主版本/类型隔离**：`schemaVersion != 1` 或未知 `recordType` → `Isolated` / `UNSUPPORTED_SCHEMA`，
  既不应用也不删除。
- **敏感/本机字段不可序列化**：DTO 只含 B-04 授权元数据，不产生凭据、阅读位置、诊断或本地文件路径。

Golden JSON fixtures（`app/src/test/resources/fixtures/json/`）：`bookmark_v1`、`folder_v1`、`tag_v1`、
`unknown_optional_v1`、`future_major_v2`、`missing_required_v1`、`wrong_type_v1`、`empty_entity_id_v1`、
`invalid_rev_v1`。由 `SyncWireCodecTest` 覆盖。

## 4. `WebDavClient` 实现（`OkHttpWebDavClient`）

实现 `core/contracts.WebDavClient`，全部返回封闭 `TransportResult`：

| 方法 | 请求 | 后置条件 |
|---|---|---|
| `verifyConnection` | `PROPFIND` `Depth:0`（只读） | 成功前零收藏写入；2xx/207 → `ConnectionVerification` |
| `list` | `PROPFIND` `Depth:1` 于集合根 | 逐 response 过滤 2xx；etag 可空（缺失不跳过下轮对账） |
| `get` | `GET` | 返回有界 body 与响应 `ETag`（可空） |
| `create` | `PUT` + `If-None-Match: *` | 新增，返回 `RemoteWriteAck`（新 ETag 可空） |
| `update` | `PUT` + `If-Match: <etag>` | 更新，`If-Match` 用最近确认 ETag |
| `delete` | `DELETE` + `If-Match: <etag>` | 条件删除，返回 `RemoteDeleteAck` |

- **opaque ETag**：ETag 只作前置条件令牌，原样放 `If-Match`，从不解析为数字或跨服务稳定值。
- **412 不盲重试**：`412` 映射 `CONDITION_CONFLICT` 并立即返回；重试与对账归同步层（D16）。
- **401/403**：分别映射 `AUTHENTICATION_FAILED` / `PERMISSION_DENIED`，由调用方停止后续远端写。
- **认证注入**：仅对受信 origin 注入 Basic 认证头（见 [credential-boundary.md](credential-boundary.md)）。
- **资源布局**：`baseUrl` 为集合根（尾斜杠）；集合名 `bookmarks/folders/tags/tombstones`；资源以
  `RemoteResourceRef.relativePath`（服务器相对路径）定位，`baseUrl.resolve(path)` 拼接。

## 5. 请求级验证（MockWebServer）

`OkHttpWebDavClientTest` / `OkHttpTransportTest` 精确断言：请求方法、条件头（`If-None-Match`/`If-Match`）、
`Depth`、`Authorization`、请求计数（412 仅 1 次）、401/403、响应大小上限与读超时。fixtures 同时驱动
XML 解析（`DavMultistatusParserTest`）与 JSON 反序列化（`SyncWireCodecTest`）。

## 6. 兼容矩阵与边界

- 支持 wire 主版本 `schemaVersion = 1`；未知主版本隔离保留。
- 未实测的第三方 WebDAV 服务商不宣称兼容；条件写失败即按 412 对账，不做降级覆盖。
- 快照正文同步未在本契约实现（属 D17，独立开关，默认关闭）。