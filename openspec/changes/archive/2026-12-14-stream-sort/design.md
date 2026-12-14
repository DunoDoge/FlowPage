# Design

## Context

动机见 `proposal.md - Why`，行为契约见 `specs/stream-sorting/spec.md`。现状事实：

- 排序 UI 在 `components/StreamHome.ets`：11fp 静态 `Text('排序')`（无 onClick）加两个 12fp 可点 `Text`（最新 / 域名）；排序状态是 `@Local sort`，不持久化。枚举 `BookmarkSort` 已有 `CREATED_ASC`，但无 UI 入口。
- 排序在 SQL 完成：`BookmarkDao.queryPage` 用三元表达式硬编码三种 ORDER BY；列表每页 50 条（`StreamHome.ets` 的 `PAGE_SIZE`），`loadMore` 以已加载条数为 offset。
- `bookmark` 表无任何排序键列；folder 表有 `position`，但本变更不涉及。数据库无版本框架，加列沿用 `Database.applySchema()` 里的 `addColumn()` 吞异常迁移模式。
- 标题排序需要中文拼音序，SQLite 本身不提供；本地 i18n 的 `Transliterator`（`Any-Latn` + `Latin-ASCII`）可把汉字转成无声调拼音（官方 FAQ 已确认用法）。
- 已有「启动后台幂等回填」先例：`FlowRepository.scheduleBodyBackfill()` 在 `init()` 尾部 fire-and-forget。
- 本地设置单例先例：`RailSettings` 用 `flowpage_settings` preferences 写穿持久化，由 `Index.aboutToAppear` 加载。
- `List` 当前用扁平 `ForEach` + `ListItem`；`ListItemGroup` 支持粘性组头。`ListItemGroup` 内的 `ListItem` 不支持组件级 `onMove` 编辑拖拽，但本项目的长按拖拽是自研手势（`FolderDragSession`），需真机验证共存。
- 本变更不改同步：`SyncRecord` 无排序字段，排序键由标题确定性推导，只存本机。

## Goals / Non-Goals

**Goals:**

- 用单一可点击控件取代静态标签，四种排序模式全部可达且有选中态。
- 排序选择跨重启保持，且作用于当前筛选/搜索/标签/文件夹结果集。
- 标题 A–Z 排序在 SQL 分页下可扩展：不一次性加载全库，不破坏 `loadMore` 连续性。
- 标题模式提供首字母分组与索引条；其他模式保持现有平铺列表。
- 存量排序键后台回填不阻塞首屏，重复回填零写入。

**Non-Goals:**

- 自定义手动顺序（`position` 列、拖拽重排、排序模式手势）——明确留给后续变更。
- 多列组合排序、正/倒序任意切换、相关性评分。
- 标题排序键参与 WebDAV 同步或跨设备一致性校验。
- 非标题模式的字母分组、索引条或分组虚拟列表改造。
- 修改长按拖拽语义；`bookmark-folders` 的「拖拽不改变排序」契约继续有效。

## Decisions

### 决策 1：排序入口改为「当前值按钮 + 弹出菜单」，不是分段文字 chips

`StreamHome` 排序区改为一个 44vp 高、带当前值文本与 chevron 的按钮；点击经 `bindPopup` 展开单列菜单（复用 `MenuRow` 风格的选中勾选与按压反馈），菜单项为最新 / 最早 / 标题 A–Z / 域名。

备选与否决：

- **保留「最新 / 域名」chips 再加「标题」**：否决。窄屏横向空间不足，且没有解决「静态标签看起来像按钮」的根因；用户已经把它当成点不开的按钮。
- **常驻 `Select` / 分段控件**：否决。四个模式在手机宽度下会挤压搜索框与批量入口，且视觉重量超过一个低频控件。
- **放到设置页**：否决。排序是列表就地操作，离开列表切排序违反直觉。

### 决策 2：排序选择持久化到 `flowpage_settings`，由新的 `StreamSortSettings` 单例承载

新增 `common/StreamSortSettings.ets`（对齐 `RailSettings` 形态）：`@ObservedV2` 单例、`sort: number`、`load(context)`、`setSort(context, value)`，key 为 `stream_sort`；在 `Index.aboutToAppear` 与 `RailSettings.shared.load` 同址加载，`StreamHome.aboutToAppear` 读取当前值，`selectSort` 时写穿并 `flush()`。

备选与否决：

- **存入 `AppState`**：否决。`AppState` 是 UI 事件总线，不持有 context，也不负责持久化；重启仍需另一套加载逻辑。
- **仅组件内 `@Local`**：否决。`StreamHome` 会在断点切换/惰性挂载时重建，重启更会丢失，正是用户感知到的「排序不记住」。
- **每个断点各存一份**：否决。同一列表在不同窗口宽度下排序不同，会造成难以解释的跳变。

