# Proposal

## Why

用户反馈「排序按钮好像点不开」，并希望「按首字母或自定义排序」。核查后确认：主页并没有一个真正的排序按钮——`StreamHome` 里只有 11fp 的静态文字「排序」（无点击）和两个 12fp 纯文字「最新 / 域名」；点击当前已选项也没有任何反馈，排序状态还是组件内 `@Local`，重启即回落。排序能力因此既不可发现，也不完整（枚举里已有「最早优先」却从未暴露）。本变更先解决「入口不可用 + 缺标题维度」这两个最有价值的问题，自定义拖拽排序留待后续变更。

## What Changes

- **排序入口重做**：主页排序区改为单一可点击控件（当前排序值 + 下拉菜单），菜单项为「最新」「最早」「标题 A–Z」「域名」；当前项有明确的选中态；点击任一可点项都有可见反馈，不再存在「看起来像按钮但点不动」的静态标签。
- **选择持久化**：排序模式写入本机 `flowpage_settings`，应用重启 / 组件重建后保持上次选择；不参与同步。
- **新增标题 A–Z 排序**：按标题的拼音排序键升序；英文不区分大小写，中文按无声调拼音，非字母开头的标题归入末尾 `#` 分组。
- **首字母分组与索引条**：标题排序模式下，列表按首字母分组并吸顶显示组头，右侧提供字母索引条；点击字母跳转到该分组的起点，跳转基于当前筛选条件计算 SQL 偏移，保持分页，不一次加载全库。
- **后台回填排序键**：为存量书签在启动后异步、幂等地生成标题排序键，不阻塞首屏；新写入与同步到本地的书签在写路径即时生成。
- **暴露「最早优先」**：把已存在于 `BookmarkSort` 与 DAO 的 `CREATED_ASC` 接入菜单（纯 UI 补齐，无数据变更）。
- **不改同步 schema**：排序键与首字母是可由标题确定性重算的本地派生数据，只存本机，不上传、不参与 LWW。
- **不改拖拽语义**：长按拖拽仍表示「移入文件夹」；自定义顺序（`position` 列、排序模式手势）明确不在本变更范围。

## Capabilities

### New Capabilities

- `stream-sorting`：主页流笺列表的排序能力——排序入口与菜单、排序模式集合、选择持久化、标题拼音排序键、首字母分组与索引条跳转，以及排序与筛选/分页/搜索的组合语义。

### Modified Capabilities

无。排序是本变更新引入的独立能力；现有 `bookmark-folders` 的「拖拽不改变排序」契约保持不变，`interaction-feedback` 的 44vp 热区要求由新控件复用，无需改写。

## Impact

- 受影响代码：
  - `entry/src/main/ets/components/StreamHome.ets`（排序控件、分组列表、索引条、跳转状态）
  - `entry/src/main/ets/model/BookmarkQuery.ets`（排序枚举扩展）
  - `entry/src/main/ets/model/Bookmark.ets`（排序键字段）
  - `entry/src/main/ets/core/db/BookmarkDao.ets`（ORDER BY、首字母偏移/计数查询、排序键写路径）
  - `entry/src/main/ets/core/db/Database.ets`（新增列与索引，沿用 `addColumn` 迁移模式）
  - `entry/src/main/ets/repository/FlowRepository.ets`（启动后台回填）
  - 新增 `entry/src/main/ets/common/SortKey.ets`（标题转拼音排序键/首字母的纯函数）
  - 新增 `entry/src/main/ets/common/StreamSortSettings.ets`（排序选择的 preferences 单例）
- 测试：`entry/src/ohosTest/ets/test/` 新增排序键纯函数与标题排序查询用例，并注册进 `List.test.ets`。
- 不影响 WebDAV 同步、卡片快照、阅读层与导入导出格式；不新增权限或第三方依赖。
