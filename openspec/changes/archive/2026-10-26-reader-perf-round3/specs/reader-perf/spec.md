# Spec Delta

## Purpose

定义阅读页（`ReaderView` / `ReadingShell`）第三轮性能优化的行为契约：超大页基线的测量口径、首屏布局与页面切换拆解的耗时目标及不可破坏的既有阅读行为、搜索与元数据抽取的线程外移与回退语义、阅读栈内存裁剪的不变量，以及每项改动单独验证的验收门禁。性能为努力目标，未达标时 MUST 以真实实测数据与原因分析交付，MUST NOT 虚报或猜测。

## ADDED Requirements

### Requirement: leaf500 超大页基线测量

系统 SHALL 在任何功能代码改动（仅临时探针）之前完成 leaf500（312 KB / 1,999 块）基线测量：1/5/10 次下钻的 click→layoutDone、上一页拆解/网络/抽取/布局阶段拆分（20 ms 心跳法）、VmRSS、`uitest dumpLayout` 节点数；并 SHALL 核验分窗首屏仅挂 `INITIAL_BLOCKS`、滚底扩窗、目录/搜索命中/位置恢复到窗口外（含接近第 1,999 块的尾部恢复）行为，数据写入 `docs/records/05-browser-link-reading.md` §6。

#### Scenario: 下钻基线采集

- **WHEN** 工作区 clean 于 `6f460b0`、perfweb 已启动且端口转发生效，从书签「性能页 1」或深链进入 leaf500 并下钻 1/5/10 次
- **THEN** 产出每次的 click→layoutDone、拆解/网络/抽取/布局拆分、VmRSS、dumpLayout 节点数并落档

#### Scenario: 分窗行为核验

- **WHEN** leaf500 首屏 1,999 块仅挂载首窗块数，滚动到已渲染底部、点目录/搜索命中/恢复到窗口外位置
- **THEN** 扩窗、`pendingJumpIndex` 分批推进与 10×200 ms 重试均正常；若位置恢复重试上限不足（目标块接近 1,999），MUST 记录为数据并据此决定是否调整参数

### Requirement: INITIAL_BLOCKS 数据驱动调整

系统 MUST 仅在基线数据支持时调整 `INITIAL_BLOCKS`（或相关窗口参数）并单独复测；数据不支持时 MUST 保持 200 并记录结论。

#### Scenario: 数据支持时调窗

- **WHEN** 基线数据显示当前 `INITIAL_BLOCKS` 在超大页有明显劣化
- **THEN** 仅调整窗口参数并单独复测首屏、恢复到尾部块、滚底扩窗，把 After 数据补入记录

#### Scenario: 数据不支持时保持

- **WHEN** 基线数据未显示窗口参数劣化
- **THEN** 保持 `INITIAL_BLOCKS=200` 并记录结论，跳过改动

### Requirement: 首屏布局耗时目标

系统 SHALL 通过 LazyForEach 或「更小首窗 + 骨架」（按数据择优，本轮路线见 design D1）把 leaf100 单次下钻的布局阶段中位数压向 ≤300 ms，并 MUST NOT 破坏目录、进度、位置恢复（含窗口外块）、搜索命中、链接点击、「收藏这一页」任一既有行为；MUST 给出同口径 Before/After。

#### Scenario: leaf100 布局中位数

- **WHEN** 在 leaf100 专注阅读页点击「下一页链接」
- **THEN** 布局阶段中位数 ≤300 ms（未达标则如实给出 After 数据与未达标原因分析）

#### Scenario: 六项行为零回归

- **WHEN** 引入更小首窗或骨架后用户快速连续点击链接
- **THEN** 不出现目录跳转错误、进度估算错误、位置恢复失败、搜索命中丢失、链接 Span 不可点、「收藏这一页」丢失等回归

#### Scenario: 超大页同口径测量

- **WHEN** 在 leaf500（1,999 块）上以同步骤下钻
- **THEN** 同样测量并记录首屏布局 Before/After，超大页上的收益/劣化如实报告

### Requirement: 页面切换拆解耗时目标

系统 SHALL 通过 ReaderView/Scroll 复用或延迟销毁（本轮路线见 design D2）把上一页拆解耗时压向 ≤150 ms，并 MUST 复测 pop/back 行为与 20 层 VmRSS 无回退；MUST 给出同口径 Before/After。

#### Scenario: 拆解心跳 ≤150 ms

