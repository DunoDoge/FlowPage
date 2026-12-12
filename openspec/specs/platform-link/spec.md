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

知乎与微博书签的正文补全入口 SHALL 支持一键提取：触发后系统在阅读层的可见 Web 打开该书签 URL（若尚未打开），页面就绪后在同一个 Web 实例内提取正文并呈现阅读态；MUST NOT 另起独立的隐藏 Web 实例。成功后 MUST 复用手动「阅读」的 `writeOutcome` 路径：live 页面与书签的平台身份一致时回填书签快照并原地阅读；身份不一致时压入临时阅读页（复用 `createTransientEntry`/`pushEntry`）。提取失败 MUST 如实提示且不改动既有快照，界面停留在浏览器态，手动「阅读」与「打开原文」路径仍可到达。自动快照关闭时 MUST NOT 启动。提取的正文 SHALL 保真：MUST NOT 把页面装饰元素（「打开APP」横幅、AppBanner 下载卡等页面级引导组件）写入正文快照；经 Web 桥接返回的 DOM 中真实换行 MUST 还原为换行语义写入快照，MUST NOT 以字面 `\n`（反斜杠加 n 两个字符）文本混入正文。换行还原属于通用 DOM 提取的共享行为，浏览器模式「阅读」与各平台一键提取的通用分支同享，非知乎专属。已入库的污染快照不在本需求修复范围，经重新提取逐条覆盖。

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

#### Scenario: 知乎正文不含页面级引导组件

- **WHEN** 知乎在正文容器外渲染页面级「打开APP」引导组件（取证形状：侧栏 `AppBanner` 下载卡，类名 `AppBanner` 族稳定；移动版横幅变体类名未取证，限制见 design「Spike 形状结论」终局记录），用户对知乎书签触发一键提取或手动「阅读」
- **THEN** 回填或呈现的正文以真实内容起始，不含引导组件的文案与图片

#### Scenario: 正文换行不以字面 `\n` 混入

- **WHEN** 提取的页面正文含多段文本，Web 桥接把 DOM 中的真实换行序列化为字面 `\n`（块间空行为 `\n\n`）
- **THEN** 写入快照的正文保留换行语义，阅读页按段落渲染，不出现字面 `\n` 文本

#### Scenario: 通用分支共享换行还原

- **WHEN** 任意页面经浏览器模式「阅读」或任一平台一键提取的通用 DOM 分支提取正文
- **THEN** 换行还原行为与知乎一致（该行为属通用 DOM 提取共享路径，非平台专属）

#### Scenario: 页面内真正的字面 `\n` 内容不被误解码

- **WHEN** 页面文本本身包含字面反斜杠加 n 内容，Web 桥接序列化为 `\\n`
- **THEN** 还原后仍是字面反斜杠加 n 两个字符，不被误解码为换行

#### Scenario: 存量污染快照由重新提取覆盖

- **WHEN** 库中已有带字面 `\n` 或横幅污染的知乎快照
- **THEN** 系统不做批量清理；用户对该书签重新提取成功时按本需求行为覆盖

### Requirement: 登录与访客拦截页不算抓取成功

平台链接抓取 SHALL 识别访客系统、登录/安全验证页与小红书安全页；命中时 MUST NOT 采用该页标题、描述或正文，MUST NOT 写入正文快照，并 SHALL 按抓取失败处理。识别 MUST 覆盖微博的 `Sina Visitor System`、`passport.weibo.com/visitor` 特征，小红书的 `xhs_sec_server`、`当前内容仅支持在小红书 APP 内查看` 特征，以及抖音分享错误壳的「请尝试在抖音内观看」错误文案与「在抖音记录美好生活」口号标题特征；「抱歉出错了」为通用感叹文案、不作独立标记，以免误伤讨论该文案的正常页面（见 design D1）。抖音书签的元数据抓取失败 SHALL 保持收笺 fail-open 语义（不阻断收下、不写错误文案）。已入库的存量标题不在本需求修复范围。

#### Scenario: 微博访客墙不污染标题
- **WHEN** 用户对一条尚无正文的微博书签触发抓取，服务端返回 200 的 `Sina Visitor System` 页面
- **THEN** 书签标题保持原值（域名或已有标题），不写入访客墙正文，界面按抓取失败提示

#### Scenario: 小红书安全页不污染标题与正文
- **WHEN** 小红书抓取返回 200 的安全页，包含 `xhs_sec_server` 或 `当前内容仅支持在小红书 APP 内查看`
- **THEN** 书签标题与正文保持原值，不写入安全页文案，界面按抓取失败或正文待补全提示

