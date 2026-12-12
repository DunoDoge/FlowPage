# Design

## Context

两个根因链条（真机 6.2 回归取证，详见 proposal.md - Why）：

**字面 `\n` 链**：`gatherArticle` 经 `runJavaScriptExt('document.body ? document.body.innerHTML : …')` 读 DOM（ReadingShell.ets:480-489），返回值是 JSON 转义串——真实换行 → 字面 `\n`；`decodeWebHtml`（common/WebHtmlCodec.ets，6f460b0 引入）只还原 `\uXXXX`/`\"`/`\\`/`\/`/`\'`，缺 `\n`/`\t`/`\r` 三分支，字面反斜杠+n 被当普通文本送进 `ArticleExtractor`。生产调用面仅 `gatherArticle` 一处，但它是通用 DOM 提取唯一入口——浏览器模式「阅读」与各平台一键提取的通用分支（微博定向、B站 opus、抖音、小红书各自短路，其余全走此处）都经过它。

**横幅链**：阅读层 Web（BrowserPane，ReadingShell.ets:1396）未设自定义 UA，真机知乎按设备形态下发移动版布局，顶部「打开APP」横幅（图文）在 body DOM 内；知乎无定向分支，`ArticleExtractor` 通用容器扫描选中含横幅的容器，`JUNK_NAME_PIECES` 类名过滤（ArticleExtractor.ets:45-50，token-by-token 匹配防子串误伤）未覆盖横幅类名。

既有事实约束：`Reader.test.ets` 的 `decodesEscapedHtmlFromWebView`（500-520 行）已有断言锁定当前 `\n` 不还原行为（`'\u003Cp\u003Ea\nb\u003C/p\u003E'` → `<p>a\nb</p>`，`\n` 保字面）——修复会翻转该期望，测试同步改。D14 回填语义、40s 探针梯子（`WebExtractPlanner`）、`writeOutcome` 身份门控均为现成件且不在本变更触碰范围。

## Goals / Non-Goals

**Goals:**

- 通用 DOM 提取的正文换行语义正确：真实换行入快照、字面 `\n` 不混入；页面内真正的字面 `\n` 内容（`\\n` 形态）仍正确还原
- 知乎一键提取的正文不混「打开APP」横幅等页面装饰元素
- 修法以真机取证为据，不以假设押注实现路线

**Non-Goals:**

- 知乎裸 HTTP 直抓（EdgeOne JS 质询终局不可达，勿追投）
- 存量脏快照批量清理（重提取逐条覆盖，对齐「存量标题不在守卫修复范围」既有口径）
- 微博及其他平台同类横幅排查（通用修法若自然覆盖则受益，不逐平台验收，可声明后续）
- 阅读层 Web 的 UA 策略调整（见 D2 否决理由）
- D14 回填语义、探针梯子、写回门控的任何改动

## Decisions

### D1 `decodeWebHtml` 补 `\n`/`\t`/`\r` 三还原分支

在既有转义扫描循环内补三个分支：`next === 'n' | 't' | 'r'` 分别还原为真实换行/制表/回车。安全性由扫描顺序保证：`\\` 分支先行处理，页面里真正的字面 `\n` 内容在桥接串中是 `\\n`，先命中 `\\` 分支还原为字面 `\n`（反斜杠+n），不会再被 `\n` 分支二次解码——与 JSON 转义语义一致，无双解歧义。

- 备选：调用侧（`gatherArticle`）自行二次还原——否决，解码职责已在 `WebHtmlCodec` 单点收口（6f460b0 的引入动机即「decode escaped HTML returned by runJavaScriptExt before extraction」），旁路补丁会再造两处解码口径，未来第三处调用仍会踩坑。
- 备选：改 percent-encode 过桥（`encodedStateFromWeb` 模式，`encodeURIComponent` 让转义层无法触碰载荷）——否决：`document.body.innerHTML` 读取脚本是通用路径，改造脚本与解码路径的影响面大于补三分支；percent-encode 对中文正文约 3 倍膨胀（UTF-8 三字节 → 9 字符），`MAX_WEB_HTML` 尺寸守卫（解码后长度口径，ReadingShell.ets:509）更容易误伤大页面；且 B站 opus/抖音走 encode 过桥是因为读结构化状态，通用 DOM 提取沿用字符串通道改动最小。
- 备选：只修 `\n` 不修 `\t`/`\r`——否决，同一 JSON 转义层缺三分支是同一处缺陷，只修其一留下 `\t`/`\r` 同型脏正文（DOM `<pre>` 缩进等场景），返工成本高于一次补齐。

