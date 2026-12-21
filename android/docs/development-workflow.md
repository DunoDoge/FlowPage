# 开发协作流程（Android 独立应用）

> 状态：草案（P0 契约地基，对应 [tasks.md 第 2.1 项](../../openspec/changes/android-app-foundation/tasks.md)）。本文只描述协作与分支规则，不实际创建任何分支。
> 平台范围：仅 Android 独立应用（Kotlin / Jetpack Compose / Room / DataStore / OkHttp / Gradle）。
> 待确认项：本文不涉及具体 SDK 版本、applicationId 或签名材料；相关取值一律以「待 B-0x 确认」占位（B-01、B-03 见 [proposal.md 开放问题](../../openspec/changes/android-app-foundation/proposal.md)）。

本文是底座阶段两人协作的统一事实源，与 [change-boundaries.md](change-boundaries.md) 配套使用：前者管「怎么协作、怎么合并」，后者管「交付什么、交付到哪里为止」。

## 1. 目标与原则

- **契约先行**：共享模型、接口、错误模型与 golden fixtures 冻结后，功能才在其上开发；契约变更必须早于依赖它的功能合入（见 [design.md D23](../../openspec/changes/android-app-foundation/design.md)）。
- **每日可构建集成**：集成分支每天保持可构建、可运行，任何时刻都能从集成分支拉起一份可验证产物。
- **单写者、交叉评审**：每份共享文件同一时刻只有一个写者；每处改动都由另一方评审。
- **小步快频繁合**：短生命周期分支、短生命周期 PR，避免把冲突和返工集中到末期。
- **失败当天修复**：主干破损不留过夜，合入者负责当天修绿。

## 2. 角色与所有权

基于 [design.md D23](../../openspec/changes/android-app-foundation/design.md) 与 [tasks.md 执行约定](../../openspec/changes/android-app-foundation/tasks.md)：

| 角色 | 职责 |
|---|---|
| 成员A（主实现） | 全部生产代码：应用外壳、UI、构建、本地数据、同步、安全、解析与 AI 实现；共享契约的起草与实现 |
| 成员B（质量与验收） | 全部测试代码、代码评审、真机/性能/安全验收、能力矩阵证据、验证文档、发布合规材料 |

- 生产实现归成员A，质量验收归成员B；「共同」任务由成员A 起草/实现、成员B 验收，双方签字。
- 交叉评审是双向的：成员B 评审成员A 的每个 PR；成员A 对成员B 的测试基座、共享构建与 fixture 文件做交叉审查（对应 tasks §3.3）。

## 3. 分支模型

采用「一条长生命集成分支 + 每人短生命功能分支」的轻量模型。

| 分支 | 生命周期 | 用途 | 合并方向 |
|---|---|---|---|
| `android/foundation-integration` | 长生命（整个底座阶段） | 唯一集成分支；每日集成的落点；唯一可作为「集成结果」的来源 | 只接收经评审的短生命分支 |
| `android/a/<topic>` | 短生命（≤1–2 天） | 成员A 的功能/契约/构建分支 | 合入 `android/foundation-integration` |
| `android/b/<topic>` | 短生命（≤1–2 天） | 成员B 的测试/验收/文档分支 | 合入 `android/foundation-integration` |

命名约定：

- `<topic>` 使用小写 kebab-case，与 [tasks.md](../../openspec/changes/android-app-foundation/tasks.md) 的任务域或能力域对应，例如 `android/a/app-shell`、`android/b/jvm-test-base`。
- 一人一主题一分支；一个分支只承载一个任务或一个契约变更，不混装多项无关改动。
- 分支自集成分支 `android/foundation-integration` 切出，合入后即删除，不长期保留。

说明：

- **禁止**在长生命集成分支上直接开发；所有改动经短生命分支 + PR 合入。
- **禁止**自建第二条集成分支，以免出现「以个人分支结果冒充集成结果」的分裂事实源（tasks §16.1）。

## 4. 短生命周期 PR

