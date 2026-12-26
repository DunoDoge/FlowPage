# §13.2 双端真机同步验收（真机 + 生产 SyncEngine） 

> **设备（真机，非模拟器）**：A = `OnePlus PJE110` / `192.168.8.172:37069` / Android 14 / API **34**；B = `HUAWEI ART-AL00x` / `192.168.8.102:5555` / Android 10 / API **29**。均联网。
> **真实服务**：坚果云 `https://dav.jianguoyun.com/dav/`。
> **凭据安全**：运行时仅从设备私有 `filesDir/jianguoyun_dev.txt` 读取；经 `adb push /data/local/tmp` + `run-as cp` 注入，**全程不回显**；`KeystoreCredentialStore` 加密。结束两台 `run-as rm` + tmp 删除，**leftover=0/0**。本文件/日志/仓库/提交/对话均不含凭据。
> 口径：真机实测，**用生产 SyncEngine/SyncRoundExecutor（MKCOL 子集合 + 子路径 PUT）**，非根路径 `client.create`。不可行项如实 N，不捏造。

## 1. 安装 / 凭据注入 / 清理（两台，真机）
| 设备 | app-debug | androidTest | injected | leftover |
|---|---|---|---|---|
| A API34 | **Success** | **Success** | **1** | **0** |
| B API29 | **Success** | **Success** | **1** | **0** |

## 2. 真实链路（对照上一轮 emulator OFFLINE）
- **两台真机 `verifyConnection`（Depth0）均 PASS** —— 真机真实可达坚果云（网络/认证 OK）。
- 上一轮遗留的“根路径 `client.create` 231B XML”已被本轮生产路径复核取代（见 §3）。

## 3. 单端生产 SyncEngine 同步（设备 A，关键突破点）
新增 `androidTest/core/sync/RealSyncEngineDeviceTest`（读 filesDir 凭据 Assume 门控 → `syncConnectionStore.verifyAndSave` 真实连接 → `libraryRepository.saveBookmark` → `syncEngine.requestSync(MANUAL)` → 远端 `bookmarks/<id>.json` GET 校验）。同步至生产走 `WebDavSyncRoundExecutor`（`snapshotSyncEnabled={false}`，默认快照关）。

真机 A 实测（`[RC-SYNC]` logcat）：
```
verify status=SUCCESS
savedBookmark id=c296e4fb-…
outboxBefore=1（历史残留行）/ 本连接 outbox 未自动入队 → 见 §5 缺口(1)
[seed] outboxAfterSeed=1
syncResult=Failure(AppError(code=PERMISSION_DENIED, operation=SYNC, retryable=false))
```
结论：**verify/认证/网络 PASS；但生产 round 的集合创建/列举（MKCOL/PROPFIND 子集合）被坚果云返回 `403 PERMISSION_DENIED`** → round 失败、create 未完成。**真实服务端写权限/路径限制（非本地实现缺陷）**。

> 说明：上一轮 `client.create` 根路径 PUT（231B XML）之根因是“未走 MKCOL 子集合”；本轮已改用生产路径，**MKCOL 已随修复真正发起**，但被服务端以 **403** 拒绝，故 create 仍不可达。

## 4. 双端逐项结果（真机，如实）
| # | 场景 | 结果 | 原因 |
|---|---|---|---|
| 1 | 双向编辑（A→sync→B 可见，反bidirectional） | **N** | 生产 round 写入被坚果云 **403 PERMISSION_DENIED** 阻断；无成功上传 |
| 2 | 删除/恢复 | **N** | 同上（无远端写入） |
| 3 | 冲突 LWW 收敛 | **N** | 同上（未到写入/收敛阶段） |
| 4 | 快照 opt-in（默认关/开启上传） | **N（真实）** | 同上；默认关已由 `runSyncRound(snapshotSyncEnabled={false})` 佐证；真实上传受阻 |
| 5 | B-03 批准字段（真实请求体） | **N（真实双端）** | 无成功远端请求体样本；契约/JVM 级 `RemotePayloadWhitelistTest` 单列 |
| 6 | 位置隔离（阅读位置本机） | **N（真实双端）** | 同上；契约/JVM 级 `ReadingPosition*` 单列 |

> 关键（**本表为 §11 修复前历史状态**）：当时真机 verify PASS、round 因 403 fatal → 双端 N。**§11 已定位并修复真实缺陷（list() 对集合目录 GET→403）**，修复后单端生产 syncEngine **PUT `bookmarks/<id>.json` 201**、双端 **A→B 拉取打通**（succeeded≥1/failed=0）。下表**全量语义（双向/删除恢复/冲突LWW/快照opt-in/B-03/位置隔离）为修复后未重跑，仍记 N**，待设备稳定重跑补测（不以上表冒充全量达标，也不以单端/A→B 冒充全量）。