### D2 横幅剔除不靠改 UA，在提取层解决

横幅是移动版布局的固有组件，剔除发生在提取层（spike 决策的定向 DOM 提取或通用过滤扩展），阅读层 Web 的 UA 保持系统默认。

- 备选：给阅读层 Web 设自定义 UA（CLIENT_UA 或桌面 UA）让知乎下发无横幅布局——否决：阅读层是「打开原文」的通用浏览器，改 UA 是全站副作用（所有站点的浏览版本、登录态、桌面/移动适配一并改变），为一个平台的横幅动全站浏览基线不成比例；且移动版判定不只看 UA（设备形态/ viewport），真机手机上换 UA 未必摆脱移动版；`VideoViewer` 的 `DESKTOP_UA` 先例是专用查看器场景，不适用通用浏览器。
- 备选：横幅当作拦截页（`isBlockedPage`）处理——否决，横幅是页面装饰元素而非整页拦截，正文真实存在且可提取，按拦截页处理会把可用内容整页判废。

### D3 首任务真机 spike 门控两条修法的实现路线（对齐 douyin-extract 任务 1）

spike 一次取证两件事，hilog 分片输出 + fixture 转录：

1. **横幅 DOM 取证**：真机知乎书签一键提取路径上，临时探针（dev 专用）抓横幅元素的外层 HTML、类名/结构、与正文容器的嵌套关系（横幅在正文容器外还是内）、移动版正文容器选择器（`.RichContent-inner` 等候选的实际命中形状）。
2. **字面 `\n` 复现取证**：抓 `runJavaScriptExt` 原始返回（`decodeWebHtml` 之前），确认 DOM 真实换行以字面 `\n` 到达（`\n\n` 为块间空行），转录为 `decodeWebHtml` 修复用例的输入样本。

按取证结论分叉横幅修法：横幅在正文容器**外**且类名稳定 → 通用 junk 过滤扩展（成本低、全平台受益）；横幅**嵌在**正文容器内（移动版布局常见）或类名不稳定 → 知乎定向 DOM 提取（只读正文容器，不扫壳）。分叉结论与样本形状回填本文件「Spike 形状结论」节后再启动对应实现任务；横幅取证终局不可得时，横幅剔除按已声明限制降级（如实保留现状并在 design 记录终局），字面 `\n` 修复独立成立不受门控。

- 备选：预先押注一条路线不设 spike——否决，douyin-extract D3 教训（spike 推翻 `_ROUTER_DATA` 假设）：移动版布局形状先取证再写解析，避免按错误假设实现后返工。
- 备选：只 spike 横幅不取证 `\n`——否决，`\n` 取证与横幅取证共用同一次真机会话与探针基建，边际成本近零；且修复用例的输入样本（真实转义形状）比手工拼造更可信。

### D4 路线 A（若横幅在容器外/类名稳定）：通用 junk 过滤扩展

`JUNK_NAME_PIECES` 增横幅类名 token（以 spike 取证为准），沿用 token-by-token 匹配约束：所选 token 必须是横幅专属词，防子串误伤（既有注释明言 'downloads'/'unavailable' 不可因 'ads'/'nav' 子串被删）。

- 备选：`JUNK_NAME_EXACT` 精确名单——保留为 token 粒度不足时的收紧手段；默认走 `JUNK_NAME_PIECES`，因其按拆词匹配对类名变体（`open-app-banner`、`OpenAppBanner` 改写形态）容忍度更高。
- 风险与守卫：加词误伤正常内容 → fixture 断言正常讨论页面不受影响（对齐 douyin-extract D1 的「误伤面」论证义务）。

### D5 路线 B（若横幅嵌在容器内/类名不稳定）：知乎定向 DOM 提取

