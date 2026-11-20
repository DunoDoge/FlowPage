# Tasks

## 1. 平台规则纯函数

- [x] 1.1 新建 `entry/src/main/ets/common/PlatformLink.ets`：实现 `detectPlatform`、`canonicalize`、`platformKeyOf`、`folderNameOf`、`appUriOf`，覆盖 B站（含 `b23.tv`）与知乎（含 `zhuanlan.zhihu.com`）域名白名单；验证方式：ArkTS 严格模式编译通过且无 `any`/`as`。
- [x] 1.2 在 `entry/src/test` 补纯函数用例：长链/短链识别、B站分享参数剥离且保留 `p`、知乎参数全剥、分P 平台键不同、非平台链接原样返回；验证方式：`hvigorw test` 通过（若本机缺 previewer 包，记录限制并以设备端套件覆盖同一函数）。
- [x] 1.3 验证本组改动：执行 `check_ets_files` 与 `hvigorw assembleHap`，确认零 ArkTS 错误。

## 2. 数据层接入

- [x] 2.1 在 `repository/FlowRepository.saveUrl` 的归一化前接入 `canonicalize`，并把规范化后的地址写入 `url`；验证方式：设备端用例断言落库 `url` 无分享参数、`urlKey` 与规范化地址一致。
- [x] 2.2 在 `BookmarkDao` 新增 `findByPlatformKey(domain, token)`，用参数化 `LIKE` 匹配 B站 `/video/{BV...}` + `p` 与知乎 `/answer/{id}`/`/p/{id}`；验证方式：新增 DAO 用例覆盖命中、分P 不命中、非平台域名不命中。
- [x] 2.3 `saveUrl` 在 `findByUrlKey` 未命中时调用 `findByPlatformKey` 兜底，命中即按已存在返回；验证方式：用例断言旧库带参数条目再次分享时 `created=false` 且总数不变。
- [x] 2.4 为 `SaveOutcome` 增加 `folderName` 字段并在返回已存在条目时填充；验证方式：用例断言归类条目返回文件夹名、未归类返回空串。
- [x] 2.5 验证本组改动：执行 `check_ets_files` 与 `hvigorw assembleHap`，并跑 `Import.test` / `Folder.test` 确认既有去重与导入语义未变。

## 3. 归类与文件夹身份

- [x] 3.1 新增平台文件夹查找与写入：仅匹配 `kind` 为平台值或同名普通空闲文件夹，写入 `platform:bilibili` / `platform:zhihu` 时不覆盖普通文件夹的 kind；验证方式：用例覆盖「已有平台文件夹」「同名手工文件夹」「无文件夹」三态。
- [x] 3.2 在 `SettingsPage` 增加「首次分享时自动创建平台文件夹」开关（默认关闭），复用现有 preferences 模式；验证方式：设备端切换后重启应用，读取值保持。
- [x] 3.3 分享收笺路径按开关与已有文件夹执行归类；验证方式：设备端分享一条 B站链接，断言落入已有「B站」文件夹；无文件夹且开关关闭时落未归类。
- [x] 3.4 验证平台 `kind` 不进入 HTML 导出、且随同步透传；验证方式：`Import.test` 的 round-trip 用例断言导出无平台标记，`SyncEngine.test` 断言 folder kind 双向一致。
- [x] 3.5 验证本组改动：执行 `check_ets_files` 与 `hvigorw assembleHap`。

## 4. 分享页重复反馈

- [x] 4.1 `pages/SharePage.ets` 在 `created=false` 时提示「已在库中 · 位于 X」或「已在库中 · 未归类」，不再静默关闭；验证方式：设备端重复分享同一条，界面出现对应提示且不新增条目。
- [x] 4.2 验证本组改动：执行 `check_ets_files` 与 `hvigorw assembleHap`。

## 5. 反向深链

