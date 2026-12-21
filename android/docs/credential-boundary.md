# 凭据内存边界与认证注入（credential-boundary）

> 状态：随 W5-1（tasks.md §9.1）实现。平台范围：仅 Android 独立应用（Kotlin / OkHttp / Android Keystore）。
> 配套：[contracts.md](contracts.md)、[dependency-baseline.md](dependency-baseline.md)、
> [webdav-contract.md](webdav-contract.md)、[design.md ../../openspec/changes/android-app-foundation/design.md D18](../../openspec/changes/android-app-foundation/design.md)。

本文固化应用密码的存储、内存边界、认证头注入与重定向安全规则，供同步设置、认证提供者与
`WebDavClient` 共用。

## 1. 密文存储（`KeystoreCredentialStore`）

- 密钥为 **Android Keystore 内不可导出的 AES/GCM 256 位密钥**（`KeystoreKeyProvider`）。私钥材料
  永不离开 Keystore，仅在需要时取得 `SecretKey` 句柄。
- 仅持久化四类**非秘密**元数据：密文（ciphertext）、IV、`keyVersion`、密钥 `alias`，写入应用私有
  `SharedPreferences`（`flowpage_credentials`）。文件内绝无明文密码。
- 密码原文仅在 `replace` / `readForAuthentication` 期间以 `CharArray` 形态驻留内存，并通过
  `CredentialMaterial.useSecret { }` 提供的**副本**访问；`CredentialMaterial.toString()` 固定返回
  `CredentialMaterial(redacted)`，无法通过插值泄漏。

## 2. CredentialMaterial 内存边界

`CredentialMaterial` 是唯一承载秘密的类型，约束（与 `core/contracts` 冻结基线一致）：

- **只在内存或密文**存在；不会进入 Room 实体、UI 状态、诊断、fixture、分享 payload 或日志。
- 仅认证提供者经 `CredentialStore.readForAuthentication` 取得，用于构造请求头后立即丢弃。
- `toString()` 恒脱敏；测试与文档均不得写入真实秘密（fixtures 不含任何明文/账号）。

## 3. 密钥失效 / 解密失败语义

- 解密失败、`keyVersion` 不匹配或密钥被系统失效时，`readForAuthentication` 返回
  `AppErrorCode.CREDENTIAL_UNAVAILABLE`（`AppError` 仅由该 code 派生用户文案：`凭据不可用，请重新连接。`）。
- 该失败**只要求重新认证**，**绝不**清除本地库、outbox、冲突或阅读位置。`KeystoreCredentialStore`
  在读路径上对任何异常都不执行删除，仅返回失败结果。
- 写路径失败（如 Keystore 拒绝生成密钥）返回 `LOCAL_WRITE_FAILED`，同样不触碰既有本地数据。

## 4. HTTPS origin 认证注入与重定向安全

- **同源判定**（`OriginAuthPolicy.sameOrigin`）：scheme、host、有效端口三者完全一致才算同源；
  `mayAttachAuthorization` 仅在请求目标是受信 origin 时允许附加 `Authorization`。生产 origin 为
  HTTPS，因此明文请求（scheme 不同）或任意跨源请求都不会附带认证头。
- **认证注入**：`OkHttpWebDavClient` 每次请求前读取 `CredentialMaterial`，构造 Basic 认证头，且**仅**
  当目标 URL 与配置 `baseUrl` 同源时写入请求头。
- **重定向安全**：OkHttp 基座显式设置 `followRedirects(false)` 与 `followSslRedirects(false)`，不自动
  跟随任何重定向；另叠加 `OriginAuthGuardInterceptor` 作为纵深防御——凡请求不指向受信 origin，一律
  移除其 `Authorization` 头。任一路径都不会把认证头复用到跨源位置，杜绝跨源泄露与错误上传。

## 5. 日志与诊断边界

- `NoSensitiveLoggingInterceptor` 只输出固定事件码（如 `HTTP_REQUEST <method>`、
  `HTTP_RESPONSE <code>`），**不记录** URL、查询、任何头（含 `Authorization`）、响应体。
- 传输异常在 `OkHttpTransport` 内映射为封闭 `AppErrorCode`，原始异常 message 不外泄；上层只看到
  封闭 `HttpOutcome` / `TransportResult`。
- 凭据密文从备份排除（Manifest 备份规则在后续任务落地，见 tasks.md §15.4）。

## 6. 不在本文件的承诺

- 不实现同步状态机与 UI（属 W5-2）。
- 不定义密钥轮换后的自动迁移；`keyVersion` 变化即按「重新认证」语义处理，不静默解密旧数据。