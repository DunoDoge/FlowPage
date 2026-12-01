# Proposal

## Why

用户反馈微博也应作为可识别的导入来源。当前微博链接（`weibo.com/{uid}/{mid}`、`m.weibo.cn/detail/{id}`、`t.cn` 短链）在收笺入口被当作普通链接：不归类、不去重，同一微博从 PC 与手机分享会变成两条，分享面板送来的 `t.cn` 短链还要人工点开才知道去向。微博是国内内容平台中与已支持的知乎、小红书同一量级的高频来源，缺口在入口处就丢了平台语义。

现在做，是因为平台收笺的五条通用管道（Host 识别、参数规范化、短链展开、文件夹归类、稳定标识兜底去重、原生回跳）已随 B站/知乎/公众号/小红书/抖音 落地（见 `openspec/specs/platform-link/`），微博只需补规则分支，不需要新增数据表、同步字段或权限。

## What Changes

- 新增微博平台识别：`weibo.com` 及其子域（含 `video.weibo.com`）、`m.weibo.cn`、`weibo.cn` 归为微博；`t.cn` 只作为短链展开入口，不单独判定为微博——展开后按最终 Host 归类，避免把新浪其它业务（新闻、博客）的 `t.cn` 短链误归「微博」。
- 新增微博链接规范化：剥离 `from/wvr/mod/type/share_from/...` 分享与跟踪参数；`weibo.com/ttarticle/p/show?id=…` 保留 `id`、`weibo.com/tv/show/…` 与 `video.weibo.com/show?fid=…` 保留 `fid`，其余形态丢弃全部 query。
- 新增短链展开：`t.cn/<code>` 加入 `isShortLink` 域名集合，复用现有 rcp 跟随跳转与 2s 超时；展开失败按原链接收下、不阻断。
- 新增平台文件夹归类：文件夹名「微博」，`folder.kind` 取值 `platform:weibo`；归类与自动创建策略完全沿用既有开关与「不改写同名手工文件夹」语义。
- 新增稳定标识兜底去重：PC 形态按 mid、移动形态按数字 status id 生成平台键，用于旧库带分享参数链接的第二次存在性判定；两种形态互不可离线推导，跨形态查重按既有先例声明为限制。
- 新增原生回跳候选：`sinaweibo://detail?mblogid={mid}`（真机验证通过后启用），失败自动回落 https，外跳函数与回落链路复用 `common/OpenExternal.ets`。
- 微博元数据：不新增平台专用抓取器，`applyMetadata` 跳过微博的裸 HTTP 抓取；新增通用拦截页守卫，访客/登录页不得污染标题与正文。正文补全复用知乎的设备侧一键无头提取（隐藏渲染 + DOM 提取回填），失败保留「打开原文 → 阅读模式」手动路径；已入库的脏标题不处理。
- **非目标**：不做微博账号登录、不做收藏夹全量/增量同步、不做超话/话题等非单条内容实体的归类、不接微博访客 cookie 抓取。

## Capabilities

### New Capabilities

无。微博接入是既有平台能力的一个来源扩展，不引入新的系统行为边界。

### Modified Capabilities

- `platform-link`: 平台来源识别、链接规范化、短链展开、平台文件夹归类、稳定标识兜底去重、原生应用回跳六项需求的平台清单从「B站/知乎/公众号/小红书/抖音」扩展到包含微博，并声明 `t.cn` 的展开专用语义与微博跨形态去重限制。

## Impact

- 规则层：`entry/src/main/ets/common/PlatformLink.ets`（枚举、Host 集合、形态正则、规范化白名单、平台键/token、文件夹名、`kind` 标签、`appUriOf`）。
- 短链：`entry/src/main/ets/core/service/PlatformLinkResolver.ets` 走既有 `isShortLink` 判定，仅域名集合变化。
- 归类与去重：`entry/src/main/ets/repository/FlowRepository.ets` 的 `saveUrl` 链路无结构性改动，沿用 `canonicalize` / `platformKeyOf` / `platformTokenOf` / `resolvePlatformFolder`。
- 入口：`entry/src/main/ets/pages/SharePage.ets` 的展开调用点不变；批量粘贴与拖入路径保持「不展开、不归类」，需在规格中与分享路径区分。
- 测试：`entry/src/test/PlatformLink.test.ets` 与 `entry/src/test/BlockedPage.test.ets`（纯函数）、`entry/src/ohosTest/ets/test/PlatformIntake.test.ets`（设备端归类与去重）。
- 拦截页：新增 `entry/src/main/ets/common/BlockedPage.ets`，接入 `MetadataService.fetch`；`FlowRepository.applyMetadata` 增加微博跳过分支。
- 无头提取复用：`entry/src/main/ets/components/DetailContent.ets`、`ReaderView.ets`、`ReadingShell.ets` 的知乎专用分流泛化为「知乎或微博」，`HeadlessExtractor` 提取逻辑不变。
- 文档：`openspec/specs/platform-link/spec.md` 归档同步；`AGENTS.md` 的平台收笺事实条目追加微博、`t.cn`、访客墙守卫与无头提取平台范围。
- 数据与依赖：不新增表/列/权限/第三方依赖；无旧库迁移。