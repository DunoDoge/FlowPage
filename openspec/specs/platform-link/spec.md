# platform-link Specification

## Purpose

约束 B站、知乎、微信公众号、小红书、抖音、微博等平台链接在收笺入口的处理：如何识别来源平台、如何把分享链接还原成稳定可点开的地址、收下后落到哪个文件夹，以及从应用回跳平台原生应用的路径，保证「分享一条就归好类」在不打扰手工分类的前提下成立。

## Requirements

### Requirement: 平台来源识别

收笺入口 SHALL 依据链接 Host 判定来源平台：`bilibili.com` 及其子域、`b23.tv` 归为 B站；`zhihu.com` 及其子域（含 `zhuanlan.zhihu.com`）归为知乎；`mp.weixin.qq.com` 归为微信公众号；`xiaohongshu.com` 及其子域、`xhslink.com`、`xhslink.cn` 归为小红书；`douyin.com` 及其子域（含 `v.douyin.com` 短链）、`iesdouyin.com` 归为抖音；`weibo.com` 及其子域（含 `video.weibo.com`）、`m.weibo.cn`、`weibo.cn` 归为微博。`t.cn` 是新浪通用短链服务，MUST NOT 单独判定为微博来源，仅参与短链展开。未命中任何平台的链接 MUST 保持既有收笺行为，不建平台文件夹、不改写链接。

#### Scenario: 识别 B站长链与短链
- **WHEN** 用户分享 `https://www.bilibili.com/video/BV1xx411c7mD` 或 `https://b23.tv/abcd123`
- **THEN** 该条被判定为 B站来源

#### Scenario: 识别知乎回答与专栏
- **WHEN** 用户分享 `https://www.zhihu.com/question/123/answer/456` 或 `https://zhuanlan.zhihu.com/p/789`
- **THEN** 该条被判定为知乎来源

#### Scenario: 识别公众号文章
- **WHEN** 用户分享 `https://mp.weixin.qq.com/s?__biz=…&mid=…&idx=…&sn=…` 长链或 `https://mp.weixin.qq.com/s/AbCdEf123` 短链
- **THEN** 该条被判定为微信公众号来源

#### Scenario: 识别小红书笔记与短链
- **WHEN** 用户分享 `https://www.xiaohongshu.com/explore/64f0abc…`、`https://xhslink.com/abcd` 或 `https://xhslink.cn/o/…`
- **THEN** 该条被判定为小红书来源

#### Scenario: 识别抖音作品与短链
- **WHEN** 用户分享 `https://www.douyin.com/video/7301234567890123456`、`https://www.iesdouyin.com/share/video/7301234567890123456` 或 `https://v.douyin.com/iRNBh7kx/`
- **THEN** 该条被判定为抖音来源

#### Scenario: 识别微博长链
- **WHEN** 用户分享 `https://weibo.com/1642591402/NabcdEfGh`、`https://m.weibo.cn/detail/5012345678901234` 或 `https://weibo.cn/status/5012345678901234`
- **THEN** 该条被判定为微博来源

#### Scenario: t.cn 短链不直接判定为微博
- **WHEN** 用户分享一条 `https://t.cn/A6abcdEFG` 短链
- **THEN** 该链接本身不判定为微博来源；展开成功后按最终地址的 Host 判定平台，展开失败时按普通链接收下

#### Scenario: 非平台链接不受影响
- **WHEN** 用户分享一个普通博客链接
- **THEN** 收下结果与变更前一致，不创建任何平台文件夹，URL 不被平台规则改写

### Requirement: 平台链接规范化

平台链接 SHALL 在落库前按平台规则去除分享与跟踪参数：B站保留分P等有定位语义的参数，知乎去除全部分享参数，公众号短链形态去除全部参数、长链形态保留 `__biz/mid/idx/sn` 身份参数并去除其余会话与跟踪参数，小红书笔记地址（`explore/<id>`、`discovery/item/<id>`）保留 `xsec_token` 与 `app_platform` 身份/访问参数并去除其余分享参数，抖音去除全部分享参数（作品 id 在路径中，无定位参数），微博去除全部分享与跟踪参数（`from`、`wvr`、`mod`、`type`、`share_from` 等），仅头条文章形态保留 `id`、视频形态保留 `fid` 作为身份参数；落库地址与打开地址 SHALL 使用规范化后的地址。非平台链接 MUST NOT 应用该规则。

