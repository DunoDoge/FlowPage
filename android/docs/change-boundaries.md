# 变更边界与交接契约（Android 底座）

> 状态：草案（P0 契约地基，对应 [tasks.md 第 2.2 项](../../openspec/changes/android-app-foundation/tasks.md)）。
> 平台范围：仅 Android 独立应用（Kotlin / Jetpack Compose / Room / DataStore / OkHttp / Gradle）。
> 待确认项：全文不填具体 SDK 版本、applicationId、签名材料、线格式或 fixture 版本；相关处一律标注「待 B-0x 确认」（B-01～B-11 见 [tasks.md 第 1 组](../../openspec/changes/android-app-foundation/tasks.md)）。

本文冻结 `android-app-foundation` 的交付边界：**底座只交付可验证的最小竖切**，完整收藏/阅读与 AI 能力由后续变更承接。与 [development-workflow.md](development-workflow.md) 配套：本文管「交付什么、交付到哪里为止」，前者管「怎么协作、怎么合并」。

## 1. 目的

- 让后续变更 `android-collection-reader`（完整收藏/整理/阅读）与 `android-ai-companion`（AI 能力）能**直接消费**底座冻结的模型、schema、接口、fixtures、错误模型与已知限制，无需回改底座契约。
- 明确底座**不得提前实现**的范围，防止范围漂移与重复开发。
- 给出跨变更**交接证据清单**，作为底座 RC 交接包与后续变更启动的凭据。

## 2. 底座最小竖切：冻结的交付范围

依据 [proposal.md What Changes](../../openspec/changes/android-app-foundation/proposal.md)、[design.md](../../openspec/changes/android-app-foundation/design.md) 与 [tasks.md](../../openspec/changes/android-app-foundation/tasks.md)，底座交付（并冻结）以下内容：

| 域 | 冻结内容 |
|---|---|
| 工程与构建 | 独立 `android/` Gradle 工程、单一生产 `app` 模块、包分层（`app/feature → core/contracts → core/model` 依赖方向）、Wrapper、依赖版本目录与锁定、debug/release 变体与发布门禁 |
| 应用外壳 | 单 Activity、Navigation Compose 三一级目的地（收藏/同步/设置）、状态保存恢复、系统返回、系统分享收发、按操作权限、无障碍与字体放大适配 |
| 设计系统 | `AppColorTokens` / `AppTypographyTokens` / `AppSpacingTokens` / `AppShapeTokens` / `AppFeedbackTokens` 语义 tokens 与通用组件（明暗主题同一语义集） |
| 本地事实源 | Room schema（Bookmark/Folder/Tag/BookmarkTag/ArticleSnapshot 元数据/ReadingPosition/OperationReceipt/Outbox/同步表）、DAO、Paging 查询、显式 migration、schema 导出、禁止破坏性回退 |
| 本机偏好 | Preferences DataStore 类型化 key（唯一事实存储边界以 B-02 为准，禁止双写） |
| 统一写入 | `LibraryWriteCoordinator` + 写入来源枚举 + 独立 `OperationReceipt` 幂等 + Outbox 初始 schema；本地写与远端回写共用约束 |
| 本地能力 | 书签新增/授权编辑/移动/标签替换/去重/删除恢复、文件夹树与迟到归属容忍、快照/缓存/阅读位置生命周期（最小） |
| 同步 | 坚果云首个认证服务、Android Keystore 凭据、WebDAV 传输与版本化线格式、持久化 outbox、前台 single-flight 同步状态机、增量对账/条件写/整记录 LWW 冲突/墓碑/快照同步（默认关闭） |
| 诊断与验收 | 固定事件码本地诊断（四字段、无上传）、千条性能与支持设备验收、发布门禁（许可/签名/敏感诊断校验） |
| 最小竖切 | 无网络冷启动 → 新增 → 列表 → 详情 → 整理 → 删除恢复 → 重启的完整离线路径可复现验证 |

冻结的含义：后续变更消费上述内容，**修改底座契约须走契约变更流程**（见 [development-workflow.md §6](development-workflow.md)），不得就地分叉。

## 3. 后续变更的输入契约边界

后续变更**只能消费、不得回改**以下冻结基线（修改须走契约变更流程）。

### 3.1 `android-collection-reader`（完整收藏/整理/阅读）输入契约

