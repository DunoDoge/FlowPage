# Tasks

## 1. 排序键与数据层

- [x] 1.1 新增 `entry/src/main/ets/common/SortKey.ets`：模块级缓存 `i18n.Transliterator('Any-Latn')` 与 `('Latin-ASCII')`，提供标题→无声调拼音小写键与首字母（A–Z 或 `#`）的纯函数；空标题回落到域名、再回落到 URL。新增 `entry/src/ohosTest/ets/test/SortKey.test.ets` 覆盖中文拼音序、英文大小写、数字/符号归 `#`、空标题与音译失败回退，并注册进 `List.test.ets`；以设备端套件通过为验证。
- [x] 1.2 修改 `entry/src/main/ets/core/db/Database.ets`：`SQL_BOOKMARK` 增加 `title_sort_key TEXT NOT NULL DEFAULT ''` 与 `title_initial TEXT NOT NULL DEFAULT ''`，`applySchema()` 的 `addColumn()` 列表补两条 `ALTER TABLE`，`SQL_INDEXES` 增加 `idx_bookmark_sort_key ON bookmark(deleted, archived, title_initial, title_sort_key)`；在旧表结构上验证迁移幂等（沿用 `SyncStoreTest` 的旧表做法）；以 `check_ets_files` + `hvigorw assembleHap` 收尾。
- [x] 1.3 修改 `entry/src/main/ets/model/Bookmark.ets` 与 `entry/src/main/ets/core/db/BookmarkDao.ets`：模型增加只读展示用的 `titleInitial`；`toBucket()` 统一写入 `title_sort_key`/`title_initial`，`readRow()` 读回 `titleInitial`；确认 `insert`/`writeRow`/批量插入三条写路径都经 `toBucket`。以设备端用例断言「新建/改标题后写库的键与首字母正确」为验证；以 `check_ets_files` + `hvigorw assembleHap` 收尾。
- [x] 1.4 修改 `entry/src/main/ets/core/db/BookmarkDao.ets`：`queryPage` 增加标题排序分支 `ORDER BY (title_initial = '#') ASC, title_sort_key ASC, created_at DESC, id ASC`；新增按当前 `buildWhere` 统计可用首字母（`GROUP BY title_initial`）与「目标字母之前的行数」两个查询。扩展 `entry/src/ohosTest/ets/test/Query.test.ets` 覆盖标题顺序、井号殿后、带关键词/文件夹/未读筛选的偏移计数；以套件通过为验证。
- [x] 1.5 修改 `entry/src/main/ets/repository/FlowRepository.ets`：`init()` 尾部在 `scheduleBodyBackfill()` 后追加 fire-and-forget 的 `scheduleSortKeyBackfill()`，按 200 条分批补齐 `title_sort_key = ''` 的行并单事务更新，空批结束。以设备端用例验证首启回填覆盖存量、二次运行零写入为验证；以 `check_ets_files` + `hvigorw assembleHap` 收尾。

## 2. 排序模式与选择持久化

- [x] 2.1 修改 `entry/src/main/ets/model/BookmarkQuery.ets`：`BookmarkSort` 增加 `TITLE_ASC`，保持既有三个枚举值不变；确认 `BookmarkDao` 分支与枚举一一对应。以 `check_ets_files` + `hvigorw assembleHap` 收尾。
- [x] 2.2 新增 `entry/src/main/ets/common/StreamSortSettings.ets`：对齐 `RailSettings` 的 `@ObservedV2` 单例，使用 `flowpage_settings` 的 `stream_sort` 键读写并 `flush()`，非法值回落 `CREATED_DESC`；在 `entry/src/main/ets/pages/Index.ets` 的 `aboutToAppear` 与 `RailSettings.shared.load` 同址加载。以新增 `StreamSortSettings.test.ets`（注册进 `List.test.ets`）验证读写与回落为验证。
- [x] 2.3 修改 `entry/src/main/ets/components/StreamHome.ets`：`aboutToAppear` 从 `StreamSortSettings.shared` 初始化 `sort`；`selectSort` 写穿 preferences 并保留现有「退出批量、重载」行为。以设备端观察「选标题排序 → 杀进程重开仍为标题排序」为验证；以 `check_ets_files` + `hvigorw assembleHap` 收尾。

## 3. 排序入口与菜单

- [x] 3.1 修改 `entry/src/main/ets/components/StreamHome.ets`：删除静态 `Text('排序')` 与两个文字 chips，改为单一 44vp 排序按钮（当前值 + chevron）经 `bindPopup` 展开单列菜单；菜单项为最新 / 最早 / 标题 A–Z / 域名，当前项显示勾选态，保留 hover/按压反馈与无障碍标签。以真机点击展开、选中态正确、热区 ≥44vp 为验证；以 `check_ets_files` + `hvigorw assembleHap` 收尾。
- [x] 3.2 在 `entry/src/main/ets/components/StreamHome.ets` 接入全部四种模式并确认「最早」使用既有的 `CREATED_ASC` 分支；确认排序切换会重载第一页且不改变当前筛选/标签/文件夹条件。以设备端逐一选择四种模式并核对列表首项为验证；以 `check_ets_files` + `hvigorw assembleHap` 收尾。

## 4. 标题分组、索引条与分页跳转

- [x] 4.1 修改 `entry/src/main/ets/components/StreamHome.ets`：标题模式下依据 `filtered` 的 `titleInitial` 构建 A–Z / `#` 分组，用 `ListItemGroup` + 粘性组头渲染；`ForEach` 组键包含字母、首条 id 与条数，避免复用旧组。以真机观察分组顺序、组头吸顶为验证；以 `check_ets_files` + `hvigorw assembleHap` 收尾。
- [x] 4.2 修改 `entry/src/main/ets/components/StreamHome.ets`：引入 `listOffset`，`load()` 归零、`loadMore()` 用 `listOffset + filtered.length`，保证跳转后继续滚动不重复不跳条。以设备端「跳到靠后字母后连续下滚」核对条数为验证；以 `check_ets_files` + `hvigorw assembleHap` 收尾。
- [x] 4.3 修改 `entry/src/main/ets/components/StreamHome.ets`：标题模式右侧渲染 A–Z + `#` 索引条，无数据的字母禁用；点击可用字母经目标偏移重载一页并滚到列表顶部，不循环加载前置页。以真机点击首/中/尾字母并核对落点分组为验证；以 `check_ets_files` + `hvigorw assembleHap` 收尾。
- [x] 4.4 修改 `entry/src/main/ets/components/StreamHome.ets`：非标题模式保持原扁平 `List` 路径，不渲染分组与索引条；核对标题分组下左滑操作、行尾更多弹层、长按拖入文件夹仍可用，若 `ListItemGroup` 破坏手势则按 design 退化为分组头插入扁平列表的非吸顶方案。以真机回归四项行操作为验证；以 `check_ets_files` + `hvigorw assembleHap` 收尾。

## 5. 集成验证与文档

- [x] 5.1 全量回归：`check_ets_files`（改动 `.ets`）、`hvigorw assembleHap`、`codelinter -c code-linter.json5` 均通过；设备端运行 `List.test.ets` 全量套件通过。
- [x] 5.2 真机验收：四种排序切换、排序重启保持、中文/英文/数字标题分组、索引首中尾跳转、未读/搜索/文件夹筛选内排序、空列表与回填中状态；记录截图或结论。
- [x] 5.3 文档同步：更新 `AGENTS.md` 的排序事实（入口、四种模式、`title_sort_key`/`title_initial` 本地派生、索引偏移分页、回填）与 `docs/product/01-prd.md` 的排序说明；用全量内链 grep 校对引用路径。