#### Scenario: 去除 B站分享参数
- **WHEN** 用户分享 `https://www.bilibili.com/video/BV1xx411c7mD?spm_id_from=333.1007&vd_source=abc`
- **THEN** 落库地址为 `https://www.bilibili.com/video/BV1xx411c7mD`，打开该书签时不再携带分享参数

#### Scenario: 保留 B站分P定位
- **WHEN** 用户分享带 `p=3` 的 B站视频地址
- **THEN** 规范化结果保留 `p=3`，打开后定位到第 3 个分P

#### Scenario: 去除知乎分享参数
- **WHEN** 用户分享带 `utm_psn`、`utm_source` 等参数的知乎回答地址
- **THEN** 落库地址不含这些参数

#### Scenario: 剥离公众号会话参数
- **WHEN** 用户分享带 `scene`、`sessionid`、`clicktime` 等参数的公众号长链地址
- **THEN** 落库地址保留 `__biz/mid/idx/sn`，不含这些会话与跟踪参数

#### Scenario: 公众号短链形态剥光参数
- **WHEN** 用户分享带 `scene` 等参数的 `mp.weixin.qq.com/s/<token>` 地址
- **THEN** 落库地址不含任何参数

#### Scenario: 剥离小红书分享参数、保留身份参数
- **WHEN** 用户分享带 `xhsshare`、`appuid`、`xsec_source` 等参数及 `xsec_token`、`app_platform` 的小红书笔记地址
- **THEN** 落库地址保留 `xsec_token` 与 `app_platform`（丢失 `xsec_token` 会令笔记退化为登录墙），不含其余分享参数

#### Scenario: 剥离抖音分享参数
- **WHEN** 用户分享带 `u_code`、`previous_at` 等参数的抖音作品地址
- **THEN** 落库地址不含这些参数

#### Scenario: 剥离微博分享参数
- **WHEN** 用户分享 `https://weibo.com/1642591402/NabcdEfGh?from=page_100505_profile&wvr=6&mod=noticeboard&type=comment`
- **THEN** 落库地址为 `https://weibo.com/1642591402/NabcdEfGh`，不含这些分享与跟踪参数

#### Scenario: 微博头条文章保留身份参数
- **WHEN** 用户分享 `https://weibo.com/ttarticle/p/show?id=2309404900000000000000&from=feed`
- **THEN** 落库地址保留 `id` 且不保留 `from`，打开后仍能定位该文章

#### Scenario: 微博视频保留 fid
- **WHEN** 用户分享 `https://video.weibo.com/show?fid=1034:4900000000000000&from=share`
- **THEN** 落库地址保留 `fid` 且不保留 `from`

### Requirement: 短链展开

收笺入口 SHALL 尝试把平台短链（B站 `b23.tv`、小红书 `xhslink.com`/`xhslink.cn`、抖音 `v.douyin.com`、微博 `t.cn`）展开为最终地址——跟随跳转并读取最终 URL（`@ohos.net.http` 的 `maxRedirects: 0` 在收到 3xx 时抛 2300047 而不返回响应，Location 不可读，MUST NOT 依赖该路径读取跳转地址）；展开 MUST 有超时与失败回落，失败时按原链接收下且不阻断收笺。

#### Scenario: 短链展开成功
- **WHEN** 用户分享 `https://b23.tv/abcd123` 且服务端返回视频地址
- **THEN** 该书签保存展开后的 `www.bilibili.com/video/...` 地址

#### Scenario: 小红书短链展开成功
- **WHEN** 用户分享 `https://xhslink.com/abcd` 或 `https://xhslink.cn/o/…` 且服务端返回笔记地址
- **THEN** 该书签保存展开后的 `www.xiaohongshu.com/...` 地址

#### Scenario: 抖音短链展开成功
- **WHEN** 用户分享 `https://v.douyin.com/iRNBh7kx/` 且服务端返回作品地址
- **THEN** 该书签保存展开后的 `www.douyin.com/video/...` 或 `www.iesdouyin.com/share/video/...` 地址

#### Scenario: 微博短链展开成功
- **WHEN** 用户分享 `https://t.cn/A6abcdEFG` 且服务端返回 `weibo.com` 或 `m.weibo.cn` 地址
- **THEN** 该书签保存展开后的微博地址，并按微博来源归类

#### Scenario: 微博短链展开到非微博地址
- **WHEN** 用户分享的 `t.cn` 短链展开后落在非微博 Host
- **THEN** 该书签按普通链接收下，不创建「微博」文件夹