新增 `common/ZhihuDom.ets`（沿 `WeiboDom.ets` 家族命名）：注入脚本直接读知乎正文容器（选择器族以 spike 取证为准，候选 `.RichContent-inner`/`.Post-RichText` 家族），返回容器内容交既有抽取链，横幅与壳层因不在容器内而被天然排除；容器未命中按失败处理（不回落整页扫描，防横幅再次混入——对齐 `weiboPostBodyScript` 的「无主帖容器即失败」语义）。`gatherArticle` 增知乎分支，短路时机与微博同型（正文容器优先、通用扫描兜底与否由 spike 形状定）。

- 备选：容器内再剔除横幅节点（容器命中但横幅嵌于其内）——作为路线 B 的内嵌子方案保留：脚本侧按取证类名排除横幅子树后再返回；若连这也不可靠，按已声明限制降级。
- 备选：知乎专用结构化状态解析（B站 opus/抖音家族）——否决，知乎正文在渲染后 DOM（EdgeOne 质询后），无已验证的结构化状态槽可读；定向 DOM 是已验证家族（微博先例）。

### D6 测试策略：纯函数用例 + 设备端套件，既有断言期望翻转

`decodeWebHtml` 修复翻转 `Reader.test.ets` 既有断言（`'\u003Cp\u003Ea\nb\u003C/p\u003E'` 期望从 `<p>a\nb</p>` 改为 `<p>a` + 真实换行 + `b</p>`），并补：`\t`/`\r` 还原、`\n\n` 块间空行、字面 `\\n` 保全（防双解）、spike 转录样本回放。横幅剔除按路线补 fixture 用例（横幅 DOM 样本断言被剔除、正常正文断言不受影响）。设备端 `ohosTest` 套件为主（本机 `hvigorw test` 因 previewer ENOENT 不可用）；真机回归覆盖浏览器模式「阅读」与微博一键提取各一条（`decodeWebHtml` 影响面验证）。

- 备选：只靠真机目检不落自动化——否决，纯函数缺陷（缺分支）恰好是纯函数用例最能锁住的形态；真机目检无法防回归。

### D7 不动清单显式化

D14 回填语义（`applyWebExtract` 平台身份门控）、40s 探针梯子（`WebExtractPlanner` 两级轮询、内容优先于时限、`onPageEnd` 重置基准）、`writeOutcome` 身份门控与临时页分流、`samePlatformPage` 知乎口径——零改动。任何实现任务触碰这些文件时以「行为等价」为验收底线。

- 备选：顺手重构探针/门控——否决，与横幅/换行修复正交，扩大回归面；douyin-extract 同期保持零触碰是 6.2 回归一次通过的原因之一。

## Spike 形状结论（任务 1 真机取证回填）

取证环境：2in1 真机（HUAWEI MateBook Pro），阅读层 Web 系统默认 UA
`Mozilla/5.0 (PC; OpenHarmony 7.0) … ArkWeb/7.0.0.117`，知乎下发**桌面版布局**；活问题页
`www.zhihu.com/question/2114328287409467941`（SSR 水合完成后 DOM，raw rawLen=183111，hilog 19:30:05）。
另有一次 404 壳页取证（rawLen=33217，18:36）验证探针机制与桥接格式。

### 字面 `\n`（任务 2 输入样本，已转录）

raw（`decodeWebHtml` 之前）确认 DOM 真实换行以字面 `\n`（反斜杠+n 两字符）到达，样本：

```
\u003Cdiv class="ztext AuthorInfo-badgeText css-14ur8a8">更多精彩文章在同名公众号：点评校尉\n联系V：dpxw6666\n知识星球：点评校尉\u003C/div>
```

`\n\n` 块间空行在本次桌面活页 raw 未出现（桌面答案文本用 `<p>` 块、无内嵌换行）；`\n\n` 为两个相邻
`\n`，D1 逐字符解码天然覆盖，fixture 以合成样本锁定。修复前写库快照未混入字面 `\n`（携带 `\n` 的作者
徽章文本未被选中为正文），但解码层缺分支由 raw 样本直接证实，修复必要性成立。

### 横幅 DOM（任务 3 输入样本，已转录）

- **横幅在全部正文容器外**（对 7 个候选容器逐一 `contains` 判定均 `in=NONE`），类名稳定（产品组件命名，
  非 `css-*` 哈希类）。**污染源实证**（修复前快照 92-93 行混入「下载知乎客户端」/「与世界分享知识、经验
  和见解」）：侧栏下载卡 `Card AppBanner`，外层 HTML：

