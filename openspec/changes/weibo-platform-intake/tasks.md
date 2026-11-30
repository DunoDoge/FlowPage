# Tasks

## 1. 基线对齐

- [x] 1.1 确认实现基线为 HEAD 的五平台版本：检查 `entry/src/main/ets/common/PlatformLink.ets` 仍有 `WECHAT_MP` / `XIAOHONGSHU` / `DOUYIN` 与五平台 Host 集合，`entry/src/main/ets/core/service/PlatformLinkResolver.ets` 仍用 rcp 跟随跳转读 `effectiveUrl`；若工作区仍是未提交的平台回退改动，先与用户确认恢复方式再继续；验证方式：`git diff -- entry/src/main/ets/common/PlatformLink.ets entry/src/main/ets/core/service/PlatformLinkResolver.ets` 不再包含删除五平台或改回 http 读 Location 的差异。
- [x] 1.2 在基线版本上跑一次构建门禁，确认起点为绿；验证方式：`check_ets_files` 与 `hvigorw assembleHap` 均无 ArkTS 错误。

## 2. 微博识别与规范化规则

- [x] 2.1 在 `entry/src/main/ets/common/PlatformLink.ets` 增加 `PlatformKind.WEIBO = 6` 与 `WEIBO_HOSTS`（`weibo.com`、`m.weibo.cn`、`weibo.cn`），`detectPlatform` 命中子域（含 `video.weibo.com`）即返回微博；`t.cn` MUST NOT 进入该集合；验证方式：`entry/src/test/PlatformLink.test.ets` 新增用例覆盖 PC 长链、移动详情、旧站 `weibo.cn`、`video.weibo.com` 子域，以及 `t.cn` 不判定为微博。
- [x] 2.2 增加微博形态正则并接入 `canonicalize`：正文形态（`/detail/<id>`、`/status/<id>`、`/<uid>/<mid>`）丢弃全部 query；`ttarticle/p/show` 仅保留 `id`；`tv/show/<fid>` 与 `video.weibo.com/show` 仅保留 `fid`；验证方式：纯函数用例断言带 `from/wvr/mod/type/share_from` 的输入被剥净、两类身份参数被保留、非微博链接原样返回。
- [x] 2.3 在 `platformKeyOf` 与 `platformTokenOf` 增加微博分支：PC 形态用 mid、移动形态用数字 status id、头条文章用 `id`、视频用 `fid`，未识别形态回落 `weibo:<path>`；验证方式：用例断言同形态不同分享参数得到同一键、不同 mid/不同 id 得到不同键、token 可用于 `LIKE` 兜底。
- [x] 2.4 在 `folderNameOf`、`platformKindTag`、`platformOfKindTag` 增加微博分支：「微博」、`platform:weibo`、双向映射一致；验证方式：纯函数用例覆盖正反映射与未知 `kind` 回落 `NONE`。
- [x] 2.5 在 `appUriOf` 增加微博分支，返回 `sinaweibo://detail?mblogid=<标识>`（PC 用 mid、移动用数字 id，无可承载标识时返回空串）；验证方式：纯函数用例断言两种形态生成的 scheme 字符串，空标识形态返回空串。
- [x] 2.6 在 `AGENTS.md` 的「平台链接收笺」条目补充微博 Host 清单、`t.cn` 展开专用语义与 `platform:weibo`；验证方式：`grep -n "微博\|t.cn\|platform:weibo" AGENTS.md` 命中且与 `openspec/specs/platform-link/spec.md` 表述一致。
- [x] 2.7 收尾本组改动；验证方式：`check_ets_files` 与 `hvigorw assembleHap` 通过，并跑 `hvigorw test` 的 `PlatformLinkTest`（本机缺 previewer 包时记录限制，由任务 4 的设备端套件覆盖同一函数）。

## 3. 短链展开

- [x] 3.1 在 `isShortLink` 的域名集合加入 `t.cn`，`PlatformLinkResolver` 结构不改；验证方式：纯函数用例覆盖 `t.cn`、`b23.tv`、`xhslink.com`、`xhslink.cn`、`v.douyin.com` 返回 `true`，普通 `weibo.com` 长链返回 `false`。
- [ ] 3.2 验证分享入口的展开后归类链路：`pages/SharePage.ets` 展开 `t.cn` 得到微博地址时保存展开结果并归入「微博」，展开到非微博 Host 时按普通链接收下且不建「微博」文件夹；验证方式：设备端分享两条 `t.cn`（微博与非微博各一），断言落库 URL、文件夹归属与是否新建文件夹。
- [x] 3.3 收尾本组改动；验证方式：`check_ets_files` 与 `hvigorw assembleHap` 通过。

