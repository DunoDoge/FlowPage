# Proposal

## Why

用户目前只能把 B站、知乎、微信公众号、小红书、抖音等内容平台的收藏逐条复制链接再手动归类，平台分享面板送到 FlowPage 的链接也没有任何平台语义：`b23.tv` 短链要人工点开才认得出是哪个视频，收下后落在「未归类」，事后还要手工建文件夹、拖拽归类。平台最有价值的组织信息——「这条属于哪个收藏夹」——在入口处就丢了。

现在做，是因为分享入口（`ShareAbility` 已收 `general.hyperlink`）与文件夹树（多级父子 + 浏览器语义 `kind`）都已就位，缺的只是平台这一层适配；而完整的平台收藏夹采集（登录态、增量、风控）成本与不确定性都高得多，应当单独立项。本变更只解决「分享进来的这一条」的识别、规范化、归类与回跳。

## What Changes

- 新增平台识别：从 Host 判定 `bilibili`（含 `b23.tv` 短链）、`zhihu`（含 `zhuanlan.zhihu.com`）、微信公众号（`mp.weixin.qq.com`）、小红书（`xiaohongshu.com` 及短链 `xhslink.com`）、抖音（`douyin.com` 及短链 `v.douyin.com`、`iesdouyin.com`）五类来源，其余链接行为不变。
- 新增平台链接规范化：按平台白名单剥离分享参数（B站保留分P等有语义参数，知乎、小红书与抖音丢弃全部分享参数，公众号短链形态剥光参数、长链形态保留 `__biz/mid/idx/sn` 身份参数并剥其余会话与跟踪参数），落库与点开都用干净链接。
- 新增短链展开：`b23.tv/xxxx` 展开为 `www.bilibili.com/video/BVxxx`，`xhslink.com/xxxx` 展开为小红书笔记地址，`v.douyin.com/xxxx` 展开为抖音作品地址（不保证成功，JS 跳转按原链收下）；短链服务不支持 HEAD 时以 GET 读跳转地址；展开失败时按原链接收下，不阻断。
- 新增平台文件夹归类：首次遇到平台链接时按需创建「B站 / 知乎 / 公众号 / 小红书 / 抖音」顶层文件夹（可关闭），并把该条放入；已有同名手工文件夹不被平台覆盖。
- 新增平台文件夹身份：顶层平台文件夹携带 `kind` 新取值（如 `platform:bilibili`），随文件夹同步传播，供导入合并与展示区分；HTML 导出忽略该取值（既有契约不变）。
- 新增反向深链：详情与阅读层「用其他应用打开」优先尝试平台 scheme（`bilibili://` / `zhihu://` / 小红书 `xhsdiscover://` / 抖音 `snssdk1128://`，真机验证），不可用时回落到 https 系统选择器；公众号文章无原生深链，直接走 https。
- 新增元数据策略：公众号文章复用既有 OG 抓取（`og:title/og:description`）出标题，不新增抓取器；小红书、抖音不做平台抓取（登录墙/风控拦截率高），元数据失败回落现状。知乎标题/正文沿用通用抓取并按平台分策 UA（真机实证：知乎 WAF 拦裸浏览器 UA，v3 诚实 UA 复验仍 fetch 级失败，抓取层手段用尽）；正文以阅读层浏览模式「阅读」的 DOM 提取回填作设备侧路径（design.md D13 补充/D14），不对抗平台风控。
- 新增知乎正文一键无头提取：知乎书签正文补全入口一键触发设备侧隐藏渲染与 DOM 提取回填（不打开浏览器、不切换阅读页，design.md D16），失败回落 D15 浏览器手动路径；非知乎行为不变。
- 修改重复分享反馈：`SharePage` 收下已存在链接时不再静默关闭，改为提示「已在库中」并指明所在文件夹。
- 修复分享详情页会话收口：保存成功与取消分别以会话结果码（CLOSE / BACK）经 `UIExtensionContentSession` 结束会话，分享数据解析失败即中止会话，保存失败在页内给出可见反馈；替代销毁扩展上下文的旧收口，消除系统分享面板「system share result time out」。
- **非目标**：不做登录态采集、不做平台收藏夹全量/增量同步、不做批量分享接收、不自动派生标签。平台侧数据获取另立变更。

## Capabilities

### New Capabilities

- `platform-link`: 平台链接在收笺入口的识别、规范化、短链展开、平台文件夹归类与反向深链行为，知乎正文补全入口（浏览器手动提取与一键无头提取）的提取回填行为，以及与手工归类的边界。
- `share-detail`: 分享详情页作为系统分享目标的会话契约：会话结果上报、保存失败页内可见反馈与分享数据解析失败中止。

### Modified Capabilities

- `bookmark-folders`: 文件夹语义类别从「toolbar / unfiled / 普通」扩展为也包含平台类别，且平台类别随同步传播、不参与 HTML 导出的浏览器标记。

## Impact

- 入口：`pages/SharePage.ets`（分享收笺与会话收口）、`shareability/ShareAbility.ets`（会话持有与分享数据读取）、`common/AppState.ets`（会话引用）、`repository/FlowRepository.saveUrl`（归类与去重前置）、`common/UrlUtil.ets`（平台规范化调用点）、`core/service/PlatformLinkResolver.ets`（短链域名集与 GET 回落）。
- 归类：`core/db/FolderDao`（`findOrCreate` 复用、`setKind`）、`repository/FlowRepository.applyTopFolderMark` 附近新增平台标注。
- 回跳：`components/DetailContent.ets`、`components/ReadingShell.ets` 的「用其他应用打开」路径。
- 新增纯函数模块 `common/PlatformLink.ets`，配套 `entry/src/test` 单元测试；设备端补 `SharePage` 链路用例。
- 数据：不新增表与列；`folder.kind` 使用既有自由字符串通道。旧库无迁移。
- 已知限制：旧库中带分享参数的 B站链接与规范化后的新 key 不一致，需用平台稳定标识做一次兜底查重，否则会重复一条；公众号短链与长链两形态互不可离线推导，抖音短链未展开时无法提取作品 id，跨形态查重不在本变更承诺内（公众号同形态内按 token/`sn` 去重）。
- 依赖：`@ohos.net.http`（既有）、`@kit.AbilityKit` 的 `startAbility`（既有），无新增权限。