```html
<div class="Card AppBanner"><a class="AppBanner-link" href="https://s.zhihu.com/BDXoI"><div class="AppBanner-layout"><img class="AppBanner-qrcode" src="https://static.zhihu.com/heifetz/assets/sidebar-download-qrcode.9c4d2837.png" alt="QR Code of Downloading Zhihu App"><div class="AppBanner-content"><div class="AppBanner-title">下载知乎客户端</div><div class="AppBanner-description">与世界分享知识、经验和见解</div></div></div></a></div>
```

- 类名族：`AppBanner` / `AppBanner-link` / `AppBanner-layout` / `AppBanner-qrcode` /
  `AppBanner-content` / `AppBanner-title` / `AppBanner-description`。其他装饰元素
  （`signQr-leftContainer` 登录二维码弹层「打开知乎App」、页脚「下载知乎」链接）同在容器外但未入文，
  无需处理。
- 正文容器命中形状（桌面版活页）：`.RichContent-inner#3 | .AnswerItem#3 | .RichText#3 |
  .ContentItem#3 | .QuestionHeader-content#2 | .Post-RichText#0 | .PostItem#0`（`.RichContent-inner`
  首命中即真实答案正文，textLen=1795）。
- **移动版「打开APP」顶部横幅终局**：本机系统默认 UA 含 `PC`，知乎恒下发桌面版布局，移动版横幅 DOM 在
  本设备不可得（无手机硬件；D2 否决 UA 伪装取证）。本设备类别的实际污染源为 `AppBanner` 卡（快照实证）。

### 路线判定：A（D4）

横幅在正文容器外且类名稳定 → `JUNK_NAME_PIECES` 增 `appbanner` token。依据：

- `isJunkNamed` 匹配语义（ArticleExtractor.ets:1345-1369）：class/id 值小写、按空白拆名、名再按
  `[-_]+` 拆词——`AppBanner` 小写为单 token `appbanner`，既有 `banner` piece 因 CamelCase 无分隔符
  不命中（这正是横幅存活根因）；补 `appbanner` 后 `<div class="Card AppBanner">` 命中，整个子树经
  `removeJunkBlocks`（`extract()` 入口对全 body 先行剔除，ArticleExtractor.ets:1175）整块移除。
- token-by-token 约束下 `appbanner` 为横幅专属词：`app-banner` 分隔符变体已被既有 `banner` piece 覆盖，
  正常正文类名无 `appbanner` 拆词命中，无误伤面；`AppBanner-*` 变体靠同 token 拆词覆盖，无需
  `JUNK_NAME_EXACT` 收紧。
- 移动版横幅变体类名未取证（见上终局）：若其类名非 `AppBanner` 族，token 不覆盖——按已声明限制如实
  记录（横幅剔除失效时正文仍可用，头部污染非整页拦截，对齐 Risks 口径），不押注未取证类名。

## Risks / Trade-offs

- [`decodeWebHtml` 影响面=全平台通用 DOM 提取] → 纯函数用例全覆盖三分支 + 字面 `\\n` 保全用例 + 真机回归（浏览器模式「阅读」、微博一键提取、知乎一键提取各一条）；`MAX_WEB_HTML` 守卫口径（解码后长度）不变。
- [横幅 DOM 随知乎版本漂移] → spike 转录 fixture 进设备端套件暴露漂移；剔除失效时正文仍基本可用（横幅是头部污染而非整页拦截），如实降级不写半成品。
- [路线 A 加词误伤正常内容] → token-by-token 约束下只选横幅专属类名；fixture 断言正常页面不受影响。
- [路线 B 选择器未命中移动版变体] → spike 真机取证选择器族；未命中按失败处理（不回落整页扫描），手动「阅读」/「打开原文」路径兜底。
- [既有断言期望翻转被误当回归] → 任务里显式标注翻转依据（本文件 D6），评审时对照。

## Migration Plan

无数据库迁移、无配置变更，纯增量发布；回滚即回退代码。存量污染快照（字面 `\n` / 横幅混入）不做批量清理，用户对书签重新提取时按新行为覆盖——与「存量标题不在守卫修复范围」既有口径一致。

## Open Questions

（均已由「Spike 形状结论」回答：横幅在容器外、类名稳定 → 路线 A；路线 B 的兜底问题随之失效。）
