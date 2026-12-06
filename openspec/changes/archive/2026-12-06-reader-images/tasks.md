# Tasks

## 1. 数据模型与快照格式

- [x] 1.1 在 `entry/src/main/ets/model/Article.ets` 新增 `IMAGE` 块类型与地址/替代文本/宽高字段；`plainText`、`charCount`、`truncate` 跳过图片块。验证：新增/更新 `entry/src/ohosTest` 纯函数用例（图片块不计字符、不被文字截断误伤、顺序保持）并在设备端套件通过；以 check_ets_files + `hvigorw assembleHap` 构建通过收尾。
- [x] 1.2 在 `entry/src/main/ets/core/service/ArticleCodec.ets` 增加 `FLOWPAGE-ARTICLE-3` 编解码：`img` 行携带地址/替代文本/宽高，非法行跳过；V1/V2 快照保持可读。验证：round-trip、旧版本兼容、坏行容错用例通过；以 check_ets_files + `hvigorw assembleHap` 收尾。
- [x] 1.3 在 `entry/src/main/ets/core/service/SnapshotStore.ets` 增加按书签隔离的图片目录路径与清理入口，并在 `entry/src/main/ets/repository/FlowRepository.ets` 的彻底删除、过期清理、清空三处调用点接入。验证：用例覆盖清理后目录不存在；以 check_ets_files + `hvigorw assembleHap` 收尾。

## 2. 通用站点与公众号抽取

- [x] 2.1 在 `entry/src/main/ets/core/parser/ArticleExtractor.ets` 的 BlockScanner 增加 `img` 处理：先 flush 文字缓冲再插入图片块；地址按 `data-src`/`data-original`/`data-actualsrc`/`srcset`/`src` 优先级取值，`srcset` 取最大宽度候选，相对地址经 `resolveHttpUrl` 绝对化；过滤非 http(s)、`data:`、小于可读阈值的图片；单篇图片上限 100。验证：新增用例覆盖公众号懒加载、srcset、相对地址、过滤、图文顺序、上限截断；以 check_ets_files + `hvigorw assembleHap` 收尾。
- [x] 2.2 回归确认图片 URL 不经过 `normalizeUrl` 规范化（`wx_fmt` 等参数保留）。验证：用例断言抓取结果中的图片地址与源地址参数一致；以 check_ets_files + `hvigorw assembleHap` 收尾。

## 3. 微博图文同源抽取

- [x] 3.1 在 `entry/src/main/ets/common/WeiboDom.ets` 把注入脚本改为「选中正文节点后同节点收集文本与图片」，以不可见分隔符协议返回；新增纯函数解析与图片规范化（协议相对补全、`/orj360/`→`/mw2000/` 且 gif 不动、排除 emoji/头像/播放器封面）。验证：设备端用例覆盖九宫格顺序、转发不混入、规范化、过滤、无正文返回空；以 check_ets_files + `hvigorw assembleHap` 收尾。
- [x] 3.2 在 `entry/src/main/ets/components/ReadingShell.ets` 接线新契约：文本经既有清理后成段落在前、图片块在后组成文档；解析失败按既有「提取失败」语义处理，不回退整页。验证：真机对一条微博执行「打开并提取」确认图文落库；以 check_ets_files + `hvigorw assembleHap` 收尾。

## 4. 图片下载与本地缓存

- [x] 4.1 新增 `entry/src/main/ets/core/service/ReaderImageCache.ets`：下载队列并发 3、带文章页 Referer 与平台 UA、超时失败回调、同 URL 去重、落盘 `filesDir/snapshots/images/<bookmarkId>/<sha256>.<ext>`（扩展名由 Content-Type 推导）。验证：纯函数（文件名、扩展名映射、队列调度）用例通过；真机验证下载与二次打开命中缓存不发请求；以 check_ets_files + `hvigorw assembleHap` 收尾。
- [x] 4.2 提供缓存存在性查询与单文件重试入口，供渲染层调用。验证：用例覆盖已缓存跳过与失败后可重试；以 check_ets_files + `hvigorw assembleHap` 收尾。