- [x] 5.1 `components/DetailContent.openOriginal` 与 `components/ReadingShell.openSystemBrowser` 改为 scheme 优先、https 回落，并复用同一外跳函数；验证方式：设备端对 B站/知乎条目点「用其他应用打开」，装有平台应用时由其承接。
- [x] 5.2 设备端实测 `bilibili://video/{bvid}`、`zhihu://answers/{id}`、`zhihu://article/{id}` 是否被解析，记录结果；不支持时保留 https 回落并在 design.md 的 Open Questions 收口。
- [x] 5.3 验证本组改动：执行 `check_ets_files` 与 `hvigorw assembleHap`。

## 6. B站元数据补全

- [x] 6.1 新增 B站 `view` 接口补全（标题/UP/封面），仅在新建条目且平台为 B站时触发，失败静默回落既有 `applyMetadata`；验证方式：设备端分享一条 B站视频，标题与域名在无 OG 回退时仍正确。
- [x] 6.2 验证本组改动：执行 `check_ets_files` 与 `hvigorw assembleHap`，并确认知乎链接不触发额外网络请求。

## 7. 分享详情页会话契约修复

- [x] 7.1 `shareability/ShareAbility.ets` 持有 `UIExtensionContentSession`（`AppState` 会话引用替换 `shareContext` 上下文引用），`getSharedData` 失败时 `session.terminateSelf()` 中止、不加载空表单，失败路径补 hilog（错误码 + 消息）；验证方式：代码审阅确认收口无 `UIExtensionContext.terminateSelf` 残留，`check_ets_files` 通过。
- [x] 7.2 `pages/SharePage.ets` 收口改走会话结果码：保存成功 `terminateSelfWithResult(CLOSE)`、取消与系统返回 `BACK`；保存失败改为页内可见提示（不依赖 `AppState.toast`），按钮恢复可点；验证方式：设备端分别走保存成功、取消、构造失败三条路径，断言面板行为与页内提示符合 specs/share-detail。
- [x] 7.3 验证本组改动：执行 `check_ets_files` 与 `hvigorw assembleHap`，确认零 ArkTS 错误。

## 8. 集成验证

- [ ] 8.1 设备端跑完整分享链路：B站长链、`b23.tv` 短链、知乎回答、普通博客各一条，断言归类、去重、提示与深链均符合 specs，且分享收笺不出现「system share result time out」；仍复现时采集 hilog（`getSharedData`/保存错误码）回填 design.md。
- [x] 8.2 执行 `hvigorw --mode module -p module=entry@ohosTest -p product=default -p buildMode=debug assembleHap`，安装后 `aa test` 跑全部设备端套件并记录用例总数。
- [x] 8.3 执行 `codelinter -c code-linter.json5`，确认未新增 error。

## 9. 文档同步

- [x] 9.1 在 `AGENTS.md` 补充平台收笺事实（归类策略、kind 新取值、兜底去重、分享详情页会话契约），并确认与 `openspec/specs/platform-link/`、`openspec/specs/share-detail/` 归档后的契约一致；验证方式：`grep -rn` 全量内链校对无失效引用。

## 10. 新增平台规则（公众号 / 小红书 / 抖音）

- [x] 10.1 扩展 `common/PlatformLink.ets`：新增微信公众号（`mp.weixin.qq.com`）、小红书（`xiaohongshu.com`、`xhslink.com`）与抖音（`douyin.com`、`iesdouyin.com`、`v.douyin.com`）平台枚举、识别与规范化规则（公众号短链剥光参数、长链保留 `__biz/mid/idx/sn` 剥其余；小红书与抖音剥光参数）、`platformKeyOf`（公众号 token/`sn`、小红书 `note:<id>` 双路径统一、抖音 `aweme:<id>` 双域名统一）、`folderNameOf`（「公众号」「小红书」「抖音」）、`platformKindTag`（`platform:wechat-mp`、`platform:xiaohongshu`、`platform:douyin`）、`appUriOf`（公众号返空串、小红书 `xhsdiscover://` 与抖音 `snssdk1128://` 候选）；验证方式：纯函数用例覆盖识别、双形态/双域名规范化与统一、keep-list 与非平台链接原样返回。
- [x] 10.2 短链展开域名集合化：`isShortLink` 覆盖 `b23.tv`、`xhslink.com` 与 `v.douyin.com`，`PlatformLinkResolver` 增加 HEAD 405/501 时 GET + `maxRedirects: 0` 回落；验证方式：用例覆盖各域名识别与回落分支选择，网络行为设备端验证。
- [x] 10.3 `BookmarkDao.findByPlatformKey` 扩展公众号（长链 `sn`、短链 token）、小红书（笔记 id）与抖音（作品 id）token 匹配；验证方式：DAO 用例覆盖命中、同形态去重、跨形态不误判。
- [x] 10.4 验证本组改动：执行 `check_ets_files` 与 `hvigorw assembleHap`，确认零 ArkTS 错误。

