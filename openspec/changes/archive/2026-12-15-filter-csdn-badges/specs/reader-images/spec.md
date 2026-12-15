# reader-images Delta

## MODIFIED Requirements

### Requirement: 正文图片抽取

通用站点与公众号的抓取路径 SHALL 从正文容器中抽取图片；知乎与B站动态/opus 页经浏览器「打开并提取」的渲染后 DOM 走同一抽取规则。图片地址按 `data-src`、`data-original`、`data-actualsrc`、`srcset`、`src` 的优先级取值，`<picture>` 内的 `source srcset` 视为图片候选，并解析为绝对 http(s) 地址。追踪像素、emoji、头像、装饰图标、站点徽标与视频封面 MUST NOT 进入快照；非 http(s) 地址（含 `data:`）MUST 被丢弃；同一地址 MUST NOT 重复记录。

站点 UI 静态资源图（标题徽标、等级/身份徽标、阅读/收藏/续费图标等）MUST 被过滤，即使它们落在正文容器内；判定 SHALL 同时依据图片元素名称特征与已知 UI 资源域，且 MUST NOT 误伤真实正文图。正文容器的选择见 `article-extraction` 能力。

#### Scenario: 公众号懒加载图

- **WHEN** 正文图片的 `src` 是占位符、真实地址位于 `data-src`
- **THEN** 快照记录 `data-src` 的绝对地址

#### Scenario: 知乎渲染后提取

- **WHEN** 用户对知乎书签执行「打开并提取」，渲染后 DOM 中图片以 `data-actualsrc` 提供地址
- **THEN** 快照记录该地址

#### Scenario: B站动态短链展开后走可见提取

- **WHEN** 用户收下 `https://b23.tv/<id>` 且它跳转到 `https://m.bilibili.com/opus/<id>`
- **THEN** 书签落库为展开后的 opus 地址，正文补全走渲染后 DOM 而非裸 HTTP，九张动态配图进入快照

#### Scenario: B站动态不写裸 HTTP 残壳

- **WHEN** 对 opus 书签刷新元数据
- **THEN** 只更新标题等元数据；正文快照留给可见会话提取，不被 SSR 页面里的游戏卡片图覆盖

#### Scenario: 只有 srcset

- **WHEN** 图片只有 `srcset` 而没有可用的单值地址
- **THEN** 取宽度描述符最大的候选；无描述符时取第一个候选

#### Scenario: picture 多格式只记一张

- **WHEN** 同一视觉以 `<picture>` 的 avif/webp source 与 img 兜底出现
- **THEN** 只产生一个图片块；img 可用时记录 img 地址，img 无地址时回退首个 source 候选

#### Scenario: OSS 变换变体去重

- **WHEN** 同一图源以 `@264w_264h_1e_1c.webp` 与裸地址重复出现
- **THEN** 只记录第一个地址，不重复产生图片块

#### Scenario: 相对地址解析

- **WHEN** 图片地址为 `/img/a.png` 且文档基址为文章页地址
- **THEN** 快照记录解析后的绝对地址

#### Scenario: 过滤非正文图片

- **WHEN** 正文容器内出现 1×1 追踪像素、表情图或小于可读尺寸的装饰图标
- **THEN** 不产生图片块

#### Scenario: 过滤视频封面

- **WHEN** 正文容器内出现视频卡片封面图（类名含 `video`/`player`/`cover`）
- **THEN** 不产生图片块

#### Scenario: 丢弃非 http 地址

- **WHEN** 图片地址为 `data:` 或 `javascript:` 形态
- **THEN** 该图片被丢弃，抽取继续

#### Scenario: CSDN 徽标与操作图标不进正文

- **WHEN** 抓取一篇 CSDN 文章，正文区域附近出现 VIP 徽标、博客等级徽标、作者头像、阅读/收藏/续费图标与底部按钮图
- **THEN** 这些站点 UI 图不产生图片块，真实正文图（如 `i-blog.csdnimg.cn` 下的正文配图）照常进入快照

#### Scenario: 精确域拦截不误伤真实正文图

- **WHEN** 正文容器内既有 `csdnimg.cn`（站点 UI 资源域）的徽标图，也有 `i-blog.csdnimg.cn`（正文图域）的正文配图
- **THEN** 仅丢弃站点 UI 资源域的图，`i-blog.csdnimg.cn` 的正文配图被保留