- **WHEN** 在 leaf100 下钻链路点击「下一页链接」
- **THEN** 上一页拆解/首帧的心跳单独观测间隔 ≤150 ms（未达标则如实报告）

#### Scenario: 20 层 pop 内存无回退

- **WHEN** 20 层阅读栈（根页 + 19 层）逐层 pop 返回到根页
- **THEN** 每层内容/滚动位置正确恢复，无白屏、错层或残留；VmRSS 不高于改动前水平

#### Scenario: 快速 push/pop 无泄漏

- **WHEN** 延迟销毁/复用方案上线后快速 push/pop 交替操作
- **THEN** 无泄漏迹象（VmRSS 稳定、节点数不累积）

### Requirement: 搜索与元数据抽取移出 UI 线程

系统 SHALL 将阅读页搜索迁移到 taskpool（`@Concurrent` + 超时 + 同步回退，命中集合与现状同步循环严格等价），随后 SHALL 将 `applyMetadata()` 的正文抽取迁移到 taskpool；两项均 MUST 有 20 ms 心跳测量数据。原半成品 `ReaderSearch*` 文件已删除，MUST NOT 复活旧实现。

#### Scenario: 搜索 taskpool 化

- **WHEN** 在 leaf500 页输入搜索词
- **THEN** 心跳最大间隔显著小于同步循环基线（数据成表），命中列表与跳转行为不变

#### Scenario: 回退语义

- **WHEN** taskpool 初始化失败/超时/返回异常时执行搜索
- **THEN** 回退主线程同步搜索，功能不丢，且回退有日志可查

#### Scenario: applyMetadata off-thread

- **WHEN** 收藏临时页/保存新书签触发 `applyMetadata` 抽取大页面
- **THEN** 主线程心跳无长阻塞，元数据与快照写入结果与改造前一致

#### Scenario: 新增用例计数同步

- **WHEN** 新增搜索 taskpool 用例并在设备端执行
- **THEN** 用例总数按新增数同步更新（119 → N）

### Requirement: pop 裁剪非可见层 ArticleDocument（延伸）

系统 SHOULD 在 pop 后裁剪非可见层 `ArticleDocument` 为紧凑结构以降低 20 层 VmRSS，并给出 Before/After；未做则 MUST 在记录文档中明确标注未做或降级理由。

#### Scenario: 内存下降

- **WHEN** 20 层阅读栈执行裁剪策略
- **THEN** VmRSS 较基线下降且数值成表记录

#### Scenario: pop 回已裁剪层内容完整

- **WHEN** 裁剪仅作用于非可见层、pop 回到已裁剪层（或方案选择直接丢弃）
- **THEN** 内容完整可读；若直接丢弃，pop 行为与现有一致，不出现错误渲染

### Requirement: 逐项单独验证与门禁

系统 MUST 对每一项改动单独验证（一次只改一项），验收门禁为：`hvigorw assembleHap` 成功、`codelinter` 0 error / 0 warn（允许既有 startIcon 建议）、设备端测试全通过且新增用例计入总数。

#### Scenario: 单项门禁

- **WHEN** 完成一项改动
- **THEN** 单独构建成功、静态检查达标、设备端套件全通过后，才进入下一项

### Requirement: 文档同步

系统 MUST 同步更新：`docs/records/05-browser-link-reading.md` §6（本轮全部数据）、`docs/wiki/02-ui-layer.md`、`docs/wiki/03-data-layer.md`、`AGENTS.md` 性能约束段；新增走查项补 `docs/quality/01-walkthrough-checklist.md`。

#### Scenario: 数据与数字落档

- **WHEN** 本轮各项数据定稿
- **THEN** Before/After 表、未测项说明、用例总数在全部相关文档同步更新

### Requirement: 清理与工程约束

系统 MUST 在测完后删除全部临时 hilog/探针/临时文件（`git status` 仅剩正式改动）；全程 MUST NOT commit / push；MUST NOT 新增第三方依赖，MUST NOT 改 RDB schema、权限、`main_pages.json`；MUST 遵守 ArkTS 严格子集（禁 `any` / `as` 断言 / 结构化类型 / 动态属性访问，`@Concurrent` 只传可序列化参数）。

#### Scenario: 探针删净

- **WHEN** 进入最终验收门禁前
- **THEN** `grep -rn PERF entry/src/main` 零残留，`git status` 仅剩正式改动

#### Scenario: 约束遵守

- **WHEN** 实施任一项改动
- **THEN** 未新增依赖、未改 schema/权限/`main_pages.json`、未 commit/push，ArkTS 严格子集检查通过