## 4. 归类与去重

- [ ] 4.1 在 `entry/src/ohosTest/ets/test/PlatformIntake.test.ets` 增加微博同形态兜底去重用例：旧库已有带分享参数的 `weibo.com/<uid>/<mid>`，再次收下规范化地址时 `created=false` 且总数不变；验证方式：设备端 `aa test` 该套件通过。
- [ ] 4.2 增加微博归类用例：已有「微博」平台文件夹时自动归入、同名手工文件夹不被改写 `kind`、开关关闭且无文件夹时落未归类；验证方式：设备端套件断言 `folderId` 与 `folderName` 符合规格。
- [x] 4.3 在 `AGENTS.md` 平台条目补充微博文件夹名、`kind` 取值与「PC mid / 移动数字 id 跨形态不承诺去重」的限制；验证方式：`grep -n "微博" AGENTS.md` 与规格 `平台标识兜底去重` 需求表述一致。
- [ ] 4.4 收尾本组改动；验证方式：`check_ets_files` 与 `hvigorw assembleHap` 通过。

## 5. 原生回跳

- [ ] 5.1 真机安装微博客户端后验证 `sinaweibo://detail?mblogid=<mid>` 与数字 id 两种标识能否唤起对应微博详情；验证方式：在设备上分别 `aa start -U` 两种 scheme，记录结果；不被接受时保持 `appUriOf` 返回空串走 https（design.md D6 备选）。
- [ ] 5.2 验证 `common/OpenExternal.ets` 对微博条目的失败回落：未装微博或 scheme 失败时走 https 系统选择器，界面不报错不卡住；验证方式：设备端在详情页点「用其他应用打开」，记录两种安装状态下的行为。
- [x] 5.3 收尾本组改动；验证方式：`check_ets_files` 与 `hvigorw assembleHap` 通过。

## 6. 集成验证

- [ ] 6.1 设备端走完整分享链路：PC 微博长链、`m.weibo.cn/detail/<id>`、`t.cn` 短链、头条文章、`video.weibo.com` 视频各一条，断言识别、规范化（落库无分享参数）、归类、重复分享提示均符合 `openspec/changes/weibo-platform-intake/specs/platform-link/spec.md`；验证方式：手工分享记录结果，异常采集 hilog（`flowpage` TAG）回填本任务。
- [ ] 6.2 全量设备端回归：验证方式：`hvigorw --mode module -p module=entry@ohosTest -p product=default -p buildMode=debug assembleHap` 构建成功，安装后 `hdc shell aa test -b com.dunodoge.flowpage -m entry_test -s unittest OpenHarmonyTestRunner -s timeout 90000` 全部通过并记录用例总数。
- [x] 6.3 静态检查：验证方式：`codelinter -c code-linter.json5` 未新增 error。

## 7. 访客墙守卫与微博正文提取

- [x] 7.1 新增 `entry/src/main/ets/common/BlockedPage.ets` 的 `isBlockedPage(title, html)`，命中 `Sina Visitor System`、`访问验证`、`安全验证`、`passport.weibo.com/visitor`、`visitor/genvisitor` 时返回 true；验证方式：`entry/src/test/BlockedPage.test.ets` 覆盖命中与正常页不误判，设备端 `PlatformLink.test.ets` 同步补 `detectsVisitorWalls`（待 6.2 回归）。
- [x] 7.2 `entry/src/main/ets/core/service/MetadataService.ets` 在解析标题后判定拦截页，命中即 `success=false` 并清空标题、跳过正文抽取；验证方式：代码审阅确认判定位于 `includeSnapshot` 分支之前，`hvigorw assembleHap` 通过。
- [x] 7.3 `entry/src/main/ets/repository/FlowRepository.ets` 的 `applyMetadata` 对微博直接返回 FAILED、不调用 `MetadataService.fetch`；验证方式：代码审阅确认微博分支位于 B站/通用抓取之前，构建通过。
- [x] 7.4 `entry/src/main/ets/components/DetailContent.ets`、`ReaderView.ets`、`ReadingShell.ets` 的知乎专用判定改为「知乎或微博」：详情栏 label/CTA「提取正文」、沉浸层「去浏览器提取」、`retryCurrent` 分流浏览器；验证方式：`grep -n "supportsHeadlessExtract"` 三处接线一致，构建通过。
- [x] 7.5 `entry/src/main/ets/components/HeadlessExtractor.ets` 注释改为平台无关，`AGENTS.md` 补访客墙守卫与微博无头提取事实；验证方式：`grep -n "微博" AGENTS.md` 命中且与增量规格一致。
- [x] 7.6 收尾本组改动；验证方式：`hvigorw assembleHap` 与设备端 `ohosTest` 编译均通过。
- [ ] 7.7 设备端验证：微博详情栏「提取正文」在 ArkWeb 未登录状态下是否可拿到正文、访客系统重定向时是否按失败提示、既有快照是否保持不变；验证方式：真机逐项记录，异常采集 hilog（`headless` 相关行）回填 design.md D10 与 Open Questions。