### 决策 3：标题排序键持久化为 `bookmark.title_sort_key` + `bookmark.title_initial` 两列

- `title_sort_key`：由标题推导的无声调拼音小写串。计算链：`Transliterator('Any-Latn')` → `Transliterator('Latin-ASCII')` → 小写 → 折叠空白。模块级缓存两个 `Transliterator` 实例，避免逐行构造。
- `title_initial`：排序键首字符若为 `a-z` 则转为大写字母，否则为 `#`。单独成列，供分组、索引条计数与跳转偏移查询直接使用。
- 标题为空/纯空白时，排序键回落到域名；域名也为空时回落到 URL，保证键非空且确定。
- 排序键在 `BookmarkDao.toBucket()` 统一写入（`insert` / `writeRow` / 批量插入都经过它），读路径由 `readRow` 读回 `titleInitial` 供 UI 分组。
- 两列均为本地派生数据：**不加入 `SyncRecord`**；从远端收到的标题在 `toBucket` 时重新推导。

备选与否决：

- **SQL `ORDER BY title COLLATE NOCASE`**：否决。只对 ASCII 有效，中文按 Unicode 码点排序，不是拼音序。
- **应用层 `Intl.Collator` 全量排序**：否决。列表是 SQL 分页的，内存排序只能覆盖已加载的 50 条，破坏分页语义。
- **内置完整拼音映射表**：否决。体积、维护与多音字问题都由系统 `Transliterator` 承担更合适，且项目零第三方依赖。
- **FTS/分词**：否决。与本变更无关，标题排序不需要索引检索。
- **运行时临时推导而不落库**：否决。`ORDER BY` 必须在 SQL 层执行，临时值无法分页。

### 决策 4：标题排序的 ORDER BY 为「字母组优先、井号组殿后」

```sql
ORDER BY (title_initial = '#') ASC,
         title_sort_key ASC,
         created_at DESC,
         id ASC
```

字母组（A–Z）在前，`#` 组在后；同键再按创建时间倒序、id 兜底，保证分页稳定。新增复合索引 `idx_bookmark_sort_key ON bookmark(deleted, archived, title_initial, title_sort_key)`。

备选与否决：

- **只按 `title_sort_key` 排序**：否决。数字/符号/emoji 的排序键可能落在字母之间或最前，用户会看到 `#` 组散开，与「首字母分组」的心智不符。
- **在 SQL 里用 `substr` 现算首字母**：否决。分类规则（非字母归 `#`）在 SQL 里难写且与 UI 分组逻辑容易漂移；落列后 UI 与 SQL 共用同一事实。

### 决策 5：分组用 `ListItemGroup`，索引跳转用「按当前筛选重算起点偏移 + 重载一页」，不用滚动到已加载组

- 标题模式下，UI 依据 `filtered` 中的 `titleInitial` 构建分组，`ListItemGroup` 组头 `.sticky(StickyStyle.Header)`；行内容（`BookmarkRow`、swipeAction、bindPopup、拖拽回调）保持不变。
- 索引条展示 A–Z 与 `#` 全字母，字母旁不显示计数；无数据的字母置灰/禁用。每次 `load()`/筛选变化/排序变化时，经 DAO 的一次 `GROUP BY title_initial` 查询得到可用字母集合。
- 点击可用字母：DAO 用与 `buildWhere` 相同的 WHERE 条件计算「该字母之前」的行数（字母组内按 `title_initial < ?`；`#` 组之前 = 全部非 `#` 行），然后从该 offset 重新 `queryPage` 一页。
- 列表状态新增 `listOffset`：`load()` 重置为 0；`loadMore()` 使用 `listOffset + filtered.length` 作为 offset；跳转后 `filtered` 替换为目标位置的一页、`listOffset` 设为目标偏移，再滚动到列表顶部。
- 这样跳转不需要「先加载到目标字母」，也不会出现 `scrollToItemInGroup` 对未挂载分组的索引问题。

备选与否决：

- **索引条只显示已加载页中出现的字母**：否决。用户点 Z 时若 Z 尚未加载就无入口，索引条名存实亡。
- **点击字母后循环 `loadMore` 直到目标出现**：否决。大库点靠后字母会顺序拉取全部前置页，违背「不一次加载全库」。
- **用 `scrollToItemInGroup` 滚动到已加载分组**：仅在目标已加载时可行；与偏移重载二选一时统一用偏移重载，逻辑更少、行为一致。
- **索引条只在字母数超过阈值时显示**：否决。会造成同一模式在不同数据量下结构跳变；按「无数据字母禁用」处理更稳定。