## 5. 本轮发现的生产接线缺口（如实）
1. **`AppContainer.localData.create` 未注入 `authorizedConnections`**（默认 `{ emptyList() }`）→ `saveBookmark` 的 outbox 入队为空（`outboxBefore=0`）→ 生产写路径默认**不会**把本地编辑排入 outbox 推送。**本分支已修复**（`AppContainer.localData` 注入 `authorizedConnections`=verified-connection provider，见 §8/§10；单测 `AuthorizedConnectionsTest`），修复后 `saveBookmark` 自动入 outbox、端到端可推送。
2. **`AppContainer.runSyncRound` 未传 `collectionProvisioner`**（默认 null → G1 ensureCollection 被跳过）→ 子集合不创建，PUT 到不存在父集合必失败。**本分支已修复**（`collectionProvisioner = SyncCollectionProvisioner { client.ensureCollection(it) is TransportResult.Success }`），修复后 MKCOL 真实发起（但服务端 403）。

## 6. 凭据清理确认（不显示内容）
两台 `run-as rm -f files/jianguoyun_dev.txt` + `adb shell rm -f /data/local/tmp/jg*.txt`；复核 `ls files|grep -c jianguoyun` = **0 / 0**。未 echo/cat/tee；未入 repo/文档/日志/commit/对话；本地源文件用户自有、未入库。

## 7. 门禁（真跑）
- 本轮**新增 device test + 生产修复（runSyncRound collectionProvisioner）** → Debug 门禁 `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleAndroidTest` → **BUILD SUCCESSFUL；788/0/0/1（skip=RealWebDavClientReproTest 按 -Drealsync 门控）；lint 0 errors/18 warnings**。
- 红线：平台中立 CLEAN；`git ls-files` 无凭据/构建产物；未改封闭集；未删测试/未关 lint。

## 8. 已知限制 / 未验证项（如实）
- **坚果云对该账号/路径的 WebDAV 写入/MKCOL 返回 403 PERMISSION_DENIED**（真机 verify/读 PASS）；需服务端账号写权限或路径适配（如专用子目录/正式 WebDAV 账号）后补测 → 双端真实同步（双向/删除恢复/冲突/快照 opt-in/B-03/位置）= **N**。
- 生产缺口 (1) `authorizedConnections` 未接线 → outbox 不入队（**已修复**：`AppContainer.localData` 注入 verified-connection provider，见 §10；单测 `AuthorizedConnectionsTest`）；缺口 (2) collectionProvisioner 缺失（本分支已修复）。
- 双端 app-sync 端到端仍缺跨设备 harness；请求计数：verify≥1，round errors=PERMISSION_DENIED，succeeded=0 pending=1（不臆造）。
## 9. 根因诊断（设备自身网络 raw 对照，决定性）

> 本 §9 **取代 §8 的“服务端账号 403”归因**：设备 raw 证明账号/服务端可写，403 源于 **app 请求逻辑**。

新增 `RealHttpProbeDeviceTest`（设备自身网络 OkHttp，**非 app round**）：对 `https://dav.jianguoyun.com/dav/…` 做最小 PROPFIND/MKCOL/PUT（Basic Auth 仅来自 filesDir 凭据、不打印；body 截断≤200）：

| 步骤（设备 raw） | A OnePlus/API34 | B HUAWEI/API29 | 本机 curl 参照 |
|---|---|---|---|
| PROPFIND `dav/flowpage-selftest/` | **207** | **207** | 207 |
| MKCOL `dav/flowpage-probe-<ts>/` | **201** | **201** | 201 |
| PUT `dav/flowpage-probe-<ts>/t.json` | **201** | **201** | 201 |
| PUT 根 `dav/flowpage-rootprobe-<ts>.json` | **404** | **404** | 404 |

（附：强制 HTTP/1.1 时 MKCOL 400 `sandbox name is too long`——目录名过长触发坚果云命名长度限制，与本诊断无关；默认 HTTP/2 路径正常。）

**判读（决定性）**：**两台设备用自身网络 raw 写出 201，与主机 curl 一致；而 app round 返回 403 PERMISSION_DENIED** ⇒ **非设备网络出口问题；初判为 app 同步请求逻辑与 raw 不同**。
> 该“app 请求逻辑”归因已由 §10 的本机 JVM 生产 client 全流程复现修正：同一套生产 client 组件在本机全 2xx，请求构造逻辑经验证正确；403 更可能是**设备运行时/网络栈或 app 在设备上的连接配置差异**，需设备侧定位，不再臆测 app 代码逻辑。