## 8. 微博正文范围与标题守卫

- [x] 8.1 `entry/src/main/ets/core/parser/ArticleExtractor.ets` 新增 `largestWeiboPost`：识别 `node-type=feed_list_content`、`class=weibo-text`、`class=WB_text` 的主帖容器并优先返回，跳过通用「候选需覆盖正文一半」门槛；验证方式：`entry/src/test/LocalUnit.test.ets` 新增微博整页框架用例与短微博用例，断言只保留主帖、不含热搜/评论/推荐。
- [x] 8.2 `entry/src/main/ets/repository/FlowRepository.ets` 的 `saveUrl` 清洗分享入口标题：命中拦截页标题时存空标题；验证方式：设备端 `PlatformIntake.test.ets` 新增 `dropsVisitorWallTitleOnSave`。
- [x] 8.3 `FlowRepository.applyWebExtract` 在重新提取时把存量拦截页标题重置为域名，其余覆盖规则不变；验证方式：代码审阅确认重置分支位于标题覆盖之前，构建通过。
- [x] 8.4 收尾本组改动；验证方式：`hvigorw assembleHap` 与设备端 `ohosTest` 编译均通过。
- [ ] 8.5 设备端验证：对一条微博重新「提取正文」，断言快照只含主帖、脏标题被重置为域名；验证方式：真机操作后检查正文首尾与标题，异常采集 hilog。

## 9. 渲染后主帖文本与回填门控

- [x] 9.1 新增 `entry/src/main/ets/common/WeiboDom.ets`：`weiboPostTextScript` 在渲染后的页面内按 `feed_list_content`/`weibo-text`/`WB_text` 取最大可见文本，`cleanWeiboPostText` 过滤导航、热搜、播放器与访客错误行；验证方式：`LocalUnit.test.ets` 新增 `cleansWeiboRenderedPageChrome`，断言只保留正文。
- [x] 9.2 `HeadlessExtractor.extract` 对微博先取渲染后主帖文本并直接构造 `ArticleDocument.fromPlainText`；取不到时判失败，MUST NOT 把整页框架写入；验证方式：代码审阅确认失败分支位于 `applyWebExtract` 之前，构建通过。
- [x] 9.3 `ReadingShell.extractFromWeb` 同样走主帖文本，未命中时提示失败且不写回；验证方式：代码审阅确认两条路径共用 `WeiboDom`，构建通过。
- [x] 9.4 微博回填门控改用 `platformKeyOf` 比较，忽略 `from`/`#comment` 等分享噪音；验证方式：代码审阅确认 `HeadlessExtractor` 与 `ReadingShell` 均不再对微博使用 `isSameUrl`。
- [x] 9.5 `FlowRepository.saveUrl` 在已存在分支自愈访客墙标题（重置为域名），覆盖反复保存路径；验证方式：代码审阅确认自愈发生在 `existing` 返回之前，构建通过。
- [x] 9.6 收尾本组改动；验证方式：`hvigorw assembleHap` 与设备端 `ohosTest` 编译均通过。
- [ ] 9.7 设备端验证：重装后用复现链接点「提取正文」，断言快照只含主帖、无导航/热搜/播放器/评论；若选择器未命中应提示失败而非写入整页，记录实际命中的选择器并回填 design D10。

## Workflow follow-up

- 归档后在 `openspec/specs/platform-link/spec.md` 同步微博相关需求文本，并复核 `AGENTS.md` 的易变事实。