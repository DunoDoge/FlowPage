# Spec Delta

## ADDED Requirements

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