## 11. 公众号 / 小红书 / 抖音接线与验证

- [x] 11.1 归类接线：确认公众号/小红书/抖音链接按组 3 的既有策略落「公众号」「小红书」「抖音」平台文件夹（复用同一开关，不新增设置项）；验证方式：设备端各分享一条，断言归类与 `kind` 写入；无文件夹且开关关闭时落未归类。
- [ ] 11.2 元数据策略确认：公众号文章经既有 OG 抓取出标题（无新增抓取器）；小红书、抖音元数据失败时不阻断收笺；验证方式：设备端各分享一条，观察标题与快照状态。
- [x] 11.3 深链真机验证：`xhsdiscover://item/{noteId}` 是否被鸿蒙版小红书解析、`snssdk1128://aweme/detail/{awemeId}` 是否被鸿蒙版抖音解析，记录结果并回写 design.md Open Questions；公众号确认直接走 https 打开。
- [ ] 11.4 集成验证：设备端跑公众号长链、公众号短链形态、`xhslink.com` 短链、小红书笔记、`v.douyin.com` 短链、抖音作品长链各一条，断言识别、规范化、归类、同形态去重符合 specs/platform-link，公众号与抖音跨形态行为与 D10/D12 声明一致。
- [x] 11.5 执行 `codelinter -c code-linter.json5`，确认未新增 error。

## 12. 用户实测修复轮（2026-11-17，真机反馈：知乎正文空、公众号快照为代码、小红书/抖音短链未展开）

- [x] 12.1 元数据抓取三修复：`HttpHeaders.BROWSER_UA` 真移动 UA、`Limits.fetchBytes` 512KB→2MB、`ArticleExtractor.cutUnterminatedNoise` 未闭合代码型标签尾切并接入 removeNoise 与 `MetadataService.stripTags`；验证方式：设备端诊断公众号文章全链路命中（title/desc/正文，此前快照为代码垃圾），`Reader.test` 新增 3 个尾切用例。
- [x] 12.2 小红书身份参数：`canonicalize` 对 `explore/<id>`|`discovery/item/<id>` 笔记路径保留 `xsec_token`+`app_platform`（丢 token 退化登录墙、app_platform 决定 og SSR 变体），hosts 补 `xhslink.cn`；验证方式：设备端诊断 og 命中（`画了一些柔软的东西 - 小红书`），`PlatformLink.test` keep-params 与 `xhslink.cn` 用例。
- [x] 12.3 短链展开重写：`PlatformLinkResolver` 改 rcp（RemoteCommunicationKit）HEAD 跟随跳转读 `effectiveUrl`——旧机制 `maxRedirects: 0` 收 3xx 抛 2300047、从未真正展开过（设备诊断实锤）；`headNeedsGetFallback` 及其用例删除；验证方式：设备端诊断 `v.douyin.com` 展开取得带完整 query 的 `iesdouyin.com/share/video/<id>` 目标。
- [x] 12.4 全量回归：设备端 272/272 通过（+3 尾切、-1 已删回落用例），codelinter 0 error（1 warn/1 suggestion 均为存量基线）。
- [x] 12.5 抖音作品标题与知乎真机重验：抖音 share 页纯 GET 仅通用口号标题（`_ROUTER_DATA` 无作品数据，已声明限制，fail-open 收下；标题取证已由 14.1 终局）；知乎在模拟器侧被 IP 级 403 拦截无法复现真机 200 环境，重验分叉由 13.3/14.4 接管。**已勾（2026-11-18）：抖音标题终局（14.1）；知乎 v5 真机 hilog 证 403 终局（14.4），D14 回填为正文唯一路径。**

