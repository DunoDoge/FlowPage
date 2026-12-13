# Proposal

## Why

快照与阅读位置被 ADR-0003 一并定为「永不同步」，但代价是正文快照只存在于抓取它的那台设备：换机、清数据或多设备并用时，收藏还在、正文全丢，只能逐条手动重抓（TODO.md 高优先级第 2 条）。阅读位置同步价值有限（块索引在新设备上无锚点），而**快照同步**是数据可迁移性的主要缺口——用户已确认方向：opt-in 快照同步，位置维持本地。

## What Changes

- 新增「同步正文快照」开关（同步页，WebDAV 配置区内，默认关）：开启后同步轮增加快照上传阶段与远端快照索引维护；关闭即恢复现状（零快照流量）。
- 远端布局新增 `FlowPage/v1/snapshots/<bookmarkId>.txt`：每书签一个文件，内容与本地快照同格式（`FLOWPAGE-ARTICLE-4`），逐文件 ETag 支持增量。
- 上传按本地台账（size+mtime）增量：新抓取或内容变化的快照才 PUT；成功记台账，失败计入同步报告（复用既有重试/限流/熔断链路）。
- 拉取按需（lazy）：同步轮只做一次目录 PROPFIND 维护「远端快照索引」（本机 `sync_state` 表，现成未用）；打开无本地快照的书签时才 GET 落盘并进入阅读。本地已有快照不拉取覆盖（快照是派生数据，本地优先）。
- 墓碑处理阶段（彻底删除/过期清理/清空）在开关开启时同步删除远端 `snapshots/<id>.txt`，与既有 `items/<id>.json` 删除同轮完成。
- 阅读位置（`flowpage_reader`）维持本地不同步——ADR-0003 的该半部分继续有效。
- 新增 ADR-0009：supersede ADR-0003 的快照半部分，保留位置半部分。

## Capabilities

### New Capabilities
- `snapshot-sync`: 正文快照选择性同步的完整行为契约——opt-in 开关、增量上传、远端索引与按需拉取、本地优先冲突规则、墓碑清理、位置不出本机。

### Modified Capabilities

（无——`webdav-sync` 规格的 Purpose 明确排除记录 schema 与远端布局（「传输层可靠性」域），本变更不修改其任何 Requirement；记录 schema、远端布局与快照策略全部收敛在新能力 `snapshot-sync` 内。）

## Impact

- 传输层：`entry/src/main/ets/core/sync/WebDavTransport.ets` 新增 snapshots 目录方法（MKCOL / PUT / GET / DELETE / PROPFIND）；`SyncTransport.ets` 接口同步扩展。
- 引擎：`entry/src/main/ets/core/sync/SyncEngine.ets` 新增快照上传阶段（书签阶段后、墓碑阶段前）与远端索引维护；墓碑两处阶段补远端快照删除。
- 状态表：启用现成未用的 `sync_state`（key/value）存上传台账与远端索引，无书签表 schema 变更、无 `SyncRecord` 字段变更。
- 仓库：`entry/src/main/ets/repository/FlowRepository.ets` 打开链路（`loadArticle`）接按需拉取；快照 IO 沿用 `SnapshotStore`。
- UI：`SyncPage` 新增开关（默认关）；下载中可感知（阅读 loading 态复用）。
- 文档：新增 `docs/adr/0009-*.md` supersede ADR-0003 快照半部分。
- 交叉依赖：若 `body-search` 先落地，快照拉取落盘成为第三个快照写入点，必须同挂正文索引维护（任务中显式列出）。
- 无新权限（复用 INTERNET）；无第三方依赖。
