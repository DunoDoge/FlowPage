# Tasks

## 1. 真机 spike：横幅 DOM 取证 + 字面 `\n` 复现取证（后续解析/过滤任务的门控）

- [x] 1.1 在 `entry/src/main/ets/components/ReadingShell.ets` 加临时知乎探针（dev 专用），真机对一条知乎书签跑一键提取路径并取证两件事（hilog 分片输出，样本串落盘待转录）：(a) 抓 `runJavaScriptExt` 原始返回（`decodeWebHtml` 之前），确认 DOM 真实换行以字面 `\n` 到达、块间空行为 `\n\n`；(b) 抓「打开APP」横幅元素的外层 HTML、类名/结构、与正文容器的嵌套关系（容器外/容器内）、移动版正文容器选择器（`.RichContent-inner` 等候选）的实际命中形状。验证：hilog 取证记录 + 两类样本串落盘。
- [x] 1.2 按 spike 结论分叉并把样本转录为 fixture：字面 `\n` 样本转 `decodeWebHtml` 修复用例输入；横幅 DOM 样本转剔除断言 fixture（内联测试文件或 ohosTest 资源）；在 `openspec/changes/zhihu-dom-extract/design.md` 补「Spike 形状结论」（横幅容器内外、类名稳定性、路线 A/B 判定与依据）。横幅取证终局不可得时在 design.md 记录终局、横幅剔除按已声明限制降级（仅保留任务 2 与任务 4，任务 4 回归收缩为换行修复回归），换行修复独立成立。验证：design.md 有形状结论或降级终局 + 临时探针已删除 + `check_ets_files` + `hvigorw assembleHap` 绿。

## 2. `decodeWebHtml` 换行还原修复（全平台共享，独立于 spike 门控）

- [x] 2.1 `entry/src/main/ets/common/WebHtmlCodec.ets` 的 `decodeWebHtml` 补 `\n`/`\t`/`\r` 三个还原分支（`\\` 分支先行处理，保证页面里真正的字面 `\n` 内容经 `\\n` 仍正确还原，design D1）；翻转 `entry/src/ohosTest/ets/test/Reader.test.ets` 既有 `decodesEscapedHtmlFromWebView` 断言期望（`'\u003Cp\u003Ea\nb\u003C/p\u003E'` 期望改为 `<p>a` + 真实换行 + `b</p>`，翻转依据 design D6），补 `\t`/`\r` 还原、`\n\n` 块间空行、字面 `\\n` 保全（防双解）、spike 转录样本回放用例。验证：设备端 ohosTest 套件绿 + `check_ets_files` + `hvigorw assembleHap`。

## 3. 知乎「打开APP」横幅剔除（按 spike 结论实施，受任务 1 门控）

- [x] 3.1 按 design.md「Spike 形状结论」实施对应路线并落 fixture 用例：路线 A（横幅在正文容器外且类名稳定）——`entry/src/main/ets/core/parser/ArticleExtractor.ets` 的 `JUNK_NAME_PIECES` 增横幅类名 token（token-by-token 匹配约束下只选横幅专属词，防子串误伤），fixture 断言横幅样本被剔除、正常正文不受影响；路线 B（横幅嵌在正文容器内或类名不稳定）——新增 `entry/src/main/ets/common/ZhihuDom.ets`（沿 `WeiboDom.ets` 家族命名）：注入脚本读 spike 取证的正文容器选择器族、返回容器内容交既有抽取链，容器未命中按失败处理不回落整页扫描（横幅无法再混入），`ReadingShell.gatherArticle` 增知乎分支（D14 回填语义、探针梯子、`writeOutcome` 身份门控零改动），fixture 断言横幅不混入、容器未命中如实失败。任务 1.2 判定降级时跳过本任务并在 design.md 终局记录。验证：设备端 ohosTest 套件绿 + `check_ets_files` + `hvigorw assembleHap`。

## 4. 端到端验收与回归

- [x] 4.1 真机全链路验收：知乎书签「提取正文」→ 回填正文无「打开APP」横幅、无字面 `\n`、段落按换行正确渲染；详情/阅读层手动「阅读」同口径；浏览器模式「阅读」一条普通网页验证通用分支换行还原；微博一键提取各验一条不回归（`decodeWebHtml` 影响面，design D6）；确认 D14 回填、40s 探针梯子、`writeOutcome` 身份门控行为等价（design D7 不动清单）。验证：人工验收逐项记录 + hilog 无未捕获错误。验收与复验留痕：`docs/records/08-zhihu-dom-extract-verification.md`。
- [x] 4.2 门禁基线收口：`codelinter -c code-linter.json5` 比对基线（0 error / 1 warn / 1 suggestion，不新增）；`check_ets_files` + `hvigorw assembleHap`（禁止 `devecocli build`）全绿。验证：codelinter 输出比对基线 + 构建绿。2026-12-12 本机复验同口径全绿，留痕：`docs/records/08-zhihu-dom-extract-verification.md`。

## Workflow follow-up

- 评审通过后归档变更（`/openspec-archive-change`）；归档时按 `openspec/config.yaml` 的 archive 指引把 `decodeWebHtml` 三分支、知乎横幅剔除路线结论的速查事实吸收进 `AGENTS.md`。
- 任务 4.1 的人工验收记录可按仓库惯例转录进 `docs/records/`（只追加）。