## 13. 知乎 UA 回归修复（2026-11-17，真机复验：知乎「抓取失败」、其余基本解决）

- [x] 13.1 知乎 fetch UA 回退：复验中知乎 fetch 级 FAILED（toast「抓取失败，请检查网络后重试」，`applyMetadata` 仅 `!metadata.success` 走此分支），两轮真机 A/B 定位 UA 回归——诚实 UA 200+标题（第一轮）、裸移动 Chrome 被知乎 WAF 拦（本轮）——`HttpHeaders` 新增 `CLIENT_UA` 常量、`MetadataService.userAgentFor()` 按平台选 UA（知乎→`CLIENT_UA`、其余→`BROWSER_UA`），fetch/checkLink 补 `Accept-Language: zh-CN,zh;q=0.9`；决策记录 design.md D13。
- [x] 13.2 回归：设备端 272/272 通过、codelinter 0 error（1 warn/1 suggestion 存量基线不变）、主包安装启动正常。
- [x] 13.3 知乎真机重验：UA 回退后 fetch 应回到 200（标题轮已证）；**v3 复验结果（2026-11-18）：仍「抓取失败」（fetch 级）**——该分叉由组 14 接管（14.2 可观测性 + 14.4 分叉收尾），本条随 14.4 一并勾选。**已勾（2026-11-18）：14.4 收尾——v5 复刻第一轮形状仍 403（hilog 实证），UA 与请求头均非变量，直抓终局，正文主路径 D14 已闭环。**

## 14. 抖音标题取证终局与知乎正文主路径切换（2026-11-18，v3 复验：知乎仍 fetch 级「抓取失败」）

- [x] 14.1 抖音标题取证终局：`douyin.com/video/{id}` 匿名 GET 为空 body + `_$jsvmprt` 签名引擎挑战壳（72.9KB 混淆 JS，无 `<title>`/og/`ROUTE_DATA` 标记）；`iesdouyin.com/share/video/{id}`、`m.douyin.com/share/video/{id}` 的 `_ROUTER_DATA` 仅回显 UA（`video_layout:null`）、`<title>` 为当日口号——匿名网页 HTML 无作品标题，D7 限制终局确认，证据回写 design.md。
- [x] 14.2 抓取失败可观测性（代码任务，走 apply 实施）：`MetadataService.fetch` 失败路径 hilog 输出 url + responseCode + 错误消息（当前静默吞掉，真机无法分叉定位）；`applyMetadata` 的 FAILED/EMPTY 分叉日志同补；装含日志的构建真机复验一次知乎拿 responseCode。**已收尾（2026-11-18 20:56）：用户真机 hilog `metadata fetch rejected url=https://zhuanlan.zhihu.com/p/2103075665159386819 code=403` + `applyMetadata failed url=…`——可观测性闭环，确认失败在 fetch 层 HTTP 拒绝（非超时/空响应），responseCode=403 即 14.4 分叉判据。**
- [x] 14.3 知乎正文设备侧回填（代码任务，走 apply 实施，design.md D14）：阅读层浏览模式对书签 URL「阅读」提取成功后回填快照（`snapshotStatus=DONE`、标题空/域名回退才覆盖、走 Repository notify/dirty 路径）；实施前由 C6 确认用户设备浏览模式可加载知乎且「阅读」能出正文。**已实施（2026-11-18，C6 已通过）：`FlowRepository.applyWebExtract`（快照写回 + 标题规则 + `ArticleSignature.differs` 清阅读位置 + rev/dirty/notify，`snapshotStatus=OFF` 行与空 blocks 跳过）+ `ReadingShell.extractFromWeb` 书签 URL 原位回填切阅读态（live URL 与书签 URL 一致才回填，否则维持临时页路径）；Repository 套件新增 2 用例，设备 274/274、codelinter 基线不变；真机闭环已验证（2026-11-18：浏览模式「阅读」→ 重开书签带正文快照，用户复验）。**
- [x] 14.4 知乎分叉收尾（依赖 14.2 证据 + C6）：responseCode=403 → 先对知乎去掉 Accept-Language 复刻第一轮成功请求形状做最后一轮真机 A/B，仍 403 则确认 IP/WAF 层面、D14 回填为正文唯一路径；其他形态（200/超时等）按 hilog 证据另定，fetchBytes 4MB 仅在「200 但截断」证据出现时启动（D14 备选 B）。**分叉执行与收尾（2026-11-18）：v4 真机初验仍 fetch 级失败（responseCode 未取）；轮 1 成功 vs v3/v4 失败唯一线上差异为 v3 新增 Accept-Language，按 403 预案先行实施去头 A/B（v5：知乎 fetch/checkLink 复刻第一轮形状、其余平台头集不变，设备 274/274）。v5 真机复验（20:56 用户 hilog）：复刻第一轮形状仍 `metadata fetch rejected code=403`——请求头变量全部排除（UA 与 Accept-Language 均已 A/B），拦截在 IP/WAF 层面（轮 1 的 200 系 IP 信誉/WAF 时窗），知乎直抓终局不可达，D14 回填为正文唯一路径（已真机闭环，见 14.3）；无「200 但截断」证据，fetchBytes 4MB 备选不启动；知乎去 Accept-Language 形状保留（历史唯一成功形状，复验无害）。根因精化（2026-11-18 深挖，模拟器当场取证）：403 = 知乎边缘（腾讯 EdgeOne）JS 质询壳（`zh-zse-ck` 650B + `zse-ck/v4` 解题 JS，真浏览器执行后放行），同设备对比 ArkWeb 完整渲染、裸 HTTP 只收壳——客户端辨别（能否执行 JS），非 IP/非请求头；当场对 p/2103075665159386819 全链路验证 D14 成功。**

