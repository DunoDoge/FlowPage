# Proposal

## Why

在已完成的分窗挂载（`INITIAL_BLOCKS=200` / `BLOCK_BATCH=200`）与 taskpool 抽取（上一轮）之上，阅读页仍有可感知的主线程阻塞：单次「点击链接→新页可读」中布局阶段占 356–515 ms、上一页拆解占 265–277 ms，是连续阅读跟手性最大的两个阻塞段；超大页（leaf500，312 KB / 1,999 块）此前「修复后未复测」，缺少可比基线；阅读页搜索仍在 UI 线程同步全量循环（1,999 块上明显卡顿），`applyMetadata()` 是仅剩的同步抽取热点；20 层全活阅读栈每层保留完整 `ArticleDocument` 对象图，是已知内存大头。本变更以「先测量、再修改、逐项验证」推进第三轮性能优化，每项给出同口径 Before/After，未测部分如实标注。

## What Changes

- **S1 · leaf500 基线**：在任何功能改动前，用临时探针建立 leaf500（1,999 块）1/5/10 次下钻基线——click→layoutDone、拆解/网络/抽取/布局阶段拆分（20 ms 心跳法）、VmRSS、`uitest dumpLayout` 节点数，并核验分窗首屏/扩窗/目录/搜索/位置恢复行为；据数据决定是否调整 `INITIAL_BLOCKS`。
- **S2 · 首屏布局 ≤300 ms**：评估 LazyForEach 与「更小首窗 + 骨架」两条路线，按数据择优把 leaf100 单次下钻布局阶段中位数压向 ≤300 ms，且不破坏目录、进度、位置恢复（含窗口外块）、搜索命中、链接点击、「收藏这一页」任一既有行为。
- **S3 · 切换拆解 ≤150 ms**：评估 ReaderView/Scroll 复用或双槽延迟销毁，把上一页拆解耗时压向 ≤150 ms，并复测 pop/back 行为与 20 层 VmRSS 无回退。
- **S4 · 搜索与元数据抽取移出 UI 线程**：把阅读页搜索迁移到 taskpool（`@Concurrent` + 超时 + 同步回退，命中集合与现状严格等价），随后把 `applyMetadata()` 的正文抽取切到 worker 链路；用 20 ms 心跳记录主线程最大间隔。
- **S5 · pop 裁剪非可见层（延伸）**：出栈裁掉尾部无前进路径的层；push 后空闲期把离场层 `article` 压缩为 `ArticleCodec.encode()` 字符串、pop 回时 decode 重建，降低 20 层 VmRSS（未做或降级须如实标注）。
- **临时探针**：统一 `PERF:` 前缀（hilog domain 0x0000 / TAG `flowpage`），与上一轮 §6 口径一致；测完删净，`git status` 仅剩正式改动。

## Capabilities

### New Capabilities

- `reader-perf`: 阅读页性能行为契约——超大页基线口径、首屏布局与切换拆解的耗时目标及不可破坏的既有行为、搜索与元数据抽取的线程外移与回退语义、阅读栈内存裁剪的不变量、以及每项改动单独验证的验收门禁。

### Modified Capabilities

无。既有能力规格（正文抽取、快照编解码、阅读渲染、同步等）的既有要求不被改写；性能目标作为新能力单独承载，易变性能数字仍只在 `AGENTS.md` 维护。

## Impact

- **源码**：改动面集中在 `entry/src/main/ets/components/ReaderView.ets`（首窗参数/分帧/搜索接线）、`components/ReadingShell.ets`（双槽延迟销毁/栈裁剪）、新增搜索三件套 `core/parser/ReaderSearchCore.ets`、`core/parser/ReaderSearchTask.ets`、`core/service/ReaderSearchService.ets`、`repository/FlowRepository.ets`（`applyMetadata` off-thread 一处）。
- **测试**：`entry/src/ohosTest/ets/test/` 新增搜索用例（设备端套件 119 → 130）。
- **文档**：`docs/records/05-browser-link-reading.md` §6 追加本轮全部 Before/After；`docs/wiki/02-ui-layer.md`、`docs/wiki/03-data-layer.md`、`AGENTS.md` 性能约束段、`docs/quality/01-walkthrough-checklist.md` 同步更新，用例总数在全部提及处同步。
- **约束**：不 commit / 不 push；不新增第三方依赖；不改 RDB schema、权限、`main_pages.json`；遵守 ArkTS 严格子集（禁 `any` / `as` 断言 / 结构化类型 / 动态属性访问，`@Concurrent` 只传可序列化参数）；`devecocli build` 不可用，用 SDK 自带 `hvigorw`。