- **模型**：`core/model` 的 `Bookmark` / `Folder` / `Tag` / `BookmarkTag` / `ArticleSnapshot` 元数据 / `ReadingPosition` 及强类型 ID、`VersionStamp`、删除语义与敏感字段本机边界。
- **持久层**：Room schema 与 migration 基线、Paging 查询接口、只读查询结果契约。
- **写入契约**：`LibraryWriteCoordinator`、`OperationReceipt` 幂等原结果语义、`SaveBookmarkOutcome`（含 `Created` / `Existing`）。
- **Repository 接口**：`LibraryRepository` / `SettingsRepository`（稳定、需双方评审）与生产语义 fake。
- **快照与阅读位置**：`SnapshotStore`（实验接口，阅读扩展消费；缺失/损坏可降级、不删书签）、阅读位置本机恢复语义。
- **错误模型**：`AppResult` / `AppError` / 封闭错误码 / sealed UI 状态。
- **fixtures**：版本化 golden fixtures 与期望结果。

### 3.2 `android-ai-companion`（AI 能力）输入契约

- **稳定模型与错误模型**：复用 3.1 的模型与 `AppResult` / `AppError`，不另立平行 DTO。
- **快照/阅读位置基线**：以底座快照格式与阅读位置本机契约为输入（AI 的算法、fake 与页面在此基线上并行，不等全部非相关功能完成）。
- **固定 fixtures**：以底座冻结的 golden fixtures 与非模型基线做评测输入。
- **边界**：AI 能力不得要求底座为其改动线格式或模型；需要新增可选字段时按「严格核心 + 容忍未知扩展」的版本化策略演进（[design.md D12](../../openspec/changes/android-app-foundation/design.md)）。

### 3.3 变更衔接顺序

共享契约冻结 + 最小竖切验收后，后续变更方可并行开发；但最终发布必须逐级消费前序 RC：**底座契约冻结 + 离线竖切验收 → 收藏阅读开发 → 底座 RC 交接 → 收藏阅读 RC → AI RC**。具体里程碑依赖见 [tasks.md 第 0 组](../../openspec/changes/android-app-foundation/tasks.md)。AI 的算法/fake/页面可在收藏阅读的契约与快照/位置基线就绪后启动。

## 4. 不得提前实现的范围

依据 [proposal.md 非目标](../../openspec/changes/android-app-foundation/proposal.md) 与 [design.md Non-Goals](../../openspec/changes/android-app-foundation/design.md)，底座**不得**提前实现：

- 完整业务页面（完整收藏管理、整理、阅读交互）——由 `android-collection-reader` 承接。
- 生成式问答或自动化智能体等 AI 能力——由 `android-ai-companion` 承接。
- 引入付费模型作为运行前提。
- 后台自动同步、定时轮询、后台调度或后台服务替代前台触发边界。
- 字段级合并、端到端内容加密。
- 承诺未实测过的 WebDAV 服务商兼容性。
- 在契约确认前固定依赖版本、远程字段线格式或签名参数。
- 修改仓库既有非 Android 工程及其文档或既有能力规格。
- 用多进程服务、复杂事件总线或过早的 Gradle 多模块拆分解决当前规模问题。

## 5. 对齐三份规格（底座职责追踪锚点）

底座交付必须完整覆盖下列三份能力规格的全部 Requirement，逐项追踪到实现/测试/证据（tasks §16.3、§2.2 验证）。三份规格均属于本变更，**不属于**后续变更。

### 5.1 `android-app-shell`

来源：[spec.md](../../openspec/changes/android-app-foundation/specs/android-app-shell/spec.md)

独立应用离线启动、一级目的地导航、Android 返回层级、语义设计 tokens 一致性、正常内容状态、空状态区分与引导、错误状态可恢复、离线状态不阻塞本地任务、接收 Android 系统分享、发起 Android 系统分享、权限按操作请求、权限拒绝后的功能降级、无障碍语义与焦点、触控目标可命中、系统字体放大适配、Android 兼容性基线、生命周期状态恢复、千条首屏与滚动性能。

### 5.2 `android-local-library`

来源：[spec.md](../../openspec/changes/android-app-foundation/specs/android-local-library/spec.md)

本地数据库为唯一事实源、统一写入语义、多记录写入原子性、写入后跨界面一致刷新、规范化链接去重、文件夹树与书签归属、同父文件夹名称唯一、文件夹禁止循环归属、标签多对多关联与去重、本机设置持久化、正文快照缺失降级、缓存清理保护用户数据、阅读位置本机恢复、离线写入即时生效、回收站保留与恢复、彻底删除清理派生数据、当前详情随事实源消失腾空、迟到文件夹引用容忍、千条本地读写性能。

### 5.3 `android-webdav-sync`

