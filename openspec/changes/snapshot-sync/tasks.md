# Tasks

## 1. 传输层与状态宿主

- [ ] 1.1 在 `entry/src/main/ets/core/sync/SyncTransport.ets` 接口与 `entry/src/main/ets/core/sync/WebDavTransport.ets` 实现新增五个 snapshots 方法：`ensureSnapshotsDir`（MKCOL，405 视为已存在）、`putSnapshot(id, content)`、`getSnapshot(id)`、`deleteSnapshot(id)`、`propfindSnapshots()`；远端路径常量 `snapshots/` 与既有 items/folders/tombstones 并列，全部经 `request()` 继承重试/Pacer/熔断；验证：`check_ets_files` + `hvigorw assembleHap` 零 error，走查确认 `WebDavRetryPlanner` 纯逻辑未动。
- [ ] 1.2 新建 `entry/src/main/ets/core/db/SyncStateDao.ets`：`sync_state` KV 表读写（`get(key)` / `set(key, value)` / `delete(key)` / `deleteByPrefix(prefix)`），行式 `snap_ledger:<id>` 与 `snap_remote:<id>` 的写入/查询/前缀清理均走它；验证：设备端 DAO 用例覆盖 put/get 往返、前缀删除不误伤他行。
- [ ] 1.3 组内收尾门禁：对 1.1–1.2 涉及的 `.ets` 跑 `check_ets_files` 与 `hvigorw assembleHap`；验证：两条命令零 error。

## 2. 同步引擎快照阶段

- [ ] 2.1 在 `entry/src/main/ets/core/sync/SyncEngine.ets` 新增快照上传阶段（书签阶段后、墓碑阶段前）：开关开启时扫描 `snapshots/` 目录 → 与 `snap_ledger:` 台账 diff（size + mtime） → 变化/缺失项 `ensureSnapshotsDir` + `putSnapshot` → 成功回写台账，失败计入 `SyncReport`；开关关闭整阶段跳过；验证：设备端引擎用例（fake transport）覆盖「无台账上传并回写」「台账命中零调用」「PUT 失败不回写且报告计数」「开关关零快照调用」。
- [ ] 2.2 在 `entry/src/main/ets/core/sync/SyncEngine.ets` 墓碑两处阶段（:315-332 与 :454-475）补开关开启时的 `deleteSnapshot(id)`，与 `items/<id>.json` 删除同轮；同步清理 `snap_ledger:` / `snap_remote:` 行；验证：设备端用例断言墓碑处理时 fake transport 收到快照删除且状态行被清，开关关闭无该调用。
- [ ] 2.3 在快照上传阶段前加一次 `propfindSnapshots()` 维护 `snap_remote:` 远端索引（新增/变更写行、远端消失删行）；验证：设备端用例覆盖「远端清单写入」「远端文件消失后索引行删除」「开关关闭不 PROPFIND」。
- [ ] 2.4 组内收尾门禁：对第 2 组涉及的 `.ets` 跑 `check_ets_files` 与 `hvigorw assembleHap`；验证：两条命令零 error。

## 3. 按需拉取与开关 UI

- [ ] 3.1 在 `entry/src/main/ets/repository/FlowRepository.ets` 的 `loadArticle` 打开链路接按需拉取：本地快照未果且开关开启且 `snap_remote:` 索引命中 → 异步 `getSnapshot` → `SnapshotStore` 落盘 → 回写 `snap_ledger:` 台账 → `notify()` 重载进入阅读；未命中/失败回落现状（抓取/提取 CTA）并 toast 提示；若 `body-search` 已合入，落盘后同挂 `bookmark_body` 守卫 upsert（未合入则留 `// TODO(body-search)` 标注）；验证：设备端 Repository 用例覆盖「索引命中落盘后可读」「未命中零请求」「下载失败回落且可重试」「开关关零请求」。
- [ ] 3.2 在 `SyncPage` 的 WebDAV 连接配置区新增「同步正文快照」Toggle：preferences 键 `sync_snapshots` 默认 false，附存储体积说明文案；验证：`check_ets_files` + `hvigorw assembleHap` 通过，走查确认默认关闭、开关状态即时持久化。
- [ ] 3.3 组内收尾门禁：对第 3 组涉及的 `.ets` 跑 `check_ets_files` 与 `hvigorw assembleHap`；验证：两条命令零 error。

## 4. ADR 与文档

- [ ] 4.1 新增 `docs/adr/0009-snapshot-opt-in-sync.md`（Context/Decision：opt-in 快照同步、本地优先冲突规则、位置维持本地；supersede ADR-0003 快照半部分并注明分界），`docs/adr/0003-snapshot-local-never-synced.md` 头部加 Superseded-by 链接，`docs/adr/README.md` 索引更新；验证：全量内链 grep 校对（纯文档任务）。

## 5. 集成验证与收口

- [ ] 5.1 全量门禁：`check_ets_files`（本变更全部改动 `.ets`）+ `hvigorw assembleHap` + `codelinter -c code-linter.json5`；验证：error 为 0。
- [ ] 5.2 设备端套件回归：构建 ohosTest HAP 后真机/模拟器跑 `aa test -m entry_test`，新增用例与既有套件全绿；验证：测试运行结果全部通过。
- [ ] 5.3 双端联调验收（可选，需两台设备或一机清数据重装）：开启开关上传 → 清数据重装同账号 → 同步后打开无本地快照书签即得正文；验证：按需拉取路径端到端可用。
- [ ] 5.4 文档收口：`TODO.md` 勾选高优先级第 2 条并注明日期，`docs/wiki/04-sync-and-services.md` 同步协议一节补快照阶段/远端布局/冲突规则事实；验证：全量内链 grep 校对（纯文档任务）。

## Workflow follow-up

- 项目评审满足后归档该变更并校验归档结果；归档时把「快照三写入点（含按需拉取）/远端 snapshots 布局/台账与索引语义/开关」速查事实吸收进 AGENTS.md。
- 与 `body-search` 的落地顺序联动：若本变更先归档，`body-search` 回填任务须把按需拉取落盘点纳入索引维护覆盖面。