**app round 实测**：`RealSyncEngineDeviceTest`（生产 SyncEngine）设备 A：verify SUCCESS → round `Failure(PERMISSION_DENIED 403)`（见 §3）。

**局限（如实）**：本轮尝试对 app 每请求打印 `method+url+status`（临时日志，**已回退不提交**）以精确对比 raw；但因 **设备 A 无线掉线（192.168.8.172 不可达，10060）+ 设备 B androidTest 无线安装卡死超时**，未在本次捕获 app 侧逐请求 URL/status。

**下步（需网络稳定）**：在 `OkHttpWebDavClient.perform` 临时打印每请求 `method+完整URL+status`，重跑 `RealSyncEngineDeviceTest`，与上表逐条对比，重点核查：`config.baseUrl` 归一化、`baseUrl.resolve("$collection/")` / `resolveResource(relativePath)` 子路径拼接、`OriginAuthPolicy.mayAttachAuthorization` 是否误剥离 Authorization、app `ensureCollection`/`list` 目标集合名。定位后修正 app 逻辑再重试生产 syncEngine 写入，打通后再做双端。

> 另：§5 缺口(1) `authorizedConnections` 未接线**已在本分支修复**（`AppContainer.localData` 注入，见 §5/§8/§10），`saveBookmark` 自动入 outbox。

**当前状态**：设备网络/账号**可写（raw 201 已证，非服务端/账号问题）**；本机生产 client 全流程复现全 2xx（见 §10）⇒ app 请求构造逻辑正确，403 属**设备特有（运行时/网络栈/设备侧连接配置）**；双端双向/删除恢复/冲突/快照 opt-in/B-03/位置 = **N**（不捏造，待设备侧定位后补测）。

## 10. 本机 JVM 生产 client 全流程复现（决定性，修正 §9 归因）

新增 `RealWebDavClientReproTest`（`app/src/test`，**纯 JVM**；仅 `-Drealsync=true` 运行，否则 JUnit Assume-skip，常规构建/门禁不受影响）：用**生产** `OkHttpWebDavClient` + `OkHttpTransport.create(HttpTransportConfig, baseUrl)` + 自写内存 fake `CredentialStore`（不依赖 Android Keystore），对真实 `https://dav.jianguoyun.com/dav/` 走完整流程。凭据运行时读本地文件、仅存内存并进 Authorization 头，**不打印/不入库/不硬编码**；每步打印 method+完整URL+status+body(≤200，脱敏)。

实测（本机 JVM，2026-12-26，生产 client，account 长度 20；`RealWebDavClientReproTest` 运行 `tests=1 skipped=0 failures=0`，下表为其逐行打印摘要）：

| 步骤 | 方法 + URL | status | 结果 |
|---|---|---|---|
| 1 verify | PROPFIND `https://dav.jianguoyun.com/dav/` | **207** | SUCCESS |
| 2 ensureCollection | MKCOL `https://dav.jianguoyun.com/dav/bookmarks/` | **201** | SUCCESS |
| 3 create | PUT `.../dav/bookmarks/probe-<ts>.json`（If-None-Match: *） | **201** | SUCCESS（响应无 ETag → etag=null） |
| 4 get | GET `.../dav/bookmarks/probe-<ts>.json` | **200** | SUCCESS（body=写入内容，补获 ETag） |
| 5 update | PUT `.../dav/bookmarks/probe-<ts>.json`（If-Match=ETag） | **204** | SUCCESS |
| 6 delete | DELETE `.../dav/bookmarks/probe-<ts>.json`（If-Match=ETag） | **204** | SUCCESS |

**复现结论（决定性）**：本机用**与 app round 完全相同的生产 client 组件**，全流程 207/201/201/200/204/204 成功，**无法复现 403**。据此：
- **app 的请求构造逻辑（方法、`baseUrl.resolve` 子路径拼接、`If-None-Match`/`If-Match` 条件头、`OriginAuthPolicy` 同源 Authorization、Basic Auth）经本机生产 client 验证正确**，无需修正的 app 请求逻辑 bug（§9 原“app 请求逻辑问题”归因据此修正）。
- 设备 app round 403 属 **设备特有**：结合 §9 设备 raw 201（设备网络出口可写），差异只能位于“设备上 app round 的运行时/配置”——例如 app 在设备保存的连接 endpoint（尾斜杠/路径）或账号/凭据与探针不同、设备进程网络栈行为；需设备恢复后在设备侧带日志逐请求对比定位，**不再臆测 app 代码逻辑**。
- 附带发现（非 403 根因，备查）：坚果云 `PUT` create 成功时**不回 ETag**（响应无 ETag 头）→ 生产 `create()` 的 `RemoteWriteAck.etag=null`；`update` 依赖 `If-Match`，必须先 `get` 补获 ETag（本机第 4 步即如此）。同步层若用 create 返回的 null etag 直接 update 会走 CONDITION_CONFLICT——已知限制。

