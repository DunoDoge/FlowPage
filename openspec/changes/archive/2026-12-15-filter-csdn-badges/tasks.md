# Tasks

## 1. 基线复现与测试夹具

- [x] 1.1 在 `entry/src/ohosTest/ets/test/ReaderImage.test.ets` 增加一个复现用例：构造含 `#article` 外层壳（标题行 `vip-article-tag.png`、`identity-icon`/`blog5.png`、`avatar`、`creat-time-img`、`have-heart-img`、`article-collect-img`、`btn-tag`）与内层 `#content_views`（真实正文图 `https://i-blog.csdnimg.cn/blog_migrate/x.png`）的 HTML，断言只产出正文图。验证：先跑该用例应为失败（红），确认复现了徽标泄漏。

## 2. 容器择优「内层优先」

- [x] 2.1 在 `entry/src/main/ets/core/parser/ArticleExtractor.ets` 实现内层优先：`selectContainer` 选出 `best` 后，在已接受候选里挑「HTML 被 `best` 包含（嵌套）且 `best.score - inner.score <= WRAPPER_TEXT_SLACK`（常量 300）」的最大内层并改取，沿嵌套链最多再走一层。验证：`check_ets_files` 通过；`ReaderImage.test` 中 1.1 用例的正文图被选中、标题/作者块文本不再进入抽取结果。
- [x] 2.2 补一条断言 `WRAPPER_TEXT_SLACK` 不会吞掉正常布局：构造「外层正文很长、内层只有一个小 aside 候选」的 HTML，断言仍取外层。验证：该用例通过。

## 3. 装饰词表扩充

- [x] 3.1 在 `ArticleExtractor.ets` 的 `IMAGE_DECOR_TOKENS` 增补 `vip`、`tag`、`icon`、`identity`、`badge`、`logo`、`level`、`expert`、`medal`、`honor`、`collect`、`heart`、`renew`、`read`。验证：新增用例断言 `vip-article-tag`、`identity-icon`、`have-heart-img`、`article-collect-img`、`btn-tag` 类名图被丢弃，且普通正文图（无装饰类名）保留。

## 4. 站点 UI 静态资源域拦截

- [x] 4.1 在 `ArticleExtractor.ets` 增加模块级 host 集合 `SITE_UI_ASSET_HOSTS`（`csdnimg.cn`、`i-operation.csdnimg.cn`、`img-home.csdnimg.cn`、`profile-avatar.csdnimg.cn`）与私有判定（复用 `domainOf`，精确等值 host 比对），在 `imageOf` 取得 URL 后丢弃命中项。验证：`check_ets_files` 通过。
- [x] 4.2 补用例：同一正文容器内 `https://csdnimg.cn/identity/blog5.png` 被丢、`https://i-blog.csdnimg.cn/blog_migrate/x.png` 与 `https://img-blog.csdnimg.cn/...` 保留。验证：该用例通过。

## 5. 构建门禁与文档

- [x] 5.1 对改动文件跑会话内 `check_ets_files`，再跑 `hvigorw assembleHap` 构建通过（产物 `entry/build/default/outputs/default/entry-default-signed.hap`）与 `codelinter -c code-linter.json5` 无新增 error。验证：命令退出码为 0。
- [x] 5.2 设备端测试：`hvigorw --mode module -p module=entry@ohosTest -p product=default -p buildMode=debug assembleHap` → `hdc install -r` 两个 HAP → `hdc shell aa test … -s unittest OpenHarmonyTestRunner` 跑 `ReaderImage` 套件全绿。验证：测试输出全通过。
- [x] 5.3 更新 `AGENTS.md` 的 reader-images 条目，补一条现状结论：CSDN 徽标经容器「内层优先」+ 装饰词表 + 站点 UI 资源域三重过滤，真实正文图在 `i-blog`/`img-blog` 域保留。验证：`grep` 校对 AGENTS.md 内新结论与 `openspec/specs/reader-images/spec.md` 一致、无失效内链。

## 6. 正文前置噪声剥离（article-extraction）