## 5. 阅读层图片渲染

- [x] 5.1 在 `entry/src/main/ets/components/ReaderView.ets` 渲染图片块：本地 `file://` URI、原生宽高 `aspectRatio` 占位、无宽高保守占位后一次性重排、失败占位可点重试、`onVisibleAreaChange` 触发下载、`ForEach` 键值包含图片地址；图片不进入文字选择复制。验证：真机打开公众号图文确认占位稳定、失败重试可用；以 check_ets_files + `hvigorw assembleHap` 收尾。
- [ ] 5.2 回归位置恢复、搜索跳转与进度：图片加载不造成恢复偏移；leaf500 大页尾部恢复按既有方法复测。验证：真机/模拟器实测记录（`uitest dumpLayout` 节点数、`VmRSS`），异常时按设计 D8 调整占位策略；以 check_ets_files + `hvigorw assembleHap` 收尾。

## 6. 全屏图片查看器

- [x] 6.1 在 `entry/src/main/ets/common/AppState.ets` 增加查看器意图（图片集合 + 下标），并在 `entry/src/main/ets/pages/Index.ets` 根部 Stack 渲染全屏覆盖层：深色背景、点空白/返回键关闭、无障碍标签、关闭不改变阅读层滚动位置。验证：真机各断点（手机/两栏/三栏）打开关闭确认层级与返回行为；以 check_ets_files + `hvigorw assembleHap` 收尾。
- [x] 6.2 实现手势与切换：双指缩放、双击放大、放大后拖动、长图上下滚动、左右切换本篇图片且到边界不回绕、单图无切换。验证：真机逐项手势验收；以 check_ets_files + `hvigorw assembleHap` 收尾。

## 7. 保存与分享图片

- [x] 7.1 查看器长按菜单接入保存：`photoAccessHelper.showAssetsCreationDialog` 写入系统相册，取消与失败给出提示，不新增权限。验证：真机保存后相册出现图片、取消路径有提示；以 check_ets_files + `hvigorw assembleHap` 收尾。
- [x] 7.2 扩展 `entry/src/main/ets/common/ShareOut.ets` 支持单张图片记录（按扩展名映射 UTD，携带本地文件 URI），接入查看器长按分享。验证：真机分享面板出现并携带图片文件，接收方可见；以 check_ets_files + `hvigorw assembleHap` 收尾。

## 8. 阅读图片开关

- [x] 8.1 在 `entry/src/main/ets/pages/SettingsPage.ets` 增加「阅读时加载图片」开关并持久化，默认开启；`ReaderView` 读取开关：关闭后不发起下载、显示已隐藏占位、不打开查看器；文案如实说明从原站下载且只存本机。验证：真机验证默认值、关闭后无图片请求、重启保持；以 check_ets_files + `hvigorw assembleHap` 收尾。

## 9. 集成验收

- [ ] 9.1 平台矩阵端到端：通用博客（HTTP）、公众号（HTTP）、知乎（D14 提取）、微博（提取）各一条带图文章，确认图文顺序、离线二次打开、彻底删除后目录清空。验证：真机逐平台走查并记录结果。
- [ ] 9.2 性能与内存：图片密集文章首屏布局在预算内，20 次下钻与长文滚动无阻塞心跳异常；按实测 `VmRSS` 决定是否引入按目标尺寸解码。验证：按 AGENTS 性能约束口径记录数据。
- [ ] 9.3 清理链路：彻底删除、过期清理、清空全部数据后 `filesDir/snapshots/images/` 无残留。验证：设备端用例或 `hdc shell` 检查目录。
- [x] 9.4 文档：在 `AGENTS.md` 增补正文图片（reader-images）事实条并引用 `openspec/specs/reader-images/`；如阅读架构有变同步 `docs/wiki/`。验证：全量内链 grep 校对通过。

## 10. 平台取图修复（真机反馈）