#### Scenario: 展开失败仍收下
- **WHEN** 短链在超时内没有返回可解析的跳转地址
- **THEN** 该书签按原短链保存并提示已收下，收笺流程不中断

### Requirement: 平台文件夹自动归类

当来源平台对应的文件夹已存在时，新收的平台链接 SHALL 自动归入该文件夹；不存在时 MUST NOT 自动创建，除非用户开启了「首次分享时自动创建平台文件夹」。平台归类 MUST NOT 改写用户已有的普通同名文件夹，也不得覆盖用户手工设置的归属。

#### Scenario: 已有平台文件夹自动归入
- **WHEN** 库中已存在「B站」文件夹，用户又分享一条 B站视频
- **THEN** 该书签直接归属「B站」文件夹，无需用户手动移动

#### Scenario: 首次分享未开启自动创建
- **WHEN** 库中没有「知乎」文件夹且开关处于默认关闭
- **THEN** 知乎链接正常收下但落在未归类，不新建文件夹

#### Scenario: 同名手工文件夹不被改写
- **WHEN** 用户自己建了一个名为「B站」的普通文件夹且开关开启
- **THEN** 系统沿用该文件夹承接平台链接，但不把它标记为平台文件夹

#### Scenario: 公众号、小红书与抖音同样适用归类策略
- **WHEN** 库中已存在「公众号」平台文件夹，用户分享一篇公众号文章
- **THEN** 该书签直接归入该文件夹（小红书、抖音同理）

#### Scenario: 微博链接归入微博文件夹
- **WHEN** 库中已存在「微博」平台文件夹，用户分享一条微博长链
- **THEN** 该书签直接归入「微博」文件夹，无需用户手动移动

### Requirement: 重复收笺可见反馈

分享链接已存在于库中时，收笺入口 SHALL 给出「已在库中」的可见反馈并指明其所在文件夹（未归类时明确说明），MUST NOT 静默结束。

#### Scenario: 重复分享提示位置
- **WHEN** 用户再次分享一条已收下的 B站视频
- **THEN** 界面提示该条已在库中，并显示其所在文件夹或未归类状态

#### Scenario: 未归类重复
- **WHEN** 用户重复分享一条已存在但未归类的链接
- **THEN** 提示该条已在库中且未归类

### Requirement: 平台原生应用回跳

详情与阅读层打开平台链接时 SHALL 优先尝试对应平台的原生应用地址，原生应用不可用或跳转失败时 MUST 回落到既有 https 打开路径，不得出现无响应；无原生应用地址的平台（公众号文章）SHALL 直接走 https 打开路径。

#### Scenario: B站链接回到 B站应用
- **WHEN** 用户在详情页对 B站视频选择「用其他应用打开」且设备装有 B站
- **THEN** 由 B站应用承接该视频，FlowPage 保持当前状态

#### Scenario: 微博链接回到微博应用
- **WHEN** 用户在详情页对微博条目选择「用其他应用打开」且设备装有微博
- **THEN** 优先尝试 `sinaweibo://detail?mblogid=<标识>`，由微博应用承接该条；该原生地址不被系统或应用接受时回落 https

#### Scenario: 未安装平台应用时回落
- **WHEN** 设备未安装对应平台应用或跳转失败
- **THEN** 走既有 https 系统选择器，界面不报错、不卡住

#### Scenario: 公众号文章直接 https 打开
- **WHEN** 用户打开一篇公众号文章书签
- **THEN** 直接走既有 https 打开路径，无原生应用尝试，界面不报错

### Requirement: 平台标识兜底去重

平台规范化导致新地址与库中旧地址文本不一致时，系统 SHALL 用平台稳定标识（B站视频号与分P定位、知乎回答/专栏号、公众号短链 token 与长链 `sn`、小红书笔记 id、抖音作品 id、微博 PC 形态 mid 与移动形态数字 status id）再做一次存在性判定，命中则按已存在处理，MUST NOT 为同一内容新增第二条书签；分P定位不同 SHALL 视为不同条目。公众号短链与长链两形态互不可离线推导，抖音短链未展开时无法提取作品 id，微博 PC 的 mid 与移动形态的数字 id 互不可离线推导，跨形态查重不在本能力承诺内。

#### Scenario: 旧链接与规范化地址指向同一视频
- **WHEN** 库中已有带分享参数的 B站视频，用户分享同一视频的规范化地址
- **THEN** 判定为已存在并给出重复反馈，不新增书签