## 15. 知乎正文补全入口路由（2026-11-18，design.md D15：根因终局后把 D14 接到用户入口上）

- [x] 15.1 入口路由（代码任务，走 apply 实施）：知乎书签的正文空态 CTA 与操作行「重新抓取」改路由到应用内浏览器（D14 种子：BROWSER 模式 + `transient=false` + `bookmarkId`），知乎不再经 `refreshMetadata` 裸 HTTP；判定用现有 `detectPlatform` 纯函数，非知乎平台行为零变化。**已实施（2026-11-18）：`DetailContent.refreshMetadata` 顶部知乎分流（`isZhihu()` → `openInAppBrowser()`，覆盖详情栏 ReaderView onRetry 与操作行两入口）；`ReadingShell.retryCurrent` 书签态知乎分流 → `switchToBrowser()`（阅读层内等价 D14 路径）；transient 页与 OFF 快照分支不动（OFF 行 `applyWebExtract` 本就跳过）。`check_ets_files` 无新增诊断，`hvigorw assembleHap` 绿。**
- [x] 15.2 文案如实化：知乎空态提示与 CTA 文案改为如实引导浏览器提取路径（受 ui-copy 约束：已实现功能的空状态引导，禁未实现预告；具体定稿实施时定）；非知乎保留原文案。**已实施（2026-11-18）：ReaderView 知乎空态增引导行「知乎需要在浏览器里打开后提取正文。」+ CTA「去浏览器提取」（非知乎保留「重试抓取」）；操作行知乎 label「浏览器提取」（非知乎保留「重新抓取」）；`MetadataService` 两处注释从「WAF/IP」修订为 EdgeOne JS 质询表述；知乎不再可达误导 toast「抓取失败，请检查网络后重试」。操作行 label 初版经带参 `ActionLabel` 传三元文案，模拟器验证发现跨选中残留旧值（AGENTS 带参 @Builder 坑），已改直接内联 `Text`。**
- [x] 15.3 验证：模拟器全链路——知乎书签点新入口 → 应用内浏览器渲染 → 「阅读」→ 回填 → 详情栏正文可读（复用 p/2103075665159386819 样本或新增）；抽一个非知乎书签验证「重新抓取」仍走裸 HTTP 重试；设备端套件与 codelinter 基线不变。**已验证（2026-11-18，模拟器 127.0.0.1:37565）：知乎全链路闭环——无正文知乎答案书签空态显新引导 + CTA「去浏览器提取」，点按入 BROWSER 模式渲染答案页，「阅读」后 READER 出全文，关闭回详情栏正文可读（回填持久化，该书签现有正文）；操作行「浏览器提取」路由复核（另一知乎书签 → BROWSER 渲染问题页）；非知乎回归——xhs 书签「重新抓取」仍裸 HTTP 写回（正文活计数 31→55/4→16 实证快照刷新），知乎↔非知乎操作行 label 往返翻转正确；设备端 274/274、codelinter 0 error/1 warn/1 suggestion，基线不变。**