### 决策 6：标题排序键的后台回填复用 body-search 的幂等批处理形态

`FlowRepository.init()` 在 `scheduleBodyBackfill()` 之后追加 `scheduleSortKeyBackfill()`（不 await）。DAO 按批（200 条）查 `title_sort_key = ''`（且未删除/已删除都算，保证回收站也可排序）的行，逐批计算并单事务更新；查到空批即结束。新写入由 `toBucket` 即时生成，因此正常使用中缺失集只会出现在升级后的首次启动。

备选与否决：

- **同步在 `init()` 内完成迁移**：否决。大库会明显推迟 `libraryReady` 与首屏，与既有启动策略冲突。
- **读取时懒计算并回写**：否决。排序查询会读到空键，首屏排序不完整；懒写还会把读路径变成写路径。
- **不做回填、仅对新数据生效**：否决。存量用户切到标题排序时旧书签会集中落在空键/井号组，功能等于半残。

### 决策 7：排序键计算集中在 `common/SortKey.ets` 纯函数，DAO 只负责读写列

`SortKey` 暴露 `keyOf(title, url)` 与 `initialOf(key)`（或等价的显式结果类型）；`Transliterator` 实例模块级缓存。`BookmarkDao.toBucket()` 调用它写入两列。这样拼音/大小写/井号归类只在一处定义，UI 分组引用读回的 `titleInitial`，测试也可脱离 UI 直接覆盖。

备选与否决：

- **把逻辑塞进 `Bookmark.rebuildSearch()`**：否决。`rebuildSearch` 在多个只读路径被调用（列表读回、标签填充），会让每次列表加载都重复跑音译；写路径 `toBucket` 是更窄、更明确的落点。
- **在 UI 里即时算首字母**：否决。分组、索引计数与 SQL 偏移需要同一套规则，放 UI 会与数据库排序规则分叉。

## Risks / Trade-offs

- [ListItemGroup 内 `ListItem` 的 swipeAction / bindPopup / 自研长按拖拽可能与分组不兼容] → 保持非标题模式走原扁平列表；首次实现后必须真机验证左滑、行尾更多弹层、拖入文件夹。若分组内手势不可用，退化为「分组头作为普通 `ListItem` 插入扁平列表」的非吸顶方案，不改变 spec 行为。
- [Transliterator 对多音字/生僻字/emoji 的结果不理想] → 排序仍是确定且稳定的；无法转写的字符归 `#`。音译实例化失败时整段回退为 `title.toLowerCase()` 并从 ASCII 取首字母，不影响功能可用性。
- [标题排序键与标题更新不同步] → 所有写路径收敛到 `toBucket`，标题变更必经 `writeRow`/`insert`；同步下行同样走 `toBucket`。用设备端用例覆盖「改标题后按标题排序位置变化」。
- [索引跳转的偏移查询与列表 WHERE 条件漂移] → 复用 `buildWhere` 生成的同一 WHERE 与参数，新增 pure planner 或 DAO 单测覆盖字母/井号/关键词/文件夹组合。
- [切到标题排序时 `GROUP BY` 与回填并发，索引条短暂缺字母] → 回填是后台补齐；可用字母集合随 `refreshTick`/下一次 `load()` 刷新，短暂缺字母可接受，不会给出错误跳转。
- [大库回填增加启动 CPU] → 每批 200 条、单事务、音译实例复用；不阻塞首屏，失败仅记录 hilog 并留待下次启动续跑。
- [排序选择是设备本地的，多端不一致] → 符合「排序偏好属本机」的定位，且不污染同步 schema；文档中明确这一取舍。

## Migration Plan

1. `Database.SQL_BOOKMARK` 增加 `title_sort_key TEXT NOT NULL DEFAULT ''` 与 `title_initial TEXT NOT NULL DEFAULT ''`；`applySchema()` 的 `addColumn()` 列表补两条 `ALTER TABLE`；`SQL_INDEXES` 增加排序键复合索引。旧库升级即加列，无需用户动作。
2. 启动后异步回填存量排序键；回填幂等，可中断续跑。
3. 新枚举值 `TITLE_ASC` 仅新增分支，不改既有三种排序的语义；旧数据在回填完成前切到标题排序会暂时把缺失键排在前面，回填完成后自愈。
4. 回滚：从菜单移除标题模式并停止回填即可；新增列与索引保留无害，后续可再启用。排序选择 key 可留在 preferences，不影响其他功能。

## Open Questions

- 索引条的具体视觉（字号、字母间距、是否显示当前字母高亮）与排序菜单的 chevron/勾选样式，实现期按真机观感微调，不影响 spec 与任务拆分。
- 回填批大小（200）与音译缓存策略在真机大库实测后微调。