#### Scenario: 抖音错误壳不污染标题与正文
- **WHEN** 抖音抓取返回 200 的分享错误壳，页面标题为「在抖音记录美好生活……」口号、可见文案为「抱歉出错了」「请尝试在抖音内观看」
- **THEN** 书签标题与正文保持原值，不写入口号与错误文案，界面按抓取失败或正文待补全提示

#### Scenario: 收下抖音链接不因抓取失败阻断
- **WHEN** 用户分享一条抖音链接且元数据抓取命中拦截页特征按失败处理
- **THEN** 书签仍正常收下（fail-open），标题回退既有兜底，正文保持待补全状态

#### Scenario: 阅读层点击抖音链接不产错误正文
- **WHEN** 阅读层点击一条抖音链接且抓取命中错误壳特征
- **THEN** 不产出以错误文案为正文的临时阅读页，链接按既有抓取失败路径处理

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

### Requirement: 微博行内图标不进正文配图

微博主帖正文文字中的行内图片装饰（链接 icon、行内表情、vip 徽章等 UI 资产）MUST NOT 产出为图片块；行内图标 MUST NOT 遮挡配图区域的图片收集。正文配图 SHALL 优先取主帖配图区域（文字容器外，爬升以帖子卡片为界），配图区域无图时 SHALL 回落收集文字容器内的真实配图（wbpro 变体嵌套配图网格）。两条收集路径 MUST 封堵 `h5.sinaimg.cn` 静态 UI 资产域（装饰图与真实配图共用 `sinaimg.cn` 顶级域）。非 h5 域、无排除类名且与文字一体的行内图在无配图区域场景无法与嵌套配图离线区分，按配图收集（真机验证未出现该形态，已声明限制）。

#### Scenario: 链接 icon 不成图片块

- **WHEN** 主帖正文文字含与链接文字一体的行内 icon `<img>`（`h5.sinaimg.cn` UI 资产域，或 emoji/avatar 等既有排除类名）
- **THEN** 这些 icon 不产出为图片块，正文不出现 icon 图片

#### Scenario: icon 不遮挡真实配图

- **WHEN** 图文微博的文字含行内 icon，配图区域有多张真实配图
- **THEN** 图片块只含配图区域的真实配图，收集不因先命中行内 icon 而止步

#### Scenario: 纯文字带 icon 的微博无图片块

- **WHEN** 微博只有文字与 h5 域/排除类名的行内 icon，没有配图区域图片与视频
- **THEN** 正文只产出文字块，不产出任何图片块

#### Scenario: 配图嵌在文字容器内仍被收集

- **WHEN** wbpro 变体把配图网格嵌在主帖文字容器内，配图区域无图
- **THEN** 容器内回落仍产出全部真实配图，配图不因嵌套位置丢失

#### Scenario: 静态 UI 资产域图片不进正文

- **WHEN** 收集路径遇到 `h5.sinaimg.cn` 的 UI 资产图（vip 徽章、时间线卡片装饰）
- **THEN** 不产出为图片块，推荐流/评论区同类资产也不因爬升越界混入

### Requirement: 微博视频封面归属视频块

微博视频帖的封面 SHALL 归属视频块的封面字段，MUST NOT 同时产出为独立图片块。封面解析 SHALL 优先取 `<video>` 元素的 poster 属性，缺失时回落到播放器区域实际渲染的封面图（爬升以播放器区域与帖子卡片为界、封堵 h5 域）；两者皆不可得时按既有封面缺失规则降级，MUST NOT 阻断提取。

#### Scenario: 封面不重复成图片块

- **WHEN** 视频帖的封面图被配图收集路径命中（sinaimg.cn 地址、无排除类名）
- **THEN** 封面只出现在视频卡上，正文不产出同图独立图片块

#### Scenario: poster 缺失时从播放器封面图回落

- **WHEN** 微博播放器的 `<video>` 元素无 poster 属性，播放器区域渲染了封面 `<img>`
- **THEN** 视频块封面取该封面图，视频卡不出现空白封面背景

#### Scenario: 播放器嵌在文字容器内时封面仍可解析

- **WHEN** wbpro 变体把整个播放器嵌在主帖文字容器内，`<video>` 无 poster 属性
- **THEN** 封面回落不受文字容器排除影响，视频卡封面仍取播放器区域封面图