- [x] 6.1 在 `entry/src/ohosTest/ets/test/Reader.test.ets` 增加复现用例：构造 `#content_views` 开头为 `<ul class="gcb-tag-list">` 分类标签行 + `<a class="gcb-project-card">` 推广卡（h3+p），其后接真实正文段落的 HTML；断言抽取结果首块为真实正文段、标签/卡片文字不出现。验证：先跑该用例为失败（红）。
- [x] 6.2 在 `entry/src/main/ets/core/parser/ArticleExtractor.ets` 实现前置噪声剥离 `stripLeadingChrome`：在 `BlockScanner` 之前对已选容器开头做保守清理——跳过 `<link>`/注释，丢弃「内含块级标签的 `<a>`」（推广/CTA 卡片）与「短文本 `<ul>`/`<ol>`」（分类/标签导航行），遇首个其它元素即停。验证：6.1 用例转绿；`check_ets_files` 通过。
- [x] 6.3 补用例：正文开头即为无链接实质段落时保留为首块；正文中段的链接/短块不被剥离。验证：两用例通过。
- [x] 6.4 构建门禁：`check_ets_files` + `hvigorw assembleHap` 通过，设备端 `Reader` / `ReaderImage` 套件全绿（`GetCurrentTopAbility` 环境误差除外）。
- [x] 6.5 更新 `AGENTS.md` 的 reader-images/正文抽取条目，补一条前置噪声剥离口径。验证：`grep` 校对与 `openspec/specs/article-extraction/` 及本 delta 一致、无失效内链。

## 7. 真机回归：目录与头部元信息残留

- [x] 7.1 在 `Reader.test.ets` 增加 `dropsLeadingHeaderMetaAndToc`：外层 `#article` 头部元信息（发布/阅读量/作者/关注，含空白膨胀）+ 内层 `#content_views` 的 `<link>`/空 `<p></p>`/`<div class="toc">` 目录，后接真实正文；断言元信息、标题、目录不进正文、首块为真实正文。验证：用例通过。
- [x] 7.2 `preferInnerContainer` 改用 `normalizedTextLength`（空白归一化）比较内外层，修复公式/预排版空白把外层撑大导致 `#content_views` 永不下探。验证：7.1 中外层头部能被丢弃。
- [x] 7.3 `stripLeadingChrome` 增加「跳过空占位元素」与「丢弃名字命中目录 token（`toc`/`catalog`/`directory`/`mulu`）的 `div`/`section`/`nav`/`aside`」。验证：7.1 目录块被丢弃。
- [x] 7.4 构建门禁：`check_ets_files` + `hvigorw assembleHap` 通过，设备端 427 tests / 0 Failure / 0 Error。

## 8. 评审修复（Standards / Spec 双轴）

- [x] 8.1 `largestContentCandidate` 内部改为 `normalizedTextLength` 排序，并排除名字命中 `LEADING_CHROME_TOKENS` 的 div（如 `article-header` 命中 `article` token 会被误当内层正文候选），修正内层候选仍按原始长度排序的问题。
- [x] 8.2 `stripLeadingChrome` 支持容器内的头部元信息包裹（`article-header`/`article-info`/`article-bar`/`article-type`/`blog-info`/`info-box` 整词），并把剥离收回到 `selectContainer` 的已选容器分支——整页 fallback 不再剥离（避免 list-only 页丢失唯一内容）；移除未在设计中要求的 `style`/`script`/`noscript` 跳过分支。
- [x] 8.3 新增 `dropsLeadingMetaInsideSelectedContainer`（含空白膨胀的 `article-header`）验证归一化排序、候选排除与元信息剥离。
- [x] 8.4 `nameHasToken` 更名 `attrsHaveAnyToken` 并支持整词匹配。构建门禁：`check_ets_files` + `hvigorw assembleHap` 通过，设备端 428 tests / 0 Failure / 0 Error。

## Workflow follow-up

- 归档后把「CSDN 徽标过滤」结论吸收进 AGENTS.md（见 5.3），并按 `openspec/specs/` 主 spec 合并本 delta。