真机双端（双向编辑/删除恢复/冲突 LWW/快照 opt-in/B-03 字段/位置隔离）仍为 **N**（设备离线，待设备侧定位后补测）。

> 凭据清理：本机测试凭据仅运行时读入内存、进程结束释放，无文件残留；设备侧凭据上轮已 run-as 清理 leftover=0。
## 11. 设备侧 app round 逐请求实测与根因（决定性修复）

> **本 §11 修正 §10 的“设备特有”结论**：拿到 app round 逐请求日志后确认根因是 **app `list()` 逻辑缺陷（对集合自身目录发 GET）**，非设备网络问题。§10 本机复现“全 2xx”是因为**测试未覆盖 list+downloadPhase**，故未被触发。

在 `OkHttpWebDavClient.perform` 增加**默认关闭**的逐请求诊断 sink（`companion var diagnosticSink: ((String)->Unit)? = null`；由 `RealSyncEngineDeviceTest` 的 `@Before/@After` 临时开启/复位到 logcat tag `FP-WEBDAV-DIAG`，不污染常规门禁）。设备 A（OnePlus PJE110 / API34）跑生产 `RealSyncEngineDeviceTest`，`adb logcat -s FP-WEBDAV-DIAG` 抓到的 **app round 实际逐请求**（2026-12-26）：

修复前（复现 403，`sync round must succeed: Failure(PERMISSION_DENIED)`）：

| # | method + 完整 URL | status | 备注 |
|---|---|---|---|
| 1 | PROPFIND `https://dav.jianguoyun.com/dav/` | 207 | verify |
| 2 | MKCOL `.../dav/bookmarks/` `.../folders/` `.../tags/` `.../tombstones/` | 201 ×4 | provision |
| 3 | PROPFIND `.../dav/folders/` | 207 | list folders |
| 4 | **GET `.../dav/folders/`** | **403** | `OperationNotAllowed`（对**集合目录** GET） |

**根因**：`OkHttpWebDavClient.list()` 把 PROPFIND Depth:1 返回的**集合自身目录条目**（href 以 `/` 结尾，如 `/dav/folders/`）也作为可拉取资源返回；`SyncRoundExecutor.downloadPhase` 对每个 stat 发 `client.get`，对目录 GET 被坚果云以 `403 OperationNotAllowed` 拒绝 → 整轮 fatal。

**修复**：`list()` 仅返回 `.json` 文件资源（排除目录 / 集合自身条目）；新增单测 `OkHttpWebDavClientTest.listExcludesCollectionSelfDirectoryEntry`（PROPFIND 含 self 目录 + `a.json` → 只返回 `a.json`）。

修复后 app round 实测（单端写入打通，`OK (1 test)`）：

| # | method + 完整 URL | status |
|---|---|---|
| 1 | PROPFIND `/dav/` | 207 |
| 2 | MKCOL `bookmarks/` `folders/` `tags/` `tombstones/` | 201 ×4 |
| 3 | PROPFIND `.../folders/` | 207（不再 GET 目录） |
| 4 | PROPFIND `.../bookmarks/` | 207 |
| 5 | **PUT `.../bookmarks/<id>.json`** | **201**（上传成功） |
| 6 | GET `.../bookmarks/<id>.json` | 200（learnEtag，PUT 不回 ETag） |
| 7 | GET `.../bookmarks/<id>.json` | 200（存在性断言） |

**跨端 A→B**：设备 A 生产 round 上传的 `bookmarks/<id>.json`，由设备 B（HUAWEI ART-AL00x / API29，同一坚果云账号）跑 `RealSyncPullDeviceTest` 成功拉入本地库（`succeeded>=1, failed=0, localBookmarksAfter>0`，`OK (1 test)`）。反向 B→A 走同一 list/download/upload 代码路径，本轮未单独重跑（时间有界）。

**凭据清理**：设备 A/B 均 run-as 注入、本节结束删除 `files/jianguoyun_dev.txt` 与 tmp（不打印）。
**范围界定（如实）**：本轮修复打通的是**单端生产写入（PUT 201）+ 双端 A→B 拉取**（最小跨端可见）。双端**全量语义**（双向编辑、删除/恢复、冲突 LWW、快照 opt-in、B-03 真实请求体、阅读位置隔离）**修复后未逐项重跑 → 仍 N**，不得以本轮最小打通冒充全量达标；同一 list/download/upload 代码路径已由 A→B 覆盖，完整语义待设备稳定重跑补测。