#### Scenario: 尺寸档与域名差异不影响同图判定

- **WHEN** 封面以不同尺寸档地址（如 orj360 与 large/mw2000 变体）或不同 sinaimg 子域出现
- **THEN** 按文件名（路径末段）判为同图并去重，尺寸档与域名差异不产生重复块

#### Scenario: poster 属性存在时保持既有路径

- **WHEN** `<video>` 元素的 poster 属性可用
- **THEN** 视频块封面取 poster 属性，既有视频帖提取行为不回归

#### Scenario: 封面全不可得时降级

- **WHEN** poster 属性与播放器区域封面图均不可得
- **THEN** 视频卡按既有封面缺失规则显示可读占位，提取与视频块产出不因此失败

### Requirement: 微博正文浮层行与零宽字符清理

微博主帖正文夹带的播放器浮层行（「播放视频」、纯时长行、观看数/播放数行）与零宽空格（U+200B）/BOM（U+FEFF）MUST NOT 写入快照正文；零宽连接符（U+200D，emoji 序列组成部分）MUST 保留。

#### Scenario: 播放器浮层行不进正文

- **WHEN** wbpro 变体的播放器浮层嵌在文字容器内，正文文本夹带「播放视频」、纯时长行（如 `00:41`）与观看数行（如 `55.6万次观看`、`1,234次播放`）
- **THEN** 这些行不进入快照正文段落

#### Scenario: 零宽空格与 BOM 剥离、零宽连接符保留

- **WHEN** 正文文字间夹杂零宽空格或 BOM
- **THEN** 写入快照前剥离，搜索与高亮不被污染；零宽连接符保留

### Requirement: 小红书笔记使用 SSR 数据构建正文

小红书笔记链接的抓取 SHALL 从页面 SSR 状态中的 `noteData` 读取标题、正文与图片，MUST NOT 将通用网页正文抽取结果写入快照；抓取地址 SHALL 使用 `discovery/item/<id>` 并保留 `xsec_token`，`explore/<id>` 仅用于落库与打开；`xhslink.com`/`xhslink.cn` 短链在 HEAD 无法展开时 SHALL 以 GET 跟随跳转并解析首个 `noteData`。无 `noteData` 或命中安全页时 MUST NOT 写入正文快照，既有标题与正文保持不变。

#### Scenario: 正常笔记只保存笔记内容

- **WHEN** 用户对一条带 `xsec_token` 的小红书笔记触发抓取，页面 SSR 状态包含 `noteData`
- **THEN** 标题取 `noteData.title`，正文取 `noteData.desc` 与 `imageList`，快照不包含页面标题、轮播序号、发布时间、点赞数、「App内打开」等装饰

#### Scenario: explore 路径改走 discovery 抓取

- **WHEN** 书签地址是 `xiaohongshu.com/explore/<id>` 且带 `xsec_token`
- **THEN** 抓取使用 `xiaohongshu.com/discovery/item/<id>?xsec_token=…` 获取 noteData，书签落库与打开地址仍保持原 `explore` 路径

#### Scenario: 无 noteData 不产生垃圾快照

- **WHEN** 抓取返回的页面没有 `noteData`（安全页、登录墙或未知变体）
- **THEN** 系统不写入正文快照、不调用通用正文抽取器，书签既有标题与正文保持不变，界面保持「正文待补全」

#### Scenario: 推荐卡片不进入正文

- **WHEN** 页面同时包含目标笔记与推荐、热搜、评论等卡片
- **THEN** 快照只包含目标笔记的 `noteData` 内容，推荐与页面框架不进入正文

### Requirement: 小红书笔记标题修复

当小红书书签当前标题为空、等于域名、`小红书` 或 ` - 小红书` 等泛化值时，重新抓取成功 SHALL 用 `noteData.title` 替换；用户手工编辑过的标题 MUST NOT 被覆盖。`noteData.title` 为空时 SHALL 保留当前标题。

#### Scenario: 泛化标题被修复

- **WHEN** 书签当前标题为 `小红书` 或 ` - 小红书`，重新抓取解析到 `noteData.title`
- **THEN** 书签标题更新为真实笔记标题

#### Scenario: 可见 Web 阅读也修复泛化标题

- **WHEN** 用户在阅读层可见 Web 对一条标题为 `小红书` 的小红书笔记点「阅读」，解析到 `noteData.title`
- **THEN** 回填快照的同时把书签标题更新为真实笔记标题