来源：[spec.md](../../openspec/changes/android-app-foundation/specs/android-webdav-sync/spec.md)

坚果云作为首个认证服务、连接验证结果真实、Android Keystore 保护凭据、明示内容未采用 E2EE、授权收藏元数据纳入双向对账、手动同步立即可见、自动同步仅限前台、离线 outbox 持久化、outbox 按确认完成、同步连接状态分类、连接状态与本地数据隔离、ETag 与 rev 增量对账、远端写入采用条件写、冲突按整记录 LWW 收敛、冲突记录本机可查询、墓碑防止删除后复活、同步结果如实报告、瞬时失败有界重试、认证失败停止写入且不重试、持续限流降速与早停、正文快照同步默认关闭、正文快照增量上传、正文快照本地优先、阅读位置不参与同步、本地匿名诊断、千条同步性能与增量验收。

## 6. 交接证据清单（跨变更交接包）

依据 [tasks.md §16.4](../../openspec/changes/android-app-foundation/tasks.md)，底座 RC 交接须向后续变更冻结并移交：

- [ ] **接口基线**：`android/docs/contracts.md` 与接口基线清单（`core/contracts` 签名与后置条件）。
- [ ] **模型基线**：`core/model` 强类型模型与字段本机边界说明。
- [ ] **收据语义**：`OperationReceipt` schema 与幂等原结果语义。
- [ ] **持久层**：Room schema 导出、migration 基线、Paging 查询契约。
- [ ] **fixtures**：版本化 golden fixtures 与期望结果、版本记录（受 B-05/B-06 约束）。
- [ ] **错误模型**：`AppResult` / `AppError` / 封闭错误码映射说明。
- [ ] **构建与产物**：构建哈希、APK/AAB 哈希与渠道产物一致性记录。
- [ ] **已知限制**：未实测服务商边界、未支持能力、限制与降级声明。
- [ ] **验收证据**：三份规格 RC 追踪矩阵、全量验收报告、双方与发布签字记录。
- [ ] **回滚责任**：回滚手册与责任确认（不以下降版本或删远端数据回滚）。
- [ ] **发布合规**：依赖许可清单、隐私说明、停止分发/前向修复说明。

底座 RC 之后，底座只接受**前向修复**（只修后续集成发现的底座阻塞缺陷），不再新增功能（tasks 里程碑 M4/M5）。

## 7. 待确认项

以下决策在本文均以「待 B-0x 确认」占位，未确认前不写入任何假定值；确认后同步更新本文与相关契约（不夹带实现、不预选答案）：

| 编号 | 待确认内容（摘要） |
|---|---|
| B-01 | minSdk/targetSdk/compileSdk、JDK/AGP/Kotlin 兼容基线、首发与设备矩阵、千条基准设备 |
| B-02 | 本机设置的事实存储边界（DataStore 与 Room 的唯一权威与单写者） |
| B-03 | applicationId、应用名、图标、versionCode/versionName、签名责任人与注入方式 |
| B-04 | 双向编辑授权字段清单、可同步变更范围与授权粒度 |
| B-05 | golden fixtures 正式版本（schemaVersion、rev/时间/writerId、资源布局、JSON 字段、URL 规范化、nameKey、快照格式） |
| B-06 | 文件夹删除语义、回收站重名、恢复无效归属、墓碑保留期限 |
| B-07 | 连接切换的旧 outbox 展示、初始授权、换账号与重新授权流程 |
| B-08 | 坚果云测试账号/服务地址、第二台验证机、受控 WebDAV 与条件写实测 |
| B-09 | 依赖许可 allowlist、隐私责任人与发布检查签字人 |
| B-10 | 备份/设备迁移范围（数据库/快照/偏好边界，凭据密文排除） |
| B-11 | OperationReceipt 保留时长、前台分批清理额度与结果 DTO 兼容范围 |

完整条目见 [tasks.md 第 1 组](../../openspec/changes/android-app-foundation/tasks.md) 与 [proposal.md 开放问题](../../openspec/changes/android-app-foundation/proposal.md)。

## 8. 文档自检

本文与配套文本文档在合入前必须完成两项自检，结果随任务验证证据记录（由成员B 主持）：

- **全量 Markdown 内链检查**：遍历仓库内全部 Markdown 的相对链接，逐一验证目标文件真实存在，不遗留死链或指向未创建文件的链接。
- **禁用词 grep**：对文档正文与示例执行平台术语扫描，确保全文仅描述 Android 独立应用，不出现其它移动平台的框架、构建工具、包格式或运行时组件名称。