# Design

## Context

见 proposal.md。当前有两条正文提取链路：

- **可见会话链路**：`Index` 根部 `bindContentCover` 挂载的 `ReadingShell` 内有一个可见 Web。用户浏览到书签页后点「阅读」，`ReadingShell.extractFromWeb()` 在**同一 Web 实例**上取 DOM：微博走 `WeiboDom.weiboPostTextScript`（渲染后主帖文本），知乎走 `ArticleExtractor` 的 HTML 抽取，再经 `FlowRepository.applyWebExtract` 回填。该链路已被用户实测证明知乎、微博都能提取出正文。
- **隐藏会话链路**：详情页「提取正文」经 `AppState.requestHeadlessExtract` 触发 `Index` 根栈条件挂载的 `HeadlessExtractor`——一个**独立**的 Web 实例（全窗、`opacity(0.01)`、`enabled(false)`、`HitTestMode.None`、自建 `WebviewController`）。它靠 1.2s 轮询 `document.body.innerHTML.length ≥ 2048` 判定就绪、20s 超时 `giveUp`。

用户实测：隐藏链路一直停在「正在翻出正文…」直到 20s 超时；同书签走可见链路成功。即隐藏实例**始终没有完成页面加载**，两条链路是互不共享渲染/质询/访客态的会话。

## Goals / Non-Goals

**Goals:**

- 一键提取复用已被证明可行的可见 Web 会话，消除隐藏实例这一不可用分支。
- 触发后在同一个 Web 实例内完成「加载 → 提取 → 回填 → 进入阅读态」，失败如实提示并留在浏览器态。
- 知乎/微博共用一个提取入口，保留既有回填语义与门控。

**Non-Goals:**

- 不追求「后台完全不可见地提取」——这正是失败的前提。
- 不新增平台 API 抓取或访客 cookie 流程（与既有 D5/D10 结论一致）。
- 不改回填数据模型、同步字段或快照格式。

## Decisions

### D1. 以阅读层可见 Web 作为唯一提取载体，删除隐藏实例

- 选择：一键提取在 `ReadingShell` 的可见 Web 上执行；移除 `HeadlessExtractor` 及其 `Index` 条件挂载。
- 备选：仅修隐藏 Web 的属性（去掉 `enabled(false)`、`opacity` 改 0、调整尺寸/UA/时长）。否决——用户实测 20s 内 `innerHTML` 始终低于 2KB，说明是**加载没起来**而不仅是可见性问题；且即便渲染起来，隐藏实例与可见实例也不共享页面内存态（质询脚本执行上下文、sessionStorage、风控 token），知乎仍可能不过质询。
- 备选：给隐藏 Web 桥接 cookie。否决——cookie 已是应用级共享，缺的不是 cookie 而是页面内存态；桥接解决不了。
- 备选：知乎/微博改 API 抓取。否决——知乎接口需签名、微博需访客 cookie，脆弱且与既有「抓取层不再追投」结论冲突。

### D2. 一键提取改为「打开阅读层 + 就绪自动提取」

- 选择：`AppState` 新增一个「打开并提取」意图（目标书签 id 标记 `extractPendingBookmarkId`）。`DetailContent` 的「提取正文」写入该意图并打开阅读层；`ReadingShell` 以 BROWSER 模式加载该书签 URL，就绪后自动提取正文并复用既有 `writeOutcome`：平台身份一致时回填书签快照并原地阅读，身份不一致时压入临时阅读页；失败留在 BROWSER 并 toast。用户感知为「点一下 → 短暂加载 → 直接看到带正文的阅读页」。
- 备选：由 `DetailContent` 自持一个 Web 完成提取。否决——会复制阅读层的 Web 生命周期与 `extractFromWeb` 逻辑，且 `bindContentCover` 阅读层本就是该 Web 的既有载体。
- 备选：在详情页内嵌一个「小尺寸可见 Web」后台提取。否决——仍是独立实例，未经过用户可见的加载/质询路径，可能复现同类失败；进入阅读层是唯一被验证过的形态。
- 备选：若用户已用浏览器打开该书签则直接复用。作为 D2 的**优化分支**：`ReadingShell` 发现当前已在目标 URL 的 BROWSER 态时不再重载，直接提取；否则才打开加载。

### D3. 就绪判定复用既有纯函数，不新增第三套

- 选择：在 `ReadingShell` 的「打开并提取」流程里复用 `WebExtractPlanner` 的轮询/阈值/超时判定（1.2s 轮询、2KB 就绪门、40s 上限且**自 `onPageEnd` 起算**）与 `verdictOnExtract`，避免逻辑分叉；`onPageEnd` 会重置时限基准并立即触发一次探测，但不作为完成信号。
- 备选：仅用 `Web.onPageEnd` 作为完成信号。否决——质询页会多轮 reload 反复触发 `onPageEnd`，既有结论已明确它不能当完成信号。
- 备选：另写一套就绪判定。否决——纯函数已存在且有测试，复制只会分叉。

### D4. 回填优先、临时页兜底与失败语义

- 选择：一键提取成功后复用**手动「阅读」的 `writeOutcome`**：live 页面与书签平台身份一致（`isSameUrl` 或 `samePlatformPage`）时走 `applyWebExtract` 回填快照并原地阅读；身份不一致时压入**临时阅读页**（复用 `createTransientEntry`/`pushEntry`）。微博保留 `WeiboDom` 主帖文本清洗与平台身份门控，知乎保留 HTML 抽取；`snapshotStatus=OFF` 不启动；失败不改动既有快照。
- 备选：只做临时页、不写快照。否决——用户实测要求正文落库（重开书签可见正文），临时页只解决“看到正文”，不解决“保存正文”。

### D5. 状态机简化

- 选择：`AppState` 的 `headlessRunning / headlessGeneration / headlessBookmarkId` 收敛为「待提取书签 + 进行中标记」。因为提取现在发生在阅读层前台，天然串行，不再需要隐藏实例的世代防重入。
- 备选：保留世代机制。否决——它是为「隐藏实例异步轮询 + 换书签」设计的，前台串行后成为冗余复杂度。

## Risks / Trade-offs

- [用户会看到浏览器加载过程] → 就绪即切阅读态，加载态复用 `ReaderView` 的 loading 文案「正在翻出正文…」，把可见加载包装成进行中反馈。
- [依赖可见 Web 的登录/访客态] → 未登录知乎质询、微博访客墙仍可能失败；失败如实提示并保留「阅读」「打开原文」手动路径，不写假正文。
- [地址漂移导致回填门控拒绝] → 留在浏览器态并提示；不写入错误内容。
- [打开阅读层会改变用户当前界面] → 这是**有意**的行为变更（BREAKING），用「成功后直接进入阅读态」补偿；返回栈保持可退。
- [已打开浏览器时重复加载] → D2 优化分支：已在目标 BROWSER 态则直接提取，不重载。

## Migration Plan

- 纯客户端行为调整，无数据迁移、无同步字段变化、无权限变化。
- 移除 `Index` 对 `HeadlessExtractor` 的挂载与组件文件；`AppState` 状态字段简化；其余组件按 D2 接线。
- 回滚：恢复隐藏实例挂载与旧状态字段即可；已回填的快照不受影响。

## Open Questions

无。知乎可见 Web 能提取正文已由用户实测确认；微博同理。