#### Scenario: 用户标题保留

- **WHEN** 书签当前标题是用户手工编辑的非泛化标题，重新抓取解析到 `noteData.title`
- **THEN** 保留用户标题，不使用 noteData 覆盖

#### Scenario: 笔记无标题时保持原值

- **WHEN** `noteData.title` 为空
- **THEN** 书签标题保持原值，不写入 `小红书` 等泛化文案

### Requirement: 小红书笔记图片与话题标签处理

小红书正文 SHALL 由 `noteData.desc` 构建：整行仅含 `#话题[话题]#` 的话题行从正文剥离；行内话题保留 `#话题` 形式并去除 `[话题]#` 标记；`noteData.imageList` 的图片 SHALL 追加为图片块，URL 升级为 https 并去重。正文开头重复笔记标题时 MUST 去掉重复标题。

#### Scenario: 话题行不进入正文

- **WHEN** `desc` 的首行或末行只由 `#兽人[话题]# #furry[话题]#` 等话题标记组成
- **THEN** 该行从正文剥离，正文只保留实际文字

#### Scenario: 行内话题保留为可读文本

- **WHEN** 话题标记出现在正文句子中间
- **THEN** 保留 `#话题` 文本，只去除 `[话题]#` 标记，不丢弃整句

#### Scenario: 图片追加为图片块

- **WHEN** `noteData.imageList` 包含多张图片
- **THEN** 图片按顺序追加为图片块，`http://` 升级为 `https://`，同图去重，封面取第一张

#### Scenario: 纯图片笔记仍有正文快照

- **WHEN** 笔记 `desc` 为空但 `imageList` 非空
- **THEN** 快照由图片块组成，标题仍取 `noteData.title`，不因为正文文本为空而丢掉整条笔记

#### Scenario: 正文重复标题被去掉

- **WHEN** `desc` 开头重复 `noteData.title`
- **THEN** 正文去掉开头重复的标题，不出现「标题 + 标题」的重复

### Requirement: 小红书短链书签正文解析

小红书短链书签（`xhslink.com`/`xhslink.cn`）SHALL 作为笔记候选处理：HEAD 无法展开时用 GET 跟随跳转，解析返回 HTML 中的首个 `noteData`；标题/正文/图片写入规则与长链一致。短链书签的 note id 无法离线确认时，可见 Web 提取 MUST NOT 写回书签，SHALL 压入临时阅读页或按失败处理，避免把另一篇笔记写入书签。

#### Scenario: 短链 GET 跟随后解析

- **WHEN** 书签 URL 是 xhslink 短链，HEAD 不返回可用 note id，GET 跟随后返回 note 页
- **THEN** 解析首个 `noteData` 并写入标题、正文与图片，短链 URL 是否保留不影响结果

#### Scenario: 短链安全页不写快照

- **WHEN** 短链 GET 后落到安全页或没有 `noteData`
- **THEN** 不写正文快照，保留既有标题与正文

#### Scenario: 短链书签可见 Web 不回填

- **WHEN** 用户在阅读层可见 Web 对短链书签点「阅读」，live URL 已变成 note 页但书签侧没有可比较的 note id
- **THEN** 只呈现临时阅读页（或按失败提示），MUST NOT 把当前 live note 写回短链书签

### Requirement: 小红书可见 Web 阅读路径复用笔记解析

小红书笔记在阅读层可见 Web 的「阅读」路径 SHALL 复用同一 SSR 解析：从可见 HTML 的 `noteData` 构建正文，MUST NOT 把推荐 swiper、评论 CTA（如「打开App查看更多」）或其他渲染后 DOM 当作正文；解析失败时 MUST NOT 写入快照。live URL 带分享参数或 `explore`/`discovery/item` 路径差异时 SHALL 按笔记 id 判定为同一页并允许回填；短链书签没有可比较的 note id 时 MUST NOT 用短链短路同一页判定。

#### Scenario: 可见 Web 推荐卡片不进入正文

- **WHEN** 用户在阅读层可见 Web 对小红书笔记点「阅读」，页面渲染后同时存在 noteData、推荐 swiper 与评论 CTA
- **THEN** 快照只包含 noteData 的标题、正文与图片，不包含「打开App查看更多」、轮播序号、点赞数、评论占位或推荐卡片

#### Scenario: 分享参数漂移仍回填