- **一 PR 一目标**：一个 PR 对应一个任务/一个契约变更，控制在 ≤1–2 天工作量，避免大爆炸合并。
- **必须可独立验证**：PR 在自身分支上必须通过标准 Debug 门禁（`./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`，见 tasks 执行约定），涉及设备行为时追加 `:app:assembleAndroidTest` 并在设备执行。
- **PR 检查清单**（每个 PR 描述内至少包含）：
  - [ ] 关联任务号与变更范围
  - [ ] 是否触碰共享契约文件（模型/接口/错误模型/fixtures/构建/schema/migration），若是则列出影响面与消费方
  - [ ] 已运行的本地门禁命令与结果
  - [ ] 契约变更时是否已同步调用方、fake、实现、fixtures、测试
  - [ ] 待 B-0x 确认项（如有）
  - [ ] 文档改动是否已通过「全量内链 + 禁用词 grep」自检
- **双人批准**：每个 PR 由成员B 评审；共享契约 PR 还需成员A（实现）与成员B（评审）双方批准后才能合入（D23、tasks §2.1 完成标准）。
- **合入前 rebase 到最新集成分支**，冲突在功能分支内解决，不在集成分支上批量解决。

## 5. 禁止强推与历史保护

- **禁止**对 `android/foundation-integration` 及任何已推送的共享分支执行 `git push --force` 或 `--force-with-lease`。
- **禁止**改写已推送历史：功能分支在**未推送前**可本地 rebase 整理；**推送后**一律追加提交（追加修正 commit），不篡改他人可见的历史。
- **禁止**使用 `--no-verify` 跳过钩子、`--no-gpg-sign` 跳过签名（如启用）等绕过门禁的手段，除非经双方书面同意并记录原因。
- 集成分支与共享契约文件的历史是审计依据，任何删除/重写都必须留痕。

## 6. 共享文件单写者与契约变更请求流程

### 6.1 共享文件集合

以下文件属于共享契约，遵循单写者（single-writer）规则：

- `core/model`（强类型模型与值对象）
- `core/contracts`（Repository / 同步 / 存储 / 错误接口与签名）
- 错误与结果模型（`AppResult` / `AppError` / 封闭错误码 / sealed 状态）
- golden fixtures（版本化共享 fixture 与期望结果）
- 构建脚本（`settings.gradle.kts`、根与 app 的 `build.gradle.kts`、`libs.versions.toml`、Gradle Wrapper、依赖锁定与校验元数据）
- 数据库 schema 与 migration
- CI / 门禁配置
- 三份能力规格与设计文档

### 6.2 单写者规则

- 同一份共享文件在**同一时刻只有一个写者**，避免机械冲突。
- 数据库、fixture、构建文件由**成员A 串行修改、成员B 评审**（D23）。
- 一方持有一段共享文件改动时，另一方不得并行修改同一文件；需要并行时先通过消息协调、排队处理。

### 6.3 契约变更请求流程

契约变更**先于**依赖它的功能合入（D23）：

1. **提出**：成员A 起草变更（目的、字段/方法/枚举增减、影响面、兼容性影响、需同步的调用方与 fake）。
2. **评审**：成员B 评审语义与向后兼容；涉及规格语义的变更，须先完成受影响规格的修订评审，再更新设计与契约（tasks 执行约定）。
3. **冻结/合入**：达成一致后合入集成分支，形成新基线。
4. **同步更新**：调用方、fake、实现、golden fixtures、测试**必须同批或紧随更新**；兼容性契约测试通过。
5. **记录**：契约基线清单与版本说明更新到 `android/docs/contracts.md`（由 tasks §4.6 产出）。

原则：接口演进只**优先添加**新方法与可选结果；修改现有语义必须同时更新调用方、fake、golden fixtures 与测试；**禁止**以字符串键值包替代参数对象（[design.md §2.2](../../openspec/changes/android-app-foundation/design.md)）。

### 6.4 冲突处理

- 共享文件出现合并冲突时，由**成员A 实现、成员B 评审合并**（D23），不以「谁的提交更新」草率覆盖。

