# Spec Delta

## ADDED Requirements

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

## MODIFIED Requirements

### Requirement: 登录与访客拦截页不算抓取成功

平台链接抓取 SHALL 识别访客系统、登录/安全验证页与小红书安全页；命中时 MUST NOT 采用该页标题、描述或正文，MUST NOT 写入正文快照，并 SHALL 按抓取失败处理。识别 MUST 覆盖微博的 `Sina Visitor System`、`passport.weibo.com/visitor` 特征，以及小红书的 `xhs_sec_server`、`当前内容仅支持在小红书 APP 内查看` 特征。已入库的存量标题不在本需求修复范围。

#### Scenario: 微博访客墙不污染标题

- **WHEN** 用户对一条尚无正文的微博书签触发抓取，服务端返回 200 的 `Sina Visitor System` 页面
- **THEN** 书签标题保持原值（域名或已有标题），不写入访客墙正文，界面按抓取失败提示

#### Scenario: 小红书安全页不污染标题与正文

- **WHEN** 小红书抓取返回 200 的安全页，包含 `xhs_sec_server` 或 `当前内容仅支持在小红书 APP 内查看`
- **THEN** 书签标题与正文保持原值，不写入安全页文案，界面按抓取失败或正文待补全提示

#### Scenario: 正常页面正常写入

- **WHEN** 抓取返回真实文章页
- **THEN** 标题、描述与正文按既有规则写入，行为与变更前一致

#### Scenario: 已有正文不被失败抓取覆盖

- **WHEN** 书签已有正文快照，一次抓取命中拦截页
- **THEN** 既有快照与标题保持不变