- **WHEN** 可见 Web 的 live URL 带 `share_id`、`track_code` 等分享参数，与书签的规范化地址文本不同，但 note id 相同
- **THEN** 仍按同一笔记身份回填书签快照，不因 URL 文本差异拒写

#### Scenario: 可见 Web 无 noteData 不写快照

- **WHEN** 可见 Web 落到登录墙或安全页，HTML 中没有 noteData
- **THEN** 阅读路径按失败处理，不写入正文快照，既有标题与正文保持不变

### Requirement: B站 opus 正文使用 SSR 模块构建

`/opus/` 链接的正文 SHALL 从页面 `__INITIAL_STATE__.detail.modules` 解析 `MODULE_TYPE_CONTENT` 的 `paragraphs`：`para_type:1` 按顺序拼接文本节点，`para_type:2` 取图片，`para_type:6`（`link_card`，关联游戏卡）跳过；MUST NOT 使用通用网页正文抽取结果。裸 HTTP 解析成功时 SHALL 直接写入正文快照；`t.bilibili.com` 等页面无可解析状态时 MUST NOT 写入垃圾快照，既有正文保持不变且「打开并提取」仍可用。

#### Scenario: 结构化正文不含相册工具栏与关联游戏卡

- **WHEN** 一条 B站 opus 页面同时包含正文、相册工具栏（收起/查看大图/向左旋转/向右旋转）与 `para_type:6` 的关联游戏卡
- **THEN** 快照只包含 `MODULE_TYPE_CONTENT` 的文本与图片块，相册工具栏与关联游戏卡不进入正文

#### Scenario: 文本与图片按段落类型提取

- **WHEN** `MODULE_TYPE_CONTENT` 的段落依次为文本段、图片段、链接卡段
- **THEN** 文本段按节点顺序拼成正文、图片段追加为图片块、链接卡段被跳过

#### Scenario: 裸 HTTP 解析成功直接写快照

- **WHEN** 对一条 `/opus/<id>` 链接发起抓取，服务端返回含 `__INITIAL_STATE__` 的 SSR 页面
- **THEN** 解析出正文并写入快照，不再把正文一律推迟到「打开并提取」

#### Scenario: 解析失败不覆盖既有正文

- **WHEN** 抓取返回的页面没有可解析的 `MODULE_TYPE_CONTENT`（如 `t.bilibili.com` 动态壳）
- **THEN** 不写入正文快照，既有标题与正文保持原值，界面仍可通过「打开并提取」补全正文

### Requirement: B站 opus 正文换行还原

B站 opus 正文 SHALL 把 JSON 字符串中的 `\n`、`\r`、`\t`、`\uXXXX` 反转义为真实字符；SHALL 按空行把正文切分为段落块，段内单 `\n` 保留为行内换行；MUST NOT 把字面 `\n`（反斜杠加 n 两个字符）作为可见文本写入快照。

#### Scenario: 段内换行显示为换行

- **WHEN** 某个文本段的 `words` 中间包含换行转义
- **THEN** 阅读页在该处换行显示，不出现字面 `\n`

#### Scenario: 空行切分为段落

- **WHEN** 文本段以空行分隔两段文字
- **THEN** 正文按空行切成两个段落块，阅读页以段落间距分隔

#### Scenario: 桥接转义不残留字面 `\n`

- **WHEN** 正文经由 Web 桥接返回，真实换行被序列化为字面 `\n`
- **THEN** 写入快照前还原为真实换行，快照与阅读页不出现字面 `\n`

### Requirement: B站 opus 可见 Web 复用同一解析

阅读层可见 Web 的「阅读 / 打开并提取」SHALL 从 `window.__INITIAL_STATE__` 读取 `detail.modules` 并复用与抓取相同的解析；MUST NOT 通过读取 `document.body.innerHTML` 查找 SSR 状态（该脚本执行后会自删），MUST NOT 把相册工具栏或关联游戏卡写入快照。页面没有可解析状态时 SHALL 回退通用正文抽取，既有快照不被失败提取覆盖。

#### Scenario: 可见 Web 从 window 状态解析

- **WHEN** 用户在阅读层对一条 B站 opus 书签点「阅读」，页面渲染后 `window.__INITIAL_STATE__` 含 `detail.modules`
- **THEN** 用该状态构建正文，快照不包含相册工具栏、关联游戏卡与页面导航

#### Scenario: 渲染后状态被移除仍可提取

