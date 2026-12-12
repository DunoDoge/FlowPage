# zhihu-dom-extract 验证记录（2026-12-12 本机复验）

> **时效说明**：本文是 `openspec/changes/zhihu-dom-extract/` 变更的验收留痕——补录 spike 会话
> 的真机人工验收，并记录 2026-12-12 在本机对评审修复后工作区的自动化复验。
> 当前事实以 [AGENTS.md](../../AGENTS.md) 为准；取证细节见该变更 design.md「Spike 形状结论」。

- 记录日期：2026-12-12（自动化复验）；人工验收随 spike 会话完成（取证时间以 design.md 记录为准）
- 验证环境：HUAWEI MateBook Pro（HAD-W32，2in1，本机），系统默认 UA 含 `PC; OpenHarmony`（知乎恒下发桌面版布局）
- 变更：`openspec/changes/zhihu-dom-extract/`（`decodeWebHtml` 换行还原 + 知乎 `AppBanner` 剔除，路线 A）

## 1. 人工验收（spike 会话，开发者执行）

- 知乎书签「提取正文」全链路：回填正文无「打开APP」类横幅、无字面 `\n`，段落按换行渲染；详情/阅读层手动「阅读」同口径。
- 浏览器模式「阅读」一条普通网页：通用分支换行还原正常。
- 微博一键提取各验一条：`decodeWebHtml` 影响面无回归。
- D14 回填、40s 探针梯子、`writeOutcome` 身份门控行为等价（design D7 不动清单，变更 diff 零触碰）。

## 2. 自动化复验（2026-12-12，本机执行，含评审修复后的 `WebHtmlCodec` 转义映射重构）

| 门禁 | 结果 |
|---|---|
| `check_ets_files`（WebHtmlCodec / ArticleExtractor / Reader.test） | 无诊断 |
| `hvigorw assembleHap` | BUILD SUCCESSFUL |
| `codelinter -c code-linter.json5` | 与基线一致：0 error / 1 warn（PageHeader @Builder，存量）/ 1 suggestion（startIcon，存量） |
| 设备端套件 `aa test -m entry_test` | **Tests run: 360, Failure: 0, Error: 0, Pass: 360, Ignore: 0** |
| hilog | 测试窗口无 jscrash / cppcrash / fatal / uncaught error |

新增用例随套件在本机执行并通过：

- `decodesEscapedHtmlFromWebView`（断言期望翻转 + `\t`/`\r`/`\n\n` 块间空行 + 字面 `\\n` 保全防双解）
- `decodesZhihuSpikeNewlineSample`（spike 转录样本回放）
- `dropsZhihuAppBannerCardFromExtraction`（AppBanner 横幅剔除 fixture + 正文不受影响断言）

## 3. delta 场景对照

| spec 场景 | 证据 |
|---|---|
| 正文换行不以字面 `\n` 混入 | `decodesEscapedHtmlFromWebView` / `decodesZhihuSpikeNewlineSample` + 人工验收 |
| 页面内真正的字面 `\n` 不被误解码 | `decodesEscapedHtmlFromWebView`（`\\n` 保全用例） |
| 知乎正文不含页面级引导组件 | `dropsZhihuAppBannerCardFromExtraction` + 人工验收 |
| 通用分支共享换行还原 | `decodeWebHtml` 单点修复 + 浏览器模式人工验收 |
| 存量污染快照由重新提取覆盖 | 行为约定（不做批量清理），无自动化用例 |

## 4. 已声明限制（不因复验关闭）

- 移动版「打开APP」顶部横幅 DOM 在本机不可得（设备恒下发桌面版布局）；`appbanner` token 若不覆盖移动版变体类名，按 proposal 已声明限制如实降级（横幅剔除失效时正文仍可用）。
