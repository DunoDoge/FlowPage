# 同步配置与连接（sync-setup）

> 状态：W6（tasks.md §9.2/§9.3/§9.4，任务 #29）实现。平台范围：仅 Android 独立应用。
> 配套：[contracts.md](contracts.md)、[credential-boundary.md](credential-boundary.md)、
> [sync-states.md](sync-states.md)、[sync-recovery.md](sync-recovery.md)。

本文说明同步连接的持久化、验证、授权与安全边界，以及如何从持久化连接启用真实对账。

## 1. SyncConnection 持久化（9.2）

- 连接存于 Room `sync_connections` 表：`id`、`provider`(JIANGUO_WEBDAV)、`endpoint`、`account`、
  `credentialAlias`、`verifiedAt`。**只存凭据别名，绝不存密码**。
- 凭据经 `CredentialStore`（Android Keystore AES/GCM 密文）保存，见 [credential-boundary.md](credential-boundary.md)；
  数据库、日志、文档均不含明文密码。
- CRUD 由 `core/sync/SyncConnectionStore` 提供：`list` / `get` / `verifyAndSave` / `remove` /
  `warmUp`（缓存有效连接 id 供同步引擎门控）。

## 2. 验证入口（9.3，Depth:0 只读）

- `verifyAndSave` 先以 HTTPS 归一化 endpoint，将密码存为密文，然后用 `WebDavClient.verifyConnection()`
  （PROPFIND `Depth:0` 只读）验证；**验证失败不落库、不标记已连接、不触发任何上传，并清除刚存的密文**。
- 分类（`VerificationStatus`）与文案：
  | 状态 | 触发 | 文案 |
  |---|---|---|
  | SUCCESS | 2xx/207 | 已验证，连接可用 |
  | UNREACHABLE | OFFLINE/TIMEOUT/NETWORK_INTERRUPTED/SERVICE_UNAVAILABLE | 无法连接服务器 |
  | INVALID_CREDENTIALS | 401 | 账号或应用密码无效 |
  | PERMISSION_DENIED | 403 | 权限不足 |
  | PROTOCOL_ERROR | 非 HTTPS / 协议错误 | 协议错误 |
- 密码输入不回显（`PasswordVisualTransformation`），ViewModel 仅在验证调用期间以 `CredentialMaterial`
  短暂持有，不驻留状态、不进日志。
- 本地数据始终可用：配置/验证失败只影响同步状态，不阻塞本地列表/搜索/编辑。

## 3. 授权与 E2EE 边界（9.4）

- **元数据授权独立**：`SettingsRepository.setMetadataSyncAuthorized(connectionId, enabled)` 按连接控制元数据同步授权。
- **快照同步默认关**：`setSnapshotSyncEnabled` 默认 false，需按连接显式开启；开启后才传输正文快照；阅读位置始终不同步。
- **E2EE 边界必须如实**：HTTPS + Keystore 凭据保护 **不等于内容端到端加密**；服务器仍可读取同步的元数据
  （标题、链接、标签）。UI 文案如实说明，不误导用户。
- **连接切换 / B-07**：每个连接按其 `connectionId` 独立保留待同步队列（outbox 连接隔离，互不串用）；
  新增或切换账号沿用同一本地库但**必须重新验证授权**后才开始对账；旧连接队列保留、不重放到新 origin。

## 4. AppContainer 真实注入

- `AppContainer` 组装：`KeystoreCredentialStore` → `SyncConnectionStore(localData.database, credentialStore)`。
- `DefaultSyncEngine` 的 `configuredConnection = { syncConnectionStore.cachedActiveId }`：**仅已验证连接**时非空；
  未配置 → `UNCONFIGURED`，零网络动作。
- `round` 对账体按当前连接构建 `WebDavClientFactory.create(connection, credentialStore)` 的
  `OkHttpWebDavClient`，配合 `RoomSyncLocalStore`/`RoomSyncLocalSource` 执行 `WebDavSyncRoundExecutor`
  （墓碑→Folder→Bookmark 顺序、条件写、412 LWW、Retry-After、快照默认关）。
- 启动时 `appScope` 后台 `warmUp()` 载入有效连接；`SyncTriggers` 在前台 ON_START / 网络恢复请求一轮。
- 验证并保存成功后 `cachedActiveId` 置位，下一次前台/手动即触发真实对账。

## 5. 遗留

- 同步配置 UI 组件（`SyncSetupSection` / `SyncSetupViewModel`）已提供并编译；接入导航/设置页入口属 shell/app 装配（本任务未改导航）。
- 连接级元数据授权与快照开关的持久化字段由 `SettingsRepository`（DataStore）承载；UI 开关已提供回调，页面级持久化状态回显接入随导航装配。
- `online` 门控当前为常量 true，真实 Connectivity 订阅可在后续接线（同步轮失败已正确映射 OFFLINE/限流/服务异常）。