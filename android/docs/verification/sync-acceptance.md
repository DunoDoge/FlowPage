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

> 关键：真机网络/认证 **PASS**；但**服务端对子集合 MKCOL/写返回 403**，双端真实同步场景**不可完成 → 如实 N**（既非 emulator OFFLINE，也不以 JVM 冒充）。

## 5. 本轮发现的生产接线缺口（如实）
1. **`AppContainer.localData.create` 未注入 `authorizedConnections`**（默认 `{ emptyList() }`）→ `saveBookmark` 的 outbox 入队为空（`outboxBefore=0`）→ 生产写路径默认**不会**把本地编辑排入 outbox 推送。**本轮未修复（超范围）**，已记录为产品缺口；为隔离验证写路径，测试内直接植入 1 条 outbox。
2. **`AppContainer.runSyncRound` 未传 `collectionProvisioner`**（默认 null → G1 ensureCollection 被跳过）→ 子集合不创建，PUT 到不存在父集合必失败。**本分支已修复**（`collectionProvisioner = SyncCollectionProvisioner { client.ensureCollection(it) is TransportResult.Success }`），修复后 MKCOL 真实发起（但服务端 403）。

## 6. 凭据清理确认（不显示内容）
两台 `run-as rm -f files/jianguoyun_dev.txt` + `adb shell rm -f /data/local/tmp/jg*.txt`；复核 `ls files|grep -c jianguoyun` = **0 / 0**。未 echo/cat/tee；未入 repo/文档/日志/commit/对话；本地源文件用户自有、未入库。

## 7. 门禁（真跑）
- 本轮**新增 device test + 生产修复（runSyncRound collectionProvisioner）** → Debug 门禁 `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleAndroidTest` → **BUILD SUCCESSFUL；785/0/0/0；lint 0 errors/18 warnings**。
- 红线：平台中立 CLEAN；`git ls-files` 无凭据/构建产物；未改封闭集；未删测试/未关 lint。

## 8. 已知限制 / 未验证项（如实）
- **坚果云对该账号/路径的 WebDAV 写入/MKCOL 返回 403 PERMISSION_DENIED**（真机 verify/读 PASS）；需服务端账号写权限或路径适配（如专用子目录/正式 WebDAV 账号）后补测 → 双端真实同步（双向/删除恢复/冲突/快照 opt-in/B-03/位置）= **N**。
- 生产缺口 (1) `authorizedConnections` 未接线 → outbox 不入队（未修复，已记录）；缺口 (2) collectionProvisioner 缺失（本分支已修复）。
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

**判读（决定性）**：**两台设备用自身网络 raw 写出 201，与主机 curl 一致；而 app round 返回 403 PERMISSION_DENIED** ⇒ **非设备网络出口问题，而是 app 同步请求逻辑问题**（app 的 MKCOL/PUT/PROPFIND 实际 URL/header 与 raw 不同）。

**app round 实测**：`RealSyncEngineDeviceTest`（生产 SyncEngine）设备 A：verify SUCCESS → round `Failure(PERMISSION_DENIED 403)`（见 §3）。

**局限（如实）**：本轮尝试对 app 每请求打印 `method+url+status`（临时日志，**已回退不提交**）以精确对比 raw；但因 **设备 A 无线掉线（192.168.8.172 不可达，10060）+ 设备 B androidTest 无线安装卡死超时**，未在本次捕获 app 侧逐请求 URL/status。

**下步（需网络稳定）**：在 `OkHttpWebDavClient.perform` 临时打印每请求 `method+完整URL+status`，重跑 `RealSyncEngineDeviceTest`，与上表逐条对比，重点核查：`config.baseUrl` 归一化、`baseUrl.resolve("$collection/")` / `resolveResource(relativePath)` 子路径拼接、`OriginAuthPolicy.mayAttachAuthorization` 是否误剥离 Authorization、app `ensureCollection`/`list` 目标集合名。定位后修正 app 逻辑再重试生产 syncEngine 写入，打通后再做双端。

> 另：§5 缺口(1) `authorizedConnections` 未接线（outbox 不入队）仍存（未修复），修 app 请求逻辑后亦需补齐方可端到端推送。

**当前状态**：设备网络/账号**可写（raw 201 已证，非服务端/账号问题）**；**app 同步请求逻辑待修** → 双端双向/删除恢复/冲突/快照 opt-in/B-03/位置 = **N**（不捏造）。