## 7. 每日集成

- **节奏**：每个工作日把各自的短生命分支合入 `android/foundation-integration`，跑一遍完整门禁。
- **集成门禁**：集成分支必须通过标准 Debug 门禁；里程碑验收时另跑标准 Release 门禁、golden fixtures、许可/签名/安全门禁与设备套件（tasks §16.1）。
- **集成结果唯一**：只认集成分支跑出的结果，个人分支的自测结果不能代替集成结果（tasks §0、§16.1）。
- **同步机制**：双方每日约 15 分钟同步任务状态、在制/下一项、阻塞、预计/实际工时、分支/PR 与验收进度；成员B 维护集成结果与能力矩阵燃尽（tasks §0）。
- **升级规则**：阻塞超过 24 小时必须升级双方；里程碑偏差超过 24 小时触发范围/资源复核（tasks §0）。

## 8. 失败当天修复责任

- **谁合入谁负责**：导致集成分支门禁失败或主干破损的改动，由合入者**当天**修复，不带病过夜。
- **修绿优先**：主干红时优先恢复构建与测试，再继续新功能。
- **不得掩盖失败**：不删除/跳过失败测试、不关闭 lint 规则、不用 fake 把失败伪装成成功来「变绿」；如需暂时隔离须显式标注并登记跟进。
- **回归即修**：每日集成发现的回归缺陷，责任方当天闭环；底座 RC 之后仅走前向修复（见 [change-boundaries.md](change-boundaries.md) 的交接约束）。

## 9. 交叉评审

- **每个 PR 均由成员B 评审**（tasks 执行约定）。
- **共享文件每次修改交叉评审**：成员A 实现、成员B 评审（模型、接口、错误模型、fixtures、schema/migration、构建脚本）。
- **成员A 反向审查**成员B 的测试基座、共享构建与 fixture 改动，确保测试替身不伪造生产结果（tasks §3.3）。
- **契约 PR 双方签字**；里程碑/RC 阶段双方互相批准最终 PR（tasks §16.1）。

## 10. 质量门（统一事实源）

依据 [design.md D26](../../openspec/changes/android-app-foundation/design.md)，所有 PR 与每日集成统一走多段质量门：

1. **本地 pre-push 门禁**（开发者本机执行标准 Debug/Release 命令）。
2. **远端 CI**：仅作用于 `android/` 工程的 JVM 单测 + lint + 静态分析 + 依赖许可。
3. **Agent 自动化一级审查**：安全、内置规则、契约漂移、测试造假一级筛查。
4. **人工关键路径签字**：Agent 审查通过不替代人工签字。

约束：设备/真机套件保留在本地基准设备执行、不上云；门禁与 CI 只作用于 `android/` 工程，不触碰仓库既有非 Android 工程。具体门禁任务（`verifyDependencyLicenses`、`verifyReleaseSigning`、`verifyNoSensitiveDiagnostics` 等）在实现阶段落地，本草案不填版本与参数值（相关取值待 B-01/B-03/B-09 确认）。

## 11. 文档自检

本文与配套文本文档在合入前必须完成两项自检，结果随任务验证证据记录（由成员B 主持）：

- **全量 Markdown 内链检查**：遍历仓库内全部 Markdown 的相对链接，逐一验证目标文件真实存在，不遗留死链或指向未创建文件的链接。
- **禁用词 grep**：对文档正文与示例执行平台术语扫描，确保全文仅描述 Android 独立应用，不出现其它移动平台的框架、构建工具、包格式或运行时组件名称。

## 12. 待确认项

- B-01（SDK/兼容基线/设备矩阵）、B-03（应用身份/签名）等具体取值在本文均以「待 B-0x 确认」占位，未确认前不写入任何假定值；详见 [proposal.md 开放问题](../../openspec/changes/android-app-foundation/proposal.md) 与 [tasks.md 第 1 组](../../openspec/changes/android-app-foundation/tasks.md)。
- 门禁命令与 CI 配置的最终形态随实现阶段（tasks §15.7）细化，本文只固定流程与责任。