#### Scenario: 不同分P是不同条目
- **WHEN** 库中已有某视频第 1 分P，用户分享同一视频第 3 分P
- **THEN** 新增一条指向第 3 分P的书签，不复用第 1 分P的条目

#### Scenario: 公众号长链重复识别
- **WHEN** 库中已有带会话参数的公众号长链，用户再次分享同一文章的长链形态
- **THEN** 按 `sn` 判定为已存在，不新增书签

#### Scenario: 小红书双路径同笔记不重复
- **WHEN** 库中已有 `xiaohongshu.com/explore/<id>` 形态，用户分享同笔记的 `/discovery/item/<id>` 形态
- **THEN** 判定为已存在，不新增书签

#### Scenario: 抖音双域名同作品不重复
- **WHEN** 库中已有 `www.iesdouyin.com/share/video/<id>` 形态，用户分享同作品的 `www.douyin.com/video/<id>` 形态
- **THEN** 判定为已存在，不新增书签

#### Scenario: 微博同形态旧链接重复识别
- **WHEN** 库中已有带分享参数的 `weibo.com/<uid>/<mid>` 地址，用户分享同一微博的规范化地址
- **THEN** 按 mid 判定为已存在，不新增书签

#### Scenario: 微博跨形态不做离线查重
- **WHEN** 库中已有 `weibo.com/<uid>/<mid>` 形态，用户分享同一微博的 `m.weibo.cn/detail/<id>` 形态
- **THEN** 按新条目收下；mid 与数字 status id 互不可离线推导属已声明限制

#### Scenario: 抖音短链未展开不做跨形态查重
- **WHEN** 库中已有一条未展开的 `v.douyin.com/<code>` 短链，用户分享同一作品的长链形态
- **THEN** 按新条目收下；短链 code 与作品 id 互不可推导属已声明限制

#### Scenario: 公众号跨形态不做离线查重
- **WHEN** 库中已有 `mp.weixin.qq.com/s/<token>` 短链形态，用户分享同一文章的长链形态
- **THEN** 按新条目收下；两形态指向同一文章属已声明限制

### Requirement: 知乎正文一键提取

知乎与微博书签的正文补全入口 SHALL 支持一键提取：触发后系统在阅读层的可见 Web 打开该书签 URL（若尚未打开），页面就绪后在同一个 Web 实例内提取正文并呈现阅读态；MUST NOT 另起独立的隐藏 Web 实例。成功后 MUST 复用手动「阅读」的 `writeOutcome` 路径：live 页面与书签的平台身份一致时回填书签快照并原地阅读；身份不一致时压入临时阅读页（复用 `createTransientEntry`/`pushEntry`）。提取失败 MUST 如实提示且不改动既有快照，界面停留在浏览器态，手动「阅读」与「打开原文」路径仍可到达。自动快照关闭时 MUST NOT 启动。

#### Scenario: 一键提取进入阅读态并保存正文

- **WHEN** 用户在知乎或微博书签详情页的正文空态点「提取正文」
- **THEN** 系统在阅读层的可见 Web 打开该书签 URL，页面就绪后在同一实例提取正文；平台身份一致时回填书签快照并原地呈现带正文的阅读态，身份不一致时呈现临时阅读页

#### Scenario: 提取失败回落手动路径

- **WHEN** 可见 Web 加载后时限内未产出可提取正文（质询未通过、访客墙或加载失败）
- **THEN** 系统如实提示失败且不改动既有快照，界面停留在浏览器态，用户仍可手动点「阅读」提取或「打开原文」

#### Scenario: 提取进行中重复触发

- **WHEN** 提取进行中用户再次点击入口
- **THEN** 不重复发起提取，入口保持进行中反馈直至完成或失败

#### Scenario: 自动快照关闭时不启动

- **WHEN** 书签快照状态为关闭且用户触发入口
- **THEN** 一键提取不启动，如实提示快照已关闭

#### Scenario: 非知乎书签不受影响

- **WHEN** 用户对知乎与微博之外的平台书签使用正文补全入口
- **THEN** 行为与变更前一致（直接重新抓取），一键提取不启动

### Requirement: 登录与访客拦截页不算抓取成功

平台链接抓取 SHALL 识别访客系统与登录/安全验证拦截页；命中时 MUST NOT 采用该页标题、描述或正文，MUST NOT 写入正文快照，并 SHALL 按抓取失败处理。识别 MUST 覆盖微博的 `Sina Visitor System` 与 `passport.weibo.com/visitor` 特征。已入库的存量标题不在本需求修复范围。