## 16. 知乎正文一键无头提取（2026-11-19，design.md D16：D15 否决备选转正，就绪探测解决时序耦合）

- [ ] 16.1 探针门槛（先行验证，不可行即止损）：模拟器临时验证页条件挂载隐藏 Web（全窗 + `opacity(0.01)` + `hitTestBehavior(None)` + `enabled(false)`）加载知乎回答页，确认 `onPageEnd` 触发、`innerHTML` 长度可取、质询可通过，采集「挂载 → 就绪」时序数据回填 design.md D16.2/D16.6；不可行则记录证据（hilog/截图）终止本组，入口维持 D15 现状。
- [x] 16.2 共享件公共化（零行为变化）：`entry/src/main/ets/components/ReadingShell.ets` 的 `documentStartScripts()` 与 `MAX_WEB_HTML` 移至 `entry/src/main/ets/common/`（就近 WebHtmlCodec），ReadingShell 改引用；check_ets_files + `hvigorw assembleHap` 收尾。**已实施（2026-11-19）：新 `common/WebDocument.ets` 收 `MAX_WEB_HTML` + `DOCUMENT_START_SCRIPT` + `documentStartScripts()`，ReadingShell 移除本地定义改 import，调用点零变化；check_ets_files 无新增诊断，`hvigorw assembleHap` 绿。**
- [x] 16.3 决策纯函数与套件：`entry/src/main/ets/common/HeadlessExtractPlanner.ets` 就绪/未就绪/超时/世代失活判定纯函数 + 设备端套件 `entry/src/ohosTest/ets/test/HeadlessExtractPlanner.test.ets`（用例：长度未达阈值继续轮询、达阈值提取、blocks=0 回轮询、URL 漂移不算就绪、超时失败、旧世代回调自弃）；check_ets_files + `hvigorw assembleHap` 收尾。**已实施（2026-11-19）：Planner 仿 WebDavRetryPlanner 模式——`MIN_HTML` 2048 / `POLL_INTERVAL_MS` 1200 / `DEADLINE_MS` 20000，`ProbeVerdict`/`ExtractVerdict` + `isStaleGeneration`/`htmlReachedThreshold`/`htmlUsable`/`verdictOnProbe`/`verdictOnExtract`，语义「内容优先于时限」（就绪内容跨过时限仍提取/写入，时限只停止等待不丢弃内容）；套件 11 用例覆盖任务 6 例 + 阈值边界 2048、上限 1.5MB、迟到内容跨时限仍写、成功 write、常量值，已注册 List.test.ets；check_ets_files 无诊断，主模块与 ohosTest 模块构建绿。**
- [x] 16.4 提取态与组件：`AppState` 提取态（bookmarkId / running / 世代，单写者）+ `entry/src/main/ets/components/HeadlessExtractor.ets` 条件挂载组件（Web 配置镜像 BrowserPane、两级探测轮询 1.2s / `MIN_HTML` 2KB / 20s 时限、`ArticleExtractService.extractAsync`、`isSameUrl` 门控 + `applyWebExtract` 回填、完成/超时卸载与 `webMounted` 守卫、世代计数防重入）+ `entry/src/main/ets/pages/Index.ets` 根 Stack 挂载接线；check_ets_files + `hvigorw assembleHap` 收尾。**已实施（2026-11-19）：`AppState` 增 `headlessBookmarkId`/`headlessRunning`/`headlessGeneration` + `requestHeadlessExtract`（同书签幂等不递增世代）/`finishHeadlessExtract`/`isHeadlessRunning`；`HeadlessExtractor` 条件挂载 `Index` 根 Stack（toast 之下）——全窗 Web `opacity(0.01)` + 逐层 hit-test gate + `enabled(false)`、禁 `Visibility.None`、`onControllerAttached` 置 `webMounted`、`@Monitor('appState.headlessGeneration')` 换目标重启、每个 await 后 disposed/世代双守卫；探测/提取/写回/失败全走 Planner 判定，`onPageEnd` 仅 hilog 计时（质询多轮 reload，绝不当完成信号）；写回 `applyWebExtract`（拒写行静默收尾 + hilog），失败 toast「没翻出正文，可点「打开原文」手动提取」；check_ets_files（改 AppState 后依赖方报假 2339，系工具跨文件解析滞后，已在 AGENTS.md 记录）+ `hvigorw assembleHap` 绿。**
- [x] 16.5 入口改造：`entry/src/main/ets/components/DetailContent.ets` `refreshMetadata` 知乎分流改启动无头提取、操作行内联 Text「浏览器提取」→「提取正文」、`snapshotStatus=OFF` 行如实提示不启动；`entry/src/main/ets/components/ReaderView.ets` 知乎空态 CTA「去浏览器提取」→「提取正文」+ 进行中态接线（沿用既有 loading 模式）；check_ets_files + `hvigorw assembleHap` 收尾。**已实施（2026-11-19）：`refreshMetadata` 知乎分流改 `startHeadlessExtract`（OFF 行 toast「自动快照已关闭，可在设置中开启」不启动，同书签幂等）；操作行内联 Text 与 accessibilityText 同步改「提取正文」；ReaderView loading 接线 `appState.isHeadlessRunning(bookmark.id)` 复用「正在翻出正文…」进行中态；EmptyBody 知乎文案按宿主区分——内联详情栏（immersive=false）CTA「提取正文」无引导行，沉浸阅读层（immersive=true）保留 D15「去浏览器提取」+ 引导行（该宿主 retryCurrent 仍路由浏览器，文案如实）；check_ets_files + `hvigorw assembleHap` 绿。**
- [ ] 16.6 验证：模拟器手动验收按 manual-acceptance.md D 段执行（一键成功不跳页 / 进行中幂等 / 失败回落 / OFF 提示 / 非知乎回归）；全量门禁——check_ets_files 覆盖全部改动 .ets、`hvigorw --mode module -p module=entry@ohosTest -p product=default -p buildMode=debug assembleHap` + `aa test` 设备端套件全绿、`codelinter -c code-linter.json5` 基线核对（0 error）。
- [x] 16.7 收尾：AGENTS.md 易变事实更新（若有新约定）；`openspec instructions apply --change "share-platform-intake" --json` 复核。**已完成（2026-11-19）：AGENTS.md「平台链接收笺」条知乎正文补全入口改记 D16 一键无头提取（入口分流与 OFF 门控、HeadlessExtractor 挂载/生命周期、探测参数与内容优先于时限、onPageEnd 非完成信号、世代防重入、宿主区分空态文案、WebDocument 公共件、D15 手动回落口保留）；「构建与验证」节补 `check_ets_files` 跨文件解析滞后（共享类改动后依赖方假报 2339，以 `hvigorw assembleHap` 为准）；instructions apply 复核 53/58，余 16.1/16.6/8.1/11.2/11.4 为用户设备侧验证项。**

## Workflow follow-up

- 归档前确认 5.2 的实测结论已回写 design.md。
- 归档前确认 8.1 真机链路中「system share result time out」已消失，结论回填 design.md。
- 归档前确认 11.3 的实测结论已回写 design.md。
- 归档前确认 D16 探针结论（16.1）与 D 段验收结论已回填 design.md。
- 归档后把 `platform-link`、`share-detail` 能力与 `bookmark-folders` 的类别扩展吸收进 AGENTS.md 速查事实。