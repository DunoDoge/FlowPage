# §13.2 双端真实同步验收（矩阵 B-03 / 同步组）

> **设备：模拟器 Pixel_Tablet（API 36，`-gpu swiftshader_indirect`）——如实为非真机**。双 emulator 本轮降级为**单 emulator**（Pixel_10 未起，资源/环境限制）。
> **凭据安全**：运行时仅从设备私有 `filesDir/jianguoyun_dev.txt` 读取（经 `adb push /data/local/tmp` + `run-as cp` 注入，**全程不回显内容**），测试内以 `KeystoreCredentialStore` 加密保存；结束后 `run-as rm` 删除设备文件 + `/data/local/tmp` 删除 + 测试内 `keystore.clear`，**设备残留=0**。本文件/任何日志/仓库/提交/对话均不含凭据内容。
> 平台：仅 Android。口径：不可行子项**如实 N**，不捏造。

## 1. 连接与环境结论（关键）

- 采用**现成真实服务设备测试** `com.dunodoge.flowpage.core.sync.JianguoYunRealServiceDeviceTest`（真实 `OkHttpWebDavClient` + 真实 Keystore，针对 `https://dav.jianguoyun.com/dav/`）。
- 凭据已成功注入（`injected count=1`）且测试**真实执行**（非跳过），结果：
  - **FAIL：`device verify must succeed against real server: Failure(error=AppError(code=OFFLINE, operation=SYNC, retryable=true))`**
  - 即**本 emulator 无法出网访问真实坚果云 WebDAV（OFFLINE）**——**环境/网络限制，非产品缺陷**。
- 因此：真实远端双向同步在本环境**不可达**，下述双端场景全部 **N（未执行，不捏造）**；请求计数/version/outbox 因连接未建立（verify 阶段即 OFFLINE）**无法取得有效数值**（记录为不可得，非 0 战绩）。

## 2. 逐项结果

| # | 场景 | 结果 | 说明 |
|---|---|---|---|
| 1 | 双向编辑（A 新增/改标题→A 同步→B 同步可见；反向同理） | **N** | 真实远端 OFFLINE（emulator 无法出网）+ 无双 emulator 完整 harness；未执行，不捏造 |
| 2 | 删除/恢复（A 软删→同步→B 见回收站；A 恢复→同步→B 见恢复） | **N** | 同上（真实远端不可达） |
| 3 | 冲突 LWW（两端并发改同一条→同步→收敛无重复/复活） | **N** | 真实远端不可达；412/条件写在单设备真实测试中本应验证，但 verify 前置 OFFLINE 失败 |
| 4 | 快照 opt-in（默认关=零快照上传；开启后另一端可见；关闭仅链接/元数据） | **N（真实双端）** | 真实远端不可达；**契约/JVM 级**见 §3 |
| 5 | B-03 批准字段校准（仅批准字段进远端 payload，未批准不入） | **N（真实双端）** | 真实远端不可达；**契约/JVM 级**见 §3（`RemotePayloadWhitelistTest`） |
| 6 | 本机偏好/阅读位置隔离（不同步、不互相覆盖） | **N（真实双端）** | 真实远端不可达；**契约/JVM 级**见 §3（`ReadingPosition*`） |

## 3. 契约 / JVM 级证据（**非双端实测，明确区分**）

以下仅证明“契约/编解码/持久化”层面正确，**不等价于两设备真实远端实测**：

- **B-03 批准字段白名单**：`app/src/test/.../core/database/RemotePayloadWhitelistTest.kt` —— 断言仅批准字段（标题/链接/状态/标签等）进入远端 payload，未批准字段（本机偏好、阅读位置等）不生成远端 payload。
- **条件写/LWW/412 语义**：`app/src/test/.../core/sync/OkHttpWebDavClientTest.kt` —— 条件 PUT/If-Match、412 CONDITION_CONFLICT、LWW 收敛逻辑（JVM）。
- **阅读位置本机隔离**：`app/src/test/.../core/reader/ReadingPositionRecorderTest.kt`、`ReadingPositionResolverTest.kt` —— 阅读位置存本机 `flowpage_reader`，不参与同步。
- **快照默认关**：设置默认 `snapshotStatus=OFF`（design/设置默认），默认无快照上传流量（契约级）。
- 以上均在 Debug/Release 单测（785×2 全绿，见 integration.md）中通过；**但真实双设备端到端同步仍需联网真机按 §2 场景实测**。

## 4. 凭据清理确认

- 设备临时文件 `filesDir/jianguoyun_dev.txt` 已 `run-as rm -f` 删除；`/data/local/tmp/jg_dev.txt` 已删除；测试内 `KeystoreCredentialStore.clear(connectionId)` 清除 Keystore 条目。
- 复核：`run-as … ls files | grep -c jianguoyun` = **0（cleaned）**。
- 本地源文件为用户自有 `C:\Users\pinow\jianguoyun_dev.txt`（未复制到仓库/未回显）；无任何凭据进入文档/日志/提交/对话。

## 5. 门禁

- 本任务**未改生产代码**（仅新增本验收文档），未触发 Debug 门禁；既有 Debug/Release 门禁见 `integration.md`（785/0 ×2、lint 0/18、compliance 全 PASS）。
- 红线：平台中立 CLEAN；`git ls-files` 无敏感/凭据文件；未改封闭集；未删测试/未关 lint。

## 6. 已知限制 / 未验证项（如实）

- **设备为模拟器（非真机）**；且本环境 emulator **出网访问真实坚果云 OFFLINE**，真实远端双向同步无法完成 → §2 全部 N。
- 双 emulator 降级为单 emulator（Pixel_10 未起）。
- 真实双向编辑 / 删除恢复 / 冲突 LWW / 快照 opt-in / 批准字段 / 位置隔离的**两设备端到端实测 = 待真机联网 + 真实凭据环境**（后续 §13.2 真机遗留）；不以上述 JVM/契约测试冒充双端实测。
- 凭据仅运行期内存/Keystore 使用，已清理设备残留；本地源文件由 Owner 保管。