#### Scenario: 微博访客墙不污染标题
- **WHEN** 用户对一条尚无正文的微博书签触发抓取，服务端返回 200 的 `Sina Visitor System` 页面
- **THEN** 书签标题保持原值（域名或已有标题），不写入访客墙正文，界面按抓取失败提示

#### Scenario: 正常页面正常写入
- **WHEN** 抓取返回真实文章页
- **THEN** 标题、描述与正文按既有规则写入，行为与变更前一致

#### Scenario: 已有正文不被失败抓取覆盖
- **WHEN** 书签已有正文快照，一次抓取命中拦截页
- **THEN** 既有快照与标题保持不变

### Requirement: 微博正文一键提取

微博书签的正文补全入口 SHALL 支持一键提取，复用与知乎一键提取相同的阅读层可见 Web 会话与 `writeOutcome` 回填机制：触发后在阅读层的可见 Web 打开该书签 URL（若尚未打开），页面就绪后在同一 Web 实例内从渲染后 DOM 用 `WeiboDom` 只取主帖并回填快照；MUST NOT 另起独立的隐藏 Web 实例。平台身份一致时回填书签快照并原地阅读，身份不一致时压入临时阅读页。提取失败 MUST 如实提示且不改动既有快照，界面停留在浏览器态，并保留「打开原文」手动回落。自动快照关闭时 MUST NOT 启动。

#### Scenario: 微博一键提取进入阅读态

- **WHEN** 用户在微博书签详情页或阅读层的正文空态点「提取正文」
- **THEN** 系统在阅读层可见 Web 打开该书签 URL，就绪后在同一实例提取主帖；平台身份一致时回填快照并原地呈现带正文的阅读态

#### Scenario: 访客墙导致地址漂移

- **WHEN** 可见 Web 被微博访客系统重定向，实时地址与原书签身份不一致
- **THEN** 提取按身份不一致压入临时阅读页（或未产出正文时按失败提示），既有快照不变；用户仍可打开原文后手动提取

#### Scenario: 快照关闭时不启动

- **WHEN** 微博书签的自动快照状态为关闭且用户触发入口
- **THEN** 一键提取不启动，如实提示快照已关闭

#### Scenario: 非支持平台不受影响

- **WHEN** 用户对 B站等不支持一键提取的平台触发正文补全
- **THEN** 行为与变更前一致（直接重新抓取）

### Requirement: 微博正文只包含主帖

微博的正文提取 SHALL 只保留主帖内容，MUST NOT 把页面导航、热搜/推荐、评论区、分享控件写入正文快照。微博页面标题为 `Sina Visitor System` 等访客/登录拦截文案时 MUST NOT 成为书签标题：分享入口收下时留空，重新提取时回退为域名。

#### Scenario: 主帖与页面框架共存
- **WHEN** 可见 Web 渲染后 DOM返回的页面同时包含主帖、导航、热搜与评论区
- **THEN** 快照只保留主帖正文，导航、热搜、评论与推荐不进入快照

#### Scenario: 短微博不被正文门槛丢弃
- **WHEN** 主帖正文短于普通文章容器的文本门槛（如一句话微博）
- **THEN** 仍以主帖容器为准提取正文，不回退到整页

#### Scenario: 访客墙标题不落库
- **WHEN** 分享入口传入的标题为 `Sina Visitor System`
- **THEN** 书签标题留空（列表回退显示域名），不写入该标题

#### Scenario: 重新提取重置存量脏标题
- **WHEN** 已有书签标题为 `Sina Visitor System`，用户重新触发「提取正文」成功
- **THEN** 标题重置为域名，正文替换为只含主帖的快照
#### Scenario: 反复保存同一条也修正标题
- **WHEN** 用户再次分享一条已入库且标题为 `Sina Visitor System` 的微博
- **THEN** 命中已存在条目时标题被重置为域名，不因去重而保留脏标题

#### Scenario: 渲染后没有主帖容器
- **WHEN** 页面渲染完成，但主帖容器选择器均未命中
- **THEN** 提取判失败并提示，MUST NOT 把整页框架、播放器控件或评论区写入快照

#### Scenario: 分享参数不影响回填门控
- **WHEN** 页面实时地址带 `from` 或 `#comment`，书签地址是去除分享参数后的规范地址
- **THEN** 仍按同一微博身份识别并回填，不因 URL 文本差异拒写