- [x] 10.1 微博配图改从正文节点所在卡片收集（向上最近含配图容器的祖先，带文本体量护栏），修复只扫文本节点导致的整组漏图；`WeiboDom` 脚本更新并以 check_ets_files + `hvigorw assembleHap` 收尾。
- [x] 10.2 新增 `needsVisibleExtract` 并把 B站动态/opus 并入「打开并提取」可见会话，视频/番剧保持 view-only；`DetailContent`/`ReaderView` 接入并以 check_ets_files + `hvigorw assembleHap` 收尾。
- [x] 10.3 下载器兜底：Referer 源站根地址重试、http→https、微博尺寸档 `mw2000→large→orj360`、200 拦截页首字节拒绝与响应码 hilog；纯函数用例覆盖并以 check_ets_files + `hvigorw assembleHap` 收尾。
- [x] 10.4 修复微博桥接转义：`runJavaScriptExt` 返回 JSON 转义串（`\u001F`/`\"`/`\n` 字面量），`parseWeiboPostBody` 检测标记后整体还原再解析；用例覆盖真机原始串并以 check_ets_files + `hvigorw assembleHap` 收尾。
- [x] 10.5 修复 http 明文图源中断兜底链：单次尝试异常隔离、候选 https 优先、Referer 依次回落页面→源站根→不带，失败地址记入内存失败集（`force` 重试才重新联网）；更新纯函数用例并以 check_ets_files + `hvigorw assembleHap` 收尾。
- [x] 10.6 修复微博桥接外层 JSON 引号：`parseWeiboPostBody` 在整体还原后 `stripBridgeWrapper` 去外层引号、图片段 `trimImagePart` 兜底，修复最后一张图地址带 `"` 导致全尺寸 404；用例覆盖真机原始串。
- [x] 10.7 修复空 Referer 候选被 `addUnique` 丢弃：`refererCandidates` 改用允许空串的 `addCandidate`，短链文章（xhslink.cn）第三档不带 Referer 成功取图；用例覆盖候选顺序。
- [x] 10.8 `<picture>` 整组只产出一个图片块（img 可用取 img、否则首个 source），并按去掉 OSS `@` 变换后的基址去重 avif/webp/裸源重复；用例覆盖多格式组、source 回退与变换去重。
- [x] 10.9 B站动态短链：`FlowRepository.saveUrl` 落库前 `PlatformLinkResolver.expand`；`samePlatformPage` 覆盖 BILIBILI（忽略 m./www. 漂移、短链同平台放行）；`applyMetadata` 对 `bilibiliVisible` 只取元数据、不再二次抓取写裸 HTTP 残壳；设备端用例覆盖平台身份匹配。

## 11. 两轴审查修复

- [x] 11.1 标准轴：查看器硬编码色改 `app.color.viewer_*` 成对 token；操作 chip 热区扩到 48vp；`naturalRatio` 下沉 `ReaderImageCache`；缓存哈希改名 `fileKeyOf`（避免与抽取去重 `imageKeyOf` 同名异义）；删除未使用的 `altText` 参数；查看器五字段意图收成 `ImageViewerRequest`（AppState/Index/ImageViewer）。
- [x] 11.2 规格轴：`IMAGE_DECOR_TOKENS` 补 `video/player/cover`；微博注入图片受 100 上限约束；临时阅读页图片目录固定 `temp`；图片占位 `copyOption(CopyOptions.None)` 不进入复制；Referer 尝试改为 URL 外层顺序，确保空 Referer 在 `MAX_ATTEMPTS` 内可达；`ShareOut.shareImage` 异步失败回调可见提示；修 `LocalUnit.test.ets` 残留 `weiboPostTextScript` 导入；`/dynamic` 纳入 B站可见提取并补文档/用例。
- [x] 11.3 门禁：check_ets_files、`hvigorw assembleHap`、ohosTest assembleHap、codelinter、设备端 `aa test`（326/326）。

## Workflow follow-up

- 全部任务完成后运行 `openspec validate reader-images` 并归档变更。
- 归档后把影响速查事实的结论吸收进 AGENTS.md。