- **WHEN** SSR 状态脚本已从 DOM 中移除，但 `window.__INITIAL_STATE__` 仍可读
- **THEN** 从可见 Web 的全局状态解析正文，不因 `document.body.innerHTML` 不含该脚本而失败

#### Scenario: 状态缺失时回退通用抽取

- **WHEN** 可见页面没有可解析的 opus 状态（如老动态页）
- **THEN** 回退通用正文抽取，若仍无正文则按失败提示且不改动既有快照

### Requirement: 抖音作品一键提取

抖音书签的正文补全 SHALL 支持一键提取：触发后系统在阅读层的可见 Web 打开该书签 URL（若尚未打开），页面就绪后在同一个 Web 实例内解析页面的结构化作品数据并呈现阅读态；MUST NOT 另起独立的隐藏 Web 实例。提取产出 SHALL 覆盖：caption 清洗后的标题、caption 原文的正文段落、视频作品的视频块（封面、时长、播放页为书签地址）、图集作品的图片块；话题标签 SHALL 按 `platform-tags` 能力的合并语义并入书签标签。live 页面与书签的平台身份一致（抖音双域名按作品 id 判同一页）时 SHALL 复用手动「阅读」的回填路径：回填书签快照、原地阅读；身份不一致时 SHALL 压入临时阅读页。作品数据不可得时 MUST 如实提示且不改动既有快照，界面停留在浏览器态，手动「阅读」与「打开原文」路径仍可到达。自动快照关闭时 MUST NOT 启动。

#### Scenario: 一键提取进入阅读态并保存正文
- **WHEN** 用户在抖音书签详情页的正文空态或操作行点「提取正文」
- **THEN** 系统在阅读层的可见 Web 打开该书签 URL，页面就绪后在同一实例解析作品数据；书签标题更新为清洗后的 caption，快照回填并原地呈现阅读态

#### Scenario: 视频作品产出视频块
- **WHEN** 提取一个视频作品，结构化作品数据含封面、时长与 caption
- **THEN** 正文快照含视频块（封面、时长、播放页为书签地址），阅读层按既有视频卡渲染，播放经既有非 B站 路由跳转（抖音原生优先、https 兜底）

#### Scenario: 图集作品产出图片块
- **WHEN** 提取一个图集（图文）作品，结构化作品数据含图片列表
- **THEN** 正文快照按顺序产出图片块，标题与正文仍取 caption，图片渲染与加载遵循既有正文图片行为

#### Scenario: 数据不可得时如实失败
- **WHEN** 页面就绪探测超时，或解析不到可用的结构化作品数据
- **THEN** 界面停留在浏览器态并如实提示，既有快照与标题不变

#### Scenario: live 页面漂移到其他作品
- **WHEN** 可见 Web 的 live 页面指向另一条作品（作品 id 不同）
- **THEN** 提取结果压入临时阅读页，不回填原书签快照

#### Scenario: 自动快照关闭时不启动
- **WHEN** 书签自动快照已关闭（OFF 行）且用户触发提取入口
- **THEN** 如实提示自动快照已关闭，不进入一键提取流程

### Requirement: 微博移动重定向同帖识别

移动客户端把微博 PC 短链形态 `weibo.com/<uid>/<mid token>` 重定向到 `m.weibo.cn/status/<同 token>`（token 字符串相等，真机实证）时，系统 SHALL 判定两地址为同一平台身份：保存侧平台查重命中则按已存在处理，写回门控（一键提取与手动「阅读」共用的平台身份判定）命中则回填书签快照并原地阅读，不压临时阅读页。数字 status id 与 PC mid 的互不可推导限制维持不变。

#### Scenario: 重定向后一键提取回填
- **WHEN** 库中已有 `weibo.com/<uid>/<mid>` 形态书签，移动端一键提取时可见 Web 被重定向到 `m.weibo.cn/status/<同 token>`
- **THEN** 平台身份判定一致，提取结果回填该书签快照并原地阅读，不压临时阅读页

#### Scenario: 重定向形态收笺查重
- **WHEN** 库中已有 `weibo.com/<uid>/<mid>` 形态书签，用户收下同一微博的重定向形态 `m.weibo.cn/status/<同 token>`
- **THEN** 判定为已存在，不新增书签

#### Scenario: 数字形态不受影响
- **WHEN** 库中已有 `weibo.com/<uid>/<mid>` 形态书签，用户分享或提取 `m.weibo.cn/detail/<数字 id>` 形态
- **THEN** 互不可推导限制维持：收笺按新条目收下，身份判定不误命中
