# AGENTS.md — FlowPage / 流笺

本地优先的 HarmonyOS 链接收笺应用：单 HAP（`entry`），ArkTS + ArkUI 状态管理 V2，RDB 为唯一事实源，WebDAV 增量同步。
完整分层说明见 [docs/wiki/](docs/wiki/README.md)；本文件只记录代理容易踩错的事实。

## 项目快照

| 项 | 值 |
|---|---|
| 包名 / 版本 | `com.dunodoge.flowpage` / 1.0.0（`AppScope/app.json5`） |
| 平台 | HarmonyOS Stage 模型，API 26，phone / tablet / 2in1 |
| 模块 | 仅 `entry`（HAP）；无 HAR、无多端模块、无第三方运行时依赖。另有独立 MV3 扩展 `extension/`（不参与 hvigor） |
| 状态 | `@ObservedV2` + `@Trace` + `@ComponentV2` + `@Local` / `@Param` / `@Event` / `@Monitor` |
| 数据 | RDB `flowpage.db`（8 表 + 10 索引）、preferences、`filesDir/snapshots/*.txt` |
| 同步 | WebDAV（Basic Auth），ETag 增量 + LWW；书签/文件夹/墓碑三类实体；无分布式 KV、无账号体系 |
| 测试 | `@ohos/hypium`，`entry/src/ohosTest` 28 个套件 / 380 个用例，仅设备端 |

## 构建与验证（顺序有讲究）

- **`devecocli build` 对本仓库不可用**：其内置 hvigor 只支持 `modelVersion 6.1.0`，本工程是 `26.0.0`，会报
  `Unsupported modelVersion of Hvigor 26.0.0`（已实测）。改用 SDK 自带 hvigor 7.26.8：

```bash
hvigorw --version                 # 必须 >= 7.26.8
hvigorw assembleHap               # 产物 entry/build/default/outputs/default/entry-default-signed.hap
codelinter -c code-linter.json5   # 当前 0 error / 1 warn（PageHeader 自定义组件建议改 @Builder）/ 1 条 startIcon 性能建议
```

- 浏览器扩展是独立工程：`cd extension && npm test`（node --test，纯逻辑/内存传输/内存 IndexedDB）
  + `npm run build`（产出 `extension/dist/` 供 Chrome「加载已解压扩展程序」）。它不参与 hvigor 构建，
  `dist/`、`node_modules/` 已 gitignore。共享身份向量的 App 侧副本在
  `entry/src/ohosTest/resources/rawfile/url_key_vectors.json`，必须与 `contracts/url-key-vectors.json`
  逐字节一致（扩展测试会断言两者相同；改向量必须两侧同步）。

- 若 `hvigorw` 不在 PATH，本机位于
  `/data/service/hnp/hmos-clt.org/hmos-clt_1.0.0/hvigor/bin/hvigorw`；`DEVECO_SDK_HOME` 未导出时先
  `export DEVECO_SDK_HOME=/data/service/hnp/hmos-clt.org/hmos-clt_1.0.0/sdk`，否则构建报 00303217。
- 首次克隆或依赖变化后先 `ohpm install`；然后每次改完 `.ets` 先跑会话内的 `check_ets_files`
  （快速 ArkTS 严格模式检查），再跑 `hvigorw assembleHap`；不要用 `devecocli build` 作为验证门禁。
  注意 `check_ets_files` 的跨文件解析可能滞后：刚改过 `AppState` 等共享类后，依赖方文件会报假的
  2339「Property does not exist」——此类报错以 `hvigorw assembleHap` 为准，构建绿即过。
- 纯函数测试入口是 `entry/src/test`（`hvigorw test`），与设备端 `entry/src/ohosTest` 分开；本机 SDK
  未安装 previewer 包时 `hvigorw test` 会停在 `previewer/common/bin ENOENT`，此时只能跑设备端套件。
- UI 自动化注意（2in1 真机实测）：中文输入法面板会拦截 `uitest` 注入的点击（坐标命中但事件不达应用，
  hilog 刷 `ImsaKit updateCursor` 错误）；驱动收笺面板等表单流程用免键盘路径——`aa start -U <url>` 经
  want 预填，收笺面板整体流程不唤起输入法。
- 设备端测试（真机/模拟器）：

```bash
hvigorw --mode module -p module=entry@ohosTest -p product=default -p buildMode=debug assembleHap
hdc install -r entry/build/default/outputs/default/entry-default-signed.hap
hdc install -r entry/build/default/outputs/ohosTest/entry-ohosTest-signed.hap
hdc shell aa test -b com.dunodoge.flowpage -m entry_test -s unittest OpenHarmonyTestRunner -s timeout 90000
```

- `build-profile.json5` 含本机签名材料且被 gitignore；新克隆先从 `build-profile.template.json5` 复制生成，
  不要提交。`.hvigor/`、`entry/build/`、`oh_modules/` 均为生成物。
- `main_pages.json` 只有 2 个页面路由：`pages/Index`、`pages/SharePage`。标签/同步/设置是组件，经
  `Index` 内的 `NavPathStack` 或宽屏 pane 切换，不要往 `main_pages.json` 里加路由。桌面卡片是独立的
  `@Entry` 表单页面（`widget/pages/`），不属于页面路由。

## 架构与数据流

```
EntryAbility ─┬─ flowpage://bookmark/{id} / want.bookmarkId ─▶ AppState.openBookmark
              ├─ http(s) URL ─▶ AppState.openInbox
              └─ ShareAbility ─▶ pages/SharePage
Index (breakpoint 700/1000vp) ─▶ StreamHome / DetailContent / TagsPage / SyncPage / SettingsPage
                                      │
                                      ▼
                          FlowRepository（单例，UI 只依赖它）
                           ├─ BookmarkDao + FolderDao + Database（RDB）
                           ├─ MetadataService / SnapshotStore / ReaderPageLoader
                           ├─ SyncEngine + WebDavTransport（书签 + 文件夹 + 墓碑）
                           └─ CardPublisher / CardSnapshot
```

- **刷新靠 tick**：`AppState.notifyChanged()` 递增 `refreshTick`；Repository 的常规 UI 写方法完成后会自动
  `notify()`（`setLinkStatus` 与同步内部方法除外）。直接调 `BookmarkDao` 不会刷新 UI，也不会推送卡片。
  新写入口必须走 Repository，或在末尾补 `notify()`。
- **所展书签消失时详情腾空**：`DetailContent.syncSnapshot()` 查无此笺即 `clearReadingTimer()` + 置空 +
  触发 `onRemoved`（宽屏接线 `clearSelection()`，手机端弹栈 + `clearSelection()`），带 `bookmarkId` 快照
  守卫防误腾空新选中；任何消失路径（列表/批量/同步墓碑/过期清理）都经 refreshTick 收敛到该分支，勿在各
  删除入口重复清选中。能力规格见 `openspec/specs/detail-vacate/`。
- `AppState.openBookmark()` 写 `routeTick` 触发手机端 push `detail`；`onContinue` 只携带当前 `selectedId`。
- 断点矩阵：<700vp 手机壳 = `Navigation` 栈（只 push `detail`）包裹底部悬浮页签 `HdsTabs`；700–999vp 两栏 =
  左栏 `StreamHome` 单实例 + 右栏 `HdsTabs`（页签只切右栏，左栏滚动/筛选/选中不因切换重建）；≥1000vp 三栏 =
  停靠 `SideNav`（`components/NavigationRail.ets`），无页签。页签与停靠栏导航同源 `common/Constants.ets`
  的 `NAV_ITEMS`（label/pane/icon 一份定义，页签 `SymbolGlyph`+文字、停靠栏纯文字；首项 label 为「笺流」，
  区别于品牌标题「流笺」，真机反馈更名）。
- `AppState.pane` 仍是目的地唯一事实源：`Index.activeTabIndex` 是喂给 `Tabs` 的影子下标，由
  `@Monitor('appState.pane')` 推导；`Tabs.onChange` 只写 `goPane()`。页签内容走「首次激活再挂载」惰性门控
  （`visitedTabs`），挂载后常驻。`openPane()` 只写 pane 不碰导航栈；系统返回在导航栈空且 pane 非
  `DETAIL` 时回到流笺页签（<1000vp 生效）。tags/sync/settings 是页签目的地，不再是导航栈子页；
  `PageHeader` 只剩 trailing 状态槽（无返回/☰）。
- 品牌文字只由主页头部承载（34fp「流笺」），全断点同一结构；<1000vp 头部与页签页同构（`PageHeader` +
  34fp 标题，标题顶边跨页对齐——真机反馈修订），计数副题「N 条 · 今天收下 N 条」位于 `PageHeader`
  trailing 状态槽（与「N 个标签/已连接/v1.0.0」同位），≥1000vp 随 ☰ 行 trailing（自由窗时 ☰ 与计数迁至
  窗口标题条，见「自由窗窗口装饰」条）；收笺按钮与标题顶对齐
  （`VerticalAlign.Top`，底对齐会因按钮 44vp 高于标题把标题顶边压低约 3.5vp，实测）。侧边栏 `SideNav` 无品牌块、四项导航
  仍由 `components/NavList.ets` 渲染（`NAV_ITEMS` 同源、`TOP_INSET=26` 顶部留白、20vp 标签缩进、按压
  surface_alt 反馈；`showItems=false` 时仅渲染 26vp spacer——空 Column 会被算成 0 高，必须显式
  `.height(TOP_INSET)`）。☰ 仅存在于 ≥1000vp——自由窗在窗口标题条左缘（见「自由窗窗口装饰」条），
  非自由窗在主页头部，为 `SymbolGlyph` 图标按状态映射：展开显
  `sys.symbol.open_sidebar`、收起显 `sys.symbol.close_sidebar`（切换 `AppState.sideNavOpen`，
  默认展开，收起时拖拽书签自动展开）；<1000vp 资料库入口为悬浮页签迷你栏（见「悬浮页签」条），图标同一状态
  映射。抽屉面板常驻挂载，
  `translate`/`opacity` 隐式动画：面板 240ms 推入、内容延迟 100ms 跟进，收起不延迟；≥1000vp 停靠栏
  按宽度过渡推挤内容区。勿改回条件渲染 + `transition`（实测面板本体不动画）；关闭态须逐层 gate：
  `HitTestMode.None` 只关自身不关子节点，根/全屏遮罩各设 None、面板另加 `enabled(false)`，
  根再 `accessibilityLevel('no-hide-descendants')`，否则透明遮罩会吞掉迷你栏点击；
  无障碍标签按动作（展开/收起侧边栏、打开/收起资料库抽屉）。
- 自由窗窗口装饰（2in1/平板自由多窗，`isInFreeWindowMode`）：`EntryAbility` 在 `loadContent` 后调
  `setWindowDecorHeight(40)` → `setWindowDecorVisible(false)` → `setWindowTitleMoveEnabled(false)` →
  `setWindowTitle` → `setDecorButtonStyle`（Stage 约束：必须 loadContent 生效后调），并挂
  `freeWindowModeChange` / `windowStatusChange` / `windowTitleButtonRectChange` 三监听写 `AppState`
  （挂载后同步读一次初值；rect 真值约 90ms 后由事件送达，init 的 0/0 陈旧值已被事件兜住）。标题条
  `WindowTitleBar`（40vp paper）仅自由窗 FLOATING/MAXIMIZE 渲染——谓词 `showStrip` 与避让
  `avoidanceWidth` / `sunkButtonAvoidance` 是 `common/WindowChrome.ets` 纯函数（设备端套件覆盖）。`Index`
  根部为常驻 `Column`：条作条件子节点、根 `Stack` 高度在 `calc(100% - 40vp)` / `100%` 间切换，勿改回
  双分支条件包裹（浮动↔最大化切换会销毁重建 Stack 子树丢滚动/筛选状态，实测否决）。拖拽面 `onTouch` Move
  触发 `startMoving()`（每次触点一次、Up/Cancel 重置）；双击空白按 `windowStatus` 切 `maximize()` /
  `recover()`，`maximize` 必须传 `MaximizePresentation.EXIT_IMMERSIVE`——默认 presentation 在设备上
  映射 FULL_SCREEN(1)、条谓词假且 UI 不可恢复（真机修复）。≥1000vp 条左缘承载 ☰（状态映射同口径）、
  尾部计数副题（数据源 `AppState.streamLoading/streamTotal/streamTodayCount` 镜像，单写者
  `StreamHome.load()`）；StreamHome ☰ 行在自由窗整行让位、以 26vp 状态带占位保持品牌标题与右栏标题
  顶边对齐（对齐差值与 <1000vp 实测一致）。右缘三键避让 = `rect.right + rect.width + 12vp`
  （`getTitleButtonRect` 单位 vp，真机校准）；阅读层 TopBar 尾部同走 `sunkButtonAvoidance` 避让。深色
  三键目检待 2in1 真机（`DecorButtonStyle` 未 pin colorMode，随系统主题）。能力规格见
  `openspec/specs/window-chrome/`。
- 抽屉与停靠栏都是「资料库」：<1000vp 抽屉只含智能视图（`components/SmartViews.ets`，全部/未读/星标/
  归档/回收站 + 计数，写 `appState.homeFilter`）+ 文件夹树，无目的地导航；≥1000vp 停靠栏依次为四项导航、
  智能视图、文件夹树、标签分区（`components/TagSection.ets`，空标签集整块隐藏）与同步摘要
  （`components/SyncSection.ets`），均随 `refreshTick` 刷新。`appState.homeFilter` 是筛选唯一所有权
  （StreamHome 无本地 filter，`@Monitor('appState.homeFilter')` 负责退批量、关弹层、重载）。
  资料库查询必须等 `AppState.libraryReady`（仓库 init 完成后置位，否则 `Database.getStore()` 抛错被吞、
  界面停留 0 计数/加载态）；抽屉侧首查再推迟到抽屉首次打开（`deferUntilDrawerOpen`/`docked=false` +
  `folderDrawerOpen` 门控），停靠栏 eager——启动查询窗口让给首页首屏（真机实测树查询会压后列表首绘）。
- 停靠栏短窗高度预算：自由窗拖矮时按 `common/RailBudget.ets` 纯函数
  `railTagScrollCap(railHeight, navHeight, smartHeight)` 让位——先扣导航/智能视图实测高、树保底
  `TREE_FLOOR=170`、同步行 `SYNC_H=44` 与其余常驻常量（`RAIL_MISC=5`、`TAG_CHROME=41`），剩余 clamp 到
  `[0, TAG_CAP_MAX=200]`；测量点只量 SideNav 根与 `NavList`/`SmartViews` 常驻块（`onAreaChange` 薄包装），
  **勿量文件夹树 wrapper**——树高依赖预算结果，测它会反馈振荡。预算 ≥`TAG_MIN_ROW=40` 时经 `TagSection`
  的 `@Param maxScrollHeight` 压缩标签滚动区，不足 40 整块卸载（含分区头；重挂随 `refreshTick` 重查计数）；
  `SyncSection` 无条件渲染贴底、树 `layoutWeight(1)` 吃满剩余；`railHeight<=0` 未测得时乐观按满额渲染
  （首帧不闪卸载）。设备端套件 `RailBudget.test.ets`（注册于 `List.test.ets`）。
- 停靠栏分区收起：智能视图/文件夹树/标签三分区头行可点收起——`SmartViews`/`FolderPanel`/`TagSection`
  各有 `collapsible` 布尔 `@Param`（默认 false，仅 `NavigationRail` 传 true；抽屉两处挂载零改动，
  <1000vp 无收起入口），头行 40vp + 分隔线保留、内容整块不渲染，chevron `sys.symbol.chevron_down`/
  `chevron_right` 两态、热区整行；状态收在 `common/RailSettings.ets` 单例（preferences 三键
  `rail_smart_collapsed`/`rail_folders_collapsed`/`rail_tags_collapsed`，写穿持久化、重启保持）。收起智能视图
  即测量 wrapper 实测高缩为头行——`railTagScrollCap` 的 `smartHeight` 变小、标签预算立即放大（TagSection
  可因收起而重挂载；测量点包住的是 SmartViews 常驻块，与「勿量树」不冲突）。收起文件夹时树内容不渲染但
  外层 `layoutWeight(1)` 骨架留白，滚动位停泊 `AppState.folderPanelScrollY`、重展开恢复；书签拖拽发起
  （`dragSession.begin`）自动展开文件夹分区并持久化。设备端套件 `RailSettings.test.ets`
  （注册于 `List.test.ets`）。
- 悬浮页签：载体为 `@kit.UIDesignKit` 的 `HdsTabs`（`import { HdsTabs, HdsTabsFloatingStyle, hdsMaterial }
  from '@kit.UIDesignKit'`；<700vp 嵌在 `Navigation` 内、700–999vp 嵌在右栏 `Row` 内，嵌套原型已验证）。
  `systemMaterialEffect` 用 ADAPTIVE 档（PC/2in1 免 `getSystemMaterialTypes()` 查询），材质只作用于页签栏
  与迷你栏背板；`barBottomMargin` 显式 0——页签紧贴底部导航避让区上缘，系统默认间距在真机上偏高，勿改回。
  自定义 `tabBar` 必须直调 `this.TabBarItem(n)`——箭头包装会丢 UI 上下文导致 item 渲染为空（实测，
  HdsTabs 下同）；`HdsTabsAttribute.barHeight` 只有单参数版本。<1000vp 配置资料库迷你栏（design D12）：
  纯图标 26fp、无文字（真机反馈），图标镜像抽屉状态——开显 `open_sidebar`、关显 `close_sidebar`（与 ☰
  状态映射同口径，真机反馈校准，勿按动作反着映射），点击开合切换抽屉，热区 ≥44vp。迷你栏固定圆形：HdsTabs
  宽度 >600vp（折叠屏）初始为展开样式并向 328vp 上限膨胀，须 `miniBarStyle: COLLAPSE` +
  `miniBarWidth` 三档全钉 56（= 页签栏高）——样式参数仅 <600vp 生效，宽度钉住覆盖其余分档（真机反馈）。批量态隐藏：
  `barHeight(0)` + `barFloatingStyle` 传 `undefined` 取消悬浮样式（`HdsTabsController.applyHideAnimation`
  是瞬态滚动/点击 API、不适配持久批量态，已否决）；`barHeight` 最小高度限制会残留约 7.5vp 空条，
  无蒙层无内容，属可接受残留（兜底方案见 design.md D8）。页签可见时其下可滚动内容需预留
  `TAB_BOTTOM_RESERVE=88` 底部内边距（StreamHome/TagsPage/SyncPage/SettingsPage/DetailContent 的
  `bottomReserve` 参数，仅页签宿主传入）。能力规格见
  `openspec/specs/navigation-shell/`、`openspec/specs/library-sidebar/`、`openspec/specs/interaction-feedback/`。
- 主页头部不放统计条/批量/粘贴/筛选：「批量」在排序行行尾（`BatchButton`，全断点同位）；主页**没有**筛选
  chips 行（真机反馈后移除），智能视图是主列表筛选唯一入口；剪贴板粘贴入口在收笺
  面板（`InboxSheet`）URL 行内的 `PasteButton`（安全组件，点击即获读取授权，读出首个 URL 回填输入框）。
- **流笺排序（stream-sorting）**：排序为单一 44vp 控件（当前值 + chevron）经 `bindPopup` 展开菜单，四项为
  最新 / 最早 / 标题 A–Z / 域名；当前项勾选，选择写 `flowpage_settings` 的 `stream_sort`
  （`StreamSortSettings` 单例，本地偏好、不参与同步）。标题模式按 `bookmark.title_sort_key` 排序
  （`SortKey`：i18n `Transliterator` Any-Latn→Latin-ASCII、小写、空标题回落域名/URL），
  `title_initial` 为 A–Z 或 `#`，`ORDER BY (title_initial = '#') ASC, title_sort_key ASC, created_at DESC, id ASC`；
  列表用 `ListItemGroup` 粘性组头 + 右侧 A–Z/`#` 索引条（无数据字母禁用）。索引跳转按当前
  `buildWhere` 的偏移计数重载一页并重置 `listOffset`，`loadMore` 用 `listOffset + filtered.length`，
  不加载全库。两列均为本地派生数据：`toBucket` 统一写入（`setTitle` 裸 SQL 路径也须补写）、
  启动 `scheduleSortKeyBackfill` 幂等回填、MUST NOT 加入 `SyncRecord`。能力规格见
  `openspec/specs/stream-sorting/`。自定义手动顺序/拖拽重排不在该能力内。
- **收笺面板动效（inbox-motion）**：`InboxSheet` 在 `Index` **常驻挂载**（勿改回 `if (showInbox)` 条件挂载），
  内部 `InboxPhase` 相位机（closed/entering/open/exiting/launching）由 `@Monitor('appState.showInbox')` 驱动；
  `AppState.showInbox` 仍是唯一意图源，退场口味（launch 发射感/dismiss 下滑）是组件内 `launchExit` 私有状态。
  呈现矩阵（`@Param isWide/isLarge` 由 Index 同源断点传入）：<700vp 贴底悬浮卡（四角 16 圆角 + 左右/底 12vp 留边，手机宽度须
  `calc('100% - 24vp')`——`width('100%')` 按父容器全宽解析、左右 margin 被吞不渲染，像素实测；方角全宽板起飞有"掀幕布"割裂感——板 vs 物，真机反馈）；≥700vp 居中卡片（Stack 对齐 Center、
  700–999vp 宽 min(84%,600vp)、≥1000vp 宽 min(70%,720vp) + 标题/标签两栏响应式、四角圆角、无 BOTTOM 安全区扩展）。
  面板本体转场由外层节点的**隐式 `.animation(this.motionParams())` 驱动**（按相位给参：进场 400ms
  `FastOutSlowIn` / 退场 300ms `EaseIn` / launch 先 100ms 下顿蓄力再 400ms 与进场同速上滑——六轮反馈放缓，原
  320/220ms；下顿深度断点分档：
  手机 32vp「缩回底边脱锚」（直接上飞会有底边割裂感，真机反馈）、宽屏居中卡 6vp）——这是全仓库
  唯一在产的 translate 驱动机制（抽屉/PaneEntrance 同款）；**勿在面板本体上依赖 `animateTo` 驱动位移**：三轮实测
  其事务捕获不到面板 translate（onFinish 探针会误测同闭包里其他属性——曾把 scale 弹簧的 1s settle 误当进场动画，
  该 scale 逐帧重绘整面板还是级联卡顿源，已删）。**隐式动画会捕获该节点一切 translate 变更——屏外归位跳变必须
  零时长**：`motionParams()` CLOSED 分支返回 `duration: 0`（否则发射终位 -hidden 与归位 +hidden 的跳变会被播成
  "向下滑过屏幕"）；三条转场入口均为纯状态写 + 带守卫 `setTimeout` 链，相位交接不依赖 `onFinish`（其时序在该节点
  不可靠）。字段级联/遮罩/toast/域名提示/批量块同样走隐式 `.animation`
  （单状态翻转 + 每节点 delay），动效常量收在 `InboxSheet.ets` 顶部。**面板位移必须由数值状态直绑**
  （`@Local panelOffsetY: number` + `.translate({ y: this.panelOffsetY })`，数值目标：手机 900vp / 宽屏 2000vp
  离屏）；**禁用百分比字符串位移与 `Visibility` 切换参与转场**（首轮/二轮瞬移根因），隐藏只能靠几何离屏
  （断点切换时 `@Monitor('isWide')` 在 closed 态重设隐藏位）。注意 `uitest dumpLayout` 看不见渲染侧
  translate——验证动画需人眼或带属性区分的探针。
  **URL 行级联只上浮不淡入、面板本体（含外层运动节点）全程无 opacity**——`PasteButton` 是安全组件，祖先链 opacity≠1 直接注册失效
  （`SecurityComponentCheckFail`，模拟器实测；scale 0.97→1 点缀实测无害）；同理勿给面板本体加 opacity 动画（translate/scale 不受影响）。
  退场即 `clearFocus()` 收键盘（常驻挂载后 TextInput 不再随卸载失焦）；关闭态 `Visibility.None` 兜底 + 逐层 gate 与抽屉同款
  （根/遮罩 `None` + 面板 enabled/hitTest）。toast（`Index`）已常驻化 + 180ms 浮现，`HitTestMode.None`；带操作
  toast 另渲染「撤回」chip，仅 chip 放开 hit-test（`None` 只关自身不关子节点），容器与其余区域仍 None。
  能力规格见 `openspec/specs/inbox-motion/`。
- 卡片在独立进程读取 preferences，`CardSnapshot.open()` 必须先
  `removePreferencesFromCacheSync`，否则读到旧快照。`FlowRepository.notify()` 已做“写快照 + 推送”串行合并。
- **每日笺反吃灰（daily-pick）**：今日笺候选为「灰池」`BookmarkDao.listDustPool(50)`（最老 ≤50 条
  `read_state=0 AND archived=0 AND deleted=0`），空池回落 `listForCard(10)`，库空保持空态。选笺收敛为
  `common/DailyPick.ets` 纯函数 `resolvePick(poolIds, pick_id, pick_date, now)`：同日且选中仍在池中保持，
  否则 `dayOrdinal % poolSize` 轮换（`dateKeyOf` 本地时区）。应用进程 `writeCardSnapshot` 写全量键
  （`today_pick_id`/`pick_date`/`today_candidates`），`recent_lines` 仍来自 `listForCard(10)`。卡片进程
  `TodayCardAbility.onUpdateForm` 调 `CardSnapshot.recomputePick`：日期键非今日才仅凭持久化候选池重算、只写
  `today_pick_id`/`pick_date` 两键（进程分工，见 design D6），不开数据库、不拉起应用；同日零写入。
  `TodayCard` 以 `today_pick_id` 经 `indexOf` 定默认位（未命中回落 0），「换一笺」只本地 `index` 循环不落库，
  池不足两条不显示入口。能力规格见 `openspec/specs/daily-pick/`。
- 所有 URL 先经 `normalizeUrl()`：补 `https://`、小写 host、去 fragment、去跟踪参数、query 排序；`url_key`
  唯一索引负责去重。新增入口不要自己比较原始字符串。
- 正文快照是 `filesDir/snapshots/<id>.txt` 的结构化文本（`FLOWPAGE-ARTICLE-4` 版本头；文本块第三字段是
  `start,end,encodeURIComponent(url)` 链接区间，`img` 行为地址/替代文本/原生宽高，`video` 行为平台标识/播放页
  地址/vid/封面/标题/时长/简介——简介是第 8 追加字段，存量 7 字段行读出空简介不报错）；**默认不同步**，仅当
  开启「同步正文快照」后按 opt-in 增量上传（见下文 snapshot-sync 条），关闭态同步只传链接、元数据、标签和状态。
  `FLOWPAGE-ARTICLE-1/2/3` 仍可读但无图片视频；旧文章需“重新抓取”或“打开并提取”一次才有媒体。
  根书签阅读位置存本机 `flowpage_reader`，始终不参与同步。
- **正文索引（body-search）**：RDB 侧表 `bookmark_body(bookmark_id PK, body, snapshot_at)` 存快照正文纯文本
  （`plainText().toLowerCase()`，仅文字块；图片/视频字段不入），列表关键词搜索经 `BookmarkDao.buildWhere` 的
  `(search_text LIKE ? OR id IN (SELECT bookmark_id FROM bookmark_body WHERE body LIKE ?))` 命中正文。
  维护点：`applyMetadata` / `applyWebExtract` 写快照后 `BodyIndexDao.upsertGuardedBySnapshotAt`（`snapshot_at`
  守卫防旧盖新）；`purgeOne`/`purgeFromRemote`/`clearAll` 删行；软删/恢复不动。`init()` 尾部
  fire-and-forget `scheduleBodyBackfill()` 幂等回填「缺失或 `snapshot_at` 落后」的快照，按 100 条单事务，
  不阻塞首屏。片段由 `common/Snippet.ets` 从库内小写 body 切（码点边界），`BookmarkPage.bodyHits` 带 id→片段，
  `BookmarkRow` 的 `bodyHit` 徽标与 `bodySnippet` 独立（片段空回落原摘要但仍显徽标）。LIKE 转义统一走
  `common/SqlLike.ets`。新增快照写入点（如 snapshot-sync 拉取）必须补挂本索引维护。
- **正文图片（reader-images）**：抽取器 `BlockScanner` 处理 `img`（`<picture>` 整组只产出一个图片块：`<img>` 可用时取它、
  否则回退首个 `source srcset`；同图不同格式/OSS `@264w` 变换按去掉 `@` 后基址去重，避免一图三块），
  地址优先级 `data-src`>`data-original`>
  `data-actualsrc`>`srcset`（宽度描述符最大者）>`src`，相对地址经 `resolveHttpUrl` 绝对化；过滤非 http(s)/
  `data:`、显式边长 <64px、emoji/头像/视频封面类名（`video`/`player`/`cover`）；单篇上限 100（HTML 扫描与微博注入两路同限）。图片 URL **不做** `normalizeUrl`（`wx_fmt` 等格式参数
  必须保留）。图片块 `text` 恒空，不计字符、摘要、搜索与截断额度。图片只在图片块进入阅读视口时下载
  （`ReaderImageCache`：并发 3、`Referer`=文章 URL（失败依次回落源站根地址、**不带 Referer**——空 Referer 是真实候选，
  勿被 `addUnique` 的 `length>0` 守卫吞掉；xhscdn 对 `xhslink.cn` Referer 403、无 Referer 200）、平台 UA、8MB 上限、
  同 URL 去重、单次尝试抛异常不中断兜底链、失败按「https 升级 / 同图尺寸档（mw2000→large→orj360）」兜底、
  200 的 HTML/JSON 拦截页按首字节拒绝；失败地址记入内存失败集，`force` 重试才重新联网），
  落 `filesDir/snapshots/images/<bookmarkId>/<16位稳定哈希>.<ext>`（临时阅读页固定用 `ReaderImageCache.TEMP_OWNER = 'temp'` 目录，勿按随机 UUID 扩散）；扩展名由 URL 后缀或 `wx_fmt` 推导（默认 jpg），
  解码按内容嗅探——哈希必须同步可算，勿改回异步 SHA-256。目录随 `SnapshotStore.removeById`/`clearAll` 清理
  （彻底删除、过期清理、清空三处全覆盖）。渲染用本地 `file://` URI，宽高已知按 `aspectRatio` 占位，未知先
  1.5 占位、解码后一次重排；失败占位可点重试；占位文案 `copyOption(CopyOptions.None)`，不进入选择复制。微博注入脚本 `weiboPostBodyScript()` 配图收集为两阶段（真机验证）：第一阶段带文字容器包含性排除（`node.contains(img)` 即跳过）沿祖先爬升取配图区域，行内 icon/表情与文字一体、不产出为图片块也不在第一层短路真实配图；配图区域无图时第二阶段回落收集文字容器内配图——wbpro 变体把配图网格嵌在文字容器内，勿按「配图与文本恒同级容器」旧假设改回扁平排除（会整组丢图）。两条收集路径与封面候选均封堵 `h5.sinaimg.cn` 静态 UI 资产域（vip 徽章/时间线卡片装饰在此域，真实配图 16/16 在 `wx*.sinaimg.cn`，真机取证）；爬升以帖子卡片（`ARTICLE`/`woo-panel-main`）为界，祖先文本超过正文 3 倍 + 200 字即停，防爬进动态流。视频封面「`<video>` poster 属性优先、缺失时回落播放器区域实际渲染的封面图」——封面扫描不设文字容器排除（wbpro 整个播放器嵌在文字容器内），`weiboPostDocument` 按 basename（路径末段小写、去 query/hash）去重与封面同源的配图，封面只归属视频块、不重复成独立图片块；`cleanWeiboPostText` 另剥 wbpro 播放器浮层行（「播放视频」、纯时长、观看数/播放数正则）与零宽空格/BOM（零宽连接符保留，emoji 序列依赖）。以 `\u001F`/`\u001E` 分隔符返回（ArkTS 严格子集，勿改用 JSON 断言解析）；
  **`runJavaScriptExt` 的返回值是 JSON 转义串**——控制符变字面量 `\u001F`、引号变 `\"`、换行变 `\n`，且整串可能被
  一层 JSON 引号包裹（正文首字与最后一张图尾各带一个 `"`）；`parseWeiboPostBody` 检测到标记后先整体还原、再
  `stripBridgeWrapper` 去掉外层引号、每个图片段再 `trimImagePart` 兜底（不处理则最后一张图带尾引号、所有尺寸档 404，
  真机抓包证实）；`parseWeiboPostBody` 补协议相对前缀、`/orj360/`→`/mw2000/`（gif 不动）、按出现顺序去重；文本段落在前、
  图片块在后，无正文节点语义不变。B站动态/opus（`t.bilibili.com/<id>`、`/opus/...`、展开后的
  `m.|www.bilibili.com/opus/<id>`）经 `needsVisibleExtract` 并入「打开并提取」，视频/番剧仍 view-only；
  **`saveUrl` 落库前先 `PlatformLinkResolver.expand`**（单条入口统一展开短链，非短链零开销；`b23.tv` 动态展开为
  `m.bilibili.com/opus/<id>` 后 `needsVisibleExtract` 才为真），`samePlatformPage` 覆盖 BILIBILI（忽略 `m./www.` 漂移，
  短链一侧直接同一平台放行），`applyMetadata` 对 `bilibiliVisible` **只取元数据、不写裸 HTTP 残壳快照**（勿再二次
  `MetadataService.fetch(autoSnapshot=true)`）。点击图片经 `AppState.openImageViewer` 打开全屏查看器——载体是 `Index`
  **最外层**包装节点的 `bindContentCover`（普通 Stack 图层会被阅读层 cover 遮住）：双指/双击缩放、长图滚动、
  左右切本篇图片、长按保存相册（`showAssetsCreationDialog`，零新权限）与分享（`ShareOut.shareImage` 文件记录，异步拉起失败经回调给出可见提示）；查看器颜色统一 `app.color.viewer_*` 成对 token。
  设置项「阅读时加载图片」默认开（`ReaderSettings.loadImages`），关闭后不发起下载、显示已隐藏占位且不打开
  查看器。站点徽标/UI 图标三重过滤防进正文：`selectContainer` 选出容器后经 `preferInnerContainer` 内层优先
  （外层只多包少量 chrome、文本差 ≤`WRAPPER_TEXT_SLACK=300` 时改取内层，CSDN `#content_views` 胜过 `#article` 壳）；
  `IMAGE_DECOR_TOKENS` 扩到含 `vip/tag/icon/identity/badge/logo/level/expert/medal/honor/collect/heart/renew/read`；
  `SITE_UI_ASSET_HOSTS` 精确 host 丢 `csdnimg.cn`、`i-operation.csdnimg.cn`、`img-home.csdnimg.cn`、
  `profile-avatar.csdnimg.cn`——真实正文图在 `i-blog.`/`img-blog.csdnimg.cn` 子域，host 不等故保留。
  正文前置噪声同样剥离：`ArticleExtractor.stripLeadingChrome` 在 `BlockScanner` 之前对已选容器开头做保守清理——跳过
  `<link>`/注释/空占位元素，丢弃「内含块级标签的 `<a>`」（推广/CTA 卡片，如 `gcb-project-card`）、「短文本
  `<ul>`/`<ol>`」（分类/标签导航行）与「名字命中 `toc/catalog/directory/mulu` 的 `div/section/nav/aside`」
  （文章目录，如 `<div class="toc">`），遇首个其它元素即停（`.ets` 内注释说明为何在 HTML 层而非块序列判定：`flush()`
  每块重置 `linkOpen`，块上已无「整块被 `<a>` 包裹」信号）。容器「内层优先」比较 MUST 用 `normalizedTextLength`
  （空白归一化）而非 `strippedTextLength` 原始长度——公式/预排版空白会把外层壳撑大数千字、令 `#content_views`
  永不下探（真机实测原始差 3980、归一化差 158）。头部发布/阅读量/作者/关注等元信息在外层 `#article`、目录块在内层
  `#content_views`，靠「归一化下探 + 前置剥离」两者配合才清干净。能力规格见 `openspec/specs/reader-images/` 与
  `openspec/specs/article-extraction/`。
- **正文视频（reader-video）**：视频块 `ArticleBlockType.VIDEO=6` 与图片块同语义——`text` 恒空，不计字符、摘要、
  搜索与截断额度；封面/时长/简介等卡面字段不进选择复制。抽取三路：`ArticleExtractor` 识别 `iframe`/`video`/
  微信 poster 图（`videoOfPlayPage` 统一「平台识别→QQ 播放器→丢弃」级联，缺播放页地址必丢）；B站走
  `x/web-interface/view` 与 opus `MODULE_TYPE_VIDEO`（`parseBilibiliViewPayload`/`BilibiliOpus.appendVideo`，
  desc 经全量 JSON 反转义，落库前 trim）；微博经注入脚本带出的 poster/duration 段（`weiboPostDocument` 的
  视频块播放页=帖子页，`ReadingShell.gatherArticle` 的微博门控按**块存在**而非文本判定——纯图/视频帖无文本）；
  小红书视频笔记经 `xhsNoteDocument(note, pageUrl)` 产出单视频卡，播放页优先用携带 `xsec_token` 的源 URL
  （重建的裸 explore 地址在 https 回落时退化登录墙）。渲染：`ReaderView` `ArticleVideoBlock` 卡片（封面走
  `ReaderImageCache` 同链路、平台徽标、时长 chip、播放按钮；封面缺失出占位，失败不阻断播放），封面下方**无标题**
  （标题由列表行/详情栏承载，占位态标题回退文案保留），简介默认 3 行省略、`measureTextSize` 全文 vs 截断双测判定
  是否显示展开/收起（未截断不显示入口，空/纯空白整块不渲染）。播放：B站卡片经 `openVideoBlock` →
  `AppState.openVideo` 在 `Index` **最外层**第 4 个 `bindContentCover`（叠在图片查看器之外，一节点一 cover）拉起
  `VideoViewer`——ArkWeb 加载 `player.bilibili.com/player.html` 官方外链播放器，**强制 `DESKTOP_UA`**
  （含 Mobile 标识会被跳到移动壳）、顶栏仅关闭按钮，关闭回收 `onInactive()`+`stop()`+卸载、全局单实例；
  非 B站卡片回落 `openExternal()`（原生优先、https 兜底）。能力规格见 `openspec/specs/reader-video/`。
- 阅读/浏览器统一走 `Index` 根部的 `bindContentCover` + `ReadingShell`，不要往 `main_pages.json` 加路由；
  临时链接页不写 RDB/快照/`flowpage_reader`，只保留在 `ReadingEntry` 内存栈中（唯一例外：D14 书签 URL 浏览模式
  「阅读」提取成功经 `FlowRepository.applyWebExtract` 回填该书签快照，详见平台链接收笺条）。正文链接点击 → 原生抓取
  （`ReaderPageLoader`）→ 临时阅读页；非文档链接 → 内置 `Web`。浏览器「阅读」用
  `runJavaScriptExt('document.body.innerHTML')` 提取实时 DOM，同样复用 `ArticleExtractor`。
- **沉浸式系统栏**：组件安全区方案（`expandSafeArea` 绘制延伸，非 `setWindowLayoutFullScreen`），系统栏区域
  透出容器自身背景、内容留在安全区自动避让。已扩展 6 处屏幕边缘背景容器：`Index` 根 Stack、`FolderDrawer`
  抽屉列与遮罩、`InboxSheet` 遮罩（面板改贴底悬浮卡后不再自行扩展，遮罩独自承担弹层沉浸）、`SharePage` 根。新增屏幕边缘容器（弹层/抽屉/独立
  窗口页）背景色 ≠ 根 paper 时需自行附加 `expandSafeArea`；paper 同色界面由根 Stack 单点覆盖，勿逐页加。
  `bindContentCover` 保持 `enableSafeArea: true`（阅读层零改动承接）。能力规格见 `openspec/specs/immersive-ui/`。
- 删除语义：软删除 `deleted=1` 保留 30 天；彻底删除/过期清理会写 `tombstone`，同步先传墓碑再删远端文件。
  墓碑是“不复活”的唯一保障，任何清理路径都不能跳过 `addTombstone`。
- **浏览器书签流转（导入降阻 + 合并语义 + 批量收笺）**：书签 HTML 文件经系统分享面板或文件管理「打开方式」直达导入预览——`general.html` skill（`viewData`+`sendData` 双动作）注册在 `EntryAbility`：分享面板直接拉起主入口，`handleWant` 对 sendData want 用 `systemShare.getSharedData` 取文件记录、趁 want 授权新鲜读成字符串（官方收文件模式；勿改回「ShareAbility 中转暂存再拉起」——真机实测预览不出现，中转链路任一环断裂即失效）。`ShareAbility` skill 必须用精确类型 `general.hyperlink`+`general.plain-text`，勿声明父类型 `general.text`——UTD 里 `general.html` 是其子类型，会把 HTML 文件吸进收笺扩展造成分享面板双入口（真机反馈）；`EntryAbility` 文件 uri 路由统一 `pane=SETTINGS`，`SettingsPage` 以 `@Monitor('appState.pendingImportHtml'/'appState.libraryReady')` 消费（libraryReady 门控冷启动竞态）。`Index.aboutToAppear` 必须手动同步初始 pane——`@Monitor` 不重放挂载前变更。导入预览可选「按文件同步文件夹归属」（`ImportOptions.mergeFolders`）：仅 `source=IMPORT` 存量跟随文件文件夹（find-or-create 建链），先比较 folderId 再写（`setFolder` 走 dirty+rev 路径），重复导入零写零流量；语义标记应用抽为 `applyTopFolderMark` 供插入/合并两路共用。HTML 导出默认文件名带日期（`flowpage-bookmarks-YYYYMMDD.html`）。批量收笺：`extractAllUrls` 只认显式 http(s) 且在首个非 ASCII 字符处截断（中文行文无空格会把后续文字吞进路径）；收笺面板粘贴多链接出清单预览（域名+URL、点击移除——真机反馈：只报数量不直观）；`FlowRepository.saveUrls` 有显式 scheme 前置门——`normalizeUrl` 会把纯中文文本提升为合法 https 主机名，勿绕过；批量路径不做元数据抓取（N 链接 = N 网络请求）。`StreamHome` 根容器 `onDrop`（HYPERLINK/PLAIN_TEXT）收外部拖入链接（source=BROWSER），  `FolderDragSession` 活跃时必须忽略（内部书签拖拽会话优先）。能力规格见 `openspec/specs/bookmark-transfer/`、`openspec/specs/link-intake/`。
- **平台链接收笺（B站 / 知乎 / 公众号 / 小红书 / 抖音 / 微博）**：平台规则集中在 `common/PlatformLink.ets` 纯函数（识别 `detectPlatform`、`canonicalize`、`platformKeyOf`、`platformTokenOf`、`folderNameOf`、`platformKindTag`/`platformOfKindTag`、`appUriOf`），**不要**把 `spm_id_from`/`vd_source` 等塞进 `UrlUtil.isTrackingParam`——那会改变全部历史 `url_key` 语义，只对平台域名生效。识别范围：`bilibili.com`/`b23.tv`、`zhihu.com`（含 `zhuanlan`）、`mp.weixin.qq.com`、`xiaohongshu.com`/`xhslink.com`/`xhslink.cn`、`douyin.com`（含 `v.douyin.com`）/`iesdouyin.com`、`weibo.com`（含 `video.weibo.com`）/`m.weibo.cn`/`weibo.cn`；`t.cn` 是新浪通用短链，**不进 Host 集**、只参与展开并按最终 Host 归类（避免非微博 t.cn 误归）。落库前 `saveUrl` 先 `PlatformLinkResolver.expand`（单条入口统一展开短链，非短链零开销）再 `canonicalize`（B站保留 `p`/`t`，知乎/抖音丢弃全部分享参数；小红书笔记路径 `explore/<id>`|`discovery/item/<id>` 保留 `xsec_token`+`app_platform` 身份/访问参数、剥其余分享参数——丢 token 笔记退化为登录墙、`app_platform` 决定 og SSR 变体，设备实测缺一不可；公众号长链保留 `__biz/mid/idx/sn` 身份参数、`/s/<token>` 短链形态剥光参数；微博剥光分享参数、仅头条文章保留 `id`、视频（`video.weibo.com/show?fid=`、`/tv/show/<fid>`、`/tv/show?fid=`）保留 `fid`——查询式 `/tv/show?fid=` 若不保留会让所有微博视频塌缩到同一 `url_key`）；`b23.tv`/`xhslink.com`/`xhslink.cn`/`v.douyin.com`/`t.cn` 短链由 `PlatformLinkResolver` 用 rcp（RemoteCommunicationKit）HEAD 跟随跳转读 `effectiveUrl` 展开（2s 超时，失败按原链接收下；`saveUrl` 单条入口与 `SharePage` 均已接线）。**`@ohos.net.http` 的 `maxRedirects: 0` 收到 3xx 会直接抛 2300047 而非返回响应，Location 永远读不到——旧「HEAD + 不跟随读 Location」机制从未真正展开过任何 302 短链，勿改回**（`headNeedsGetFallback` 已随旧机制删除）。归类只复用已存在的平台文件夹（`folder.kind = platform:bilibili|platform:zhihu|platform:wechat-mp|platform:xiaohongshu|platform:douyin|platform:weibo`，文件夹名 B站/知乎/公众号/小红书/抖音/微博，随同步透传、HTML 导出天然忽略）；首次创建由设置项「首次分享时自动创建平台文件夹」控制（默认关），同名手工文件夹可承接但**不改写**其 kind。旧库带分享参数的行靠 `BookmarkDao.findByPlatformToken`（domain + 参数化 LIKE）兜底，再比较 `platformKeyOf` 判重——分P 不同视为不同条目，勿合并；小红书 `explore`/`discovery/item` 双路径同 noteId、抖音 `douyin.com`/`iesdouyin.com` 双域名同作品 id 统一键去重；公众号 token 与长链 `sn` 各自同形态查重，短/长链跨形态互不可离线推导、抖音短链未展开提不出作品 id、微博 PC 形态 mid 与移动形态数字 status id 互不可离线推导——跨形态按新条目收下（规格已声明限制）；移动重定向同帖识别 `RE_WEIBO_STATUS_TOKEN`：`m.weibo.cn/(detail|status)/<token>`（token 与 PC `/<uid>/<token>` 形态字符串相等，真机重定向实证）键入 `weibo:mid:` 命名空间，`platformKeyOf` 回填门控与 `platformTokenOf` 保存侧查重双落点，数字 status id 互不可推导限制不变。`SharePage` 重复分享必须显示「已在库中 · 位于 X」，不得静默关闭。详情/阅读层外跳统一走 `common/OpenExternal.ets` 的 `openExternal()`（两处共用，勿再内联 scheme 优先逻辑），先试 `appUriOf`（B站 `bilibili://`、知乎 `zhihu://`、小红书 `xhsdiscover://item/{id}`、抖音 `snssdk1128://aweme/detail/{id}`、微博 `sinaweibo://detail?mblogid={mid|id}`；微博头条文章/视频无已验证映射返回空串走 https），失败回落 https；公众号无原生 uri 直接 https。B站元数据走匿名 `x/web-interface/view`（`BilibiliMetadata`，正则取字段以避开 JSON 类型断言），命中产出视频块快照（视频卡即正文，走常规快照写入路径，不再置 `snapshotStatus=OFF`），失败静默回落 `MetadataService`；抓取 UA 按平台分策（`MetadataService.userAgentFor`）：知乎用 `HttpHeaders.CLIENT_UA` 诚实自称客户端、其余平台用 `BROWSER_UA` 真移动 UA，fetch/checkLink 头集除知乎外均带 `Accept-Language: zh-CN,zh;q=0.9`——知乎 fetch/checkLink 不带（v5 复刻第一轮成功请求形状，虽仍未恢复直抓，保留为历史唯一成功形状）；勿对知乎复用 BROWSER_UA；知乎直抓终局不可达，根因为知乎边缘（腾讯 EdgeOne）对裸 HTTP 客户端下发 JS 质询（403 + 650 字节 `zh-zse-ck` 壳 + `zse-ck/v4` 解题 JS + `_xsrf` cookie，真浏览器执行 JS 后放行）——同设备同时刻对比已证 ArkWeb 完整渲染而 `@ohos.net.http` 只收质询壳：客户端辨别，非 IP 封禁、非请求头，任何头组合都过不了，勿再在抓取层追投；正文主路径为 D14 设备侧回填：浏览模式「阅读」DOM 提取成功且 live URL 与书签 URL 一致时经 `FlowRepository.applyWebExtract` 回填快照（`snapshotStatus=DONE`、标题空/域名回退才覆盖、`ArticleSignature.differs` 清阅读位置、rev/dirty/notify；`snapshotStatus=OFF` 行跳过），`ReadingShell.extractFromWeb` 原位切阅读态不再推临时层；知乎/微博/抖音书签的正文补全入口是一键「打开并提取」（D2/D10；裸 HTTP 直抓终局不可达，勿再在抓取层追投）：`DetailContent.refreshMetadata` 顶部经 `supportsWebExtract()`（`needsVisibleExtract`）分流写「打开并提取」意图并 `openReading` 一个 BROWSER 模式 seed（`AppState.requestOpenAndExtract`；`snapshotStatus=OFF` 行入口直接如实提示「自动快照已关闭，可在设置中开启」早退、不写意图），覆盖详情栏空态 CTA 与操作行两入口；提取载体**只**是阅读层 `bindContentCover` 内的可见 Web（`ReadingShell` 的 `webController`）——`applySeed` 读到意图即加载书签 URL、就绪探测与提取都在**同一 Web 实例**上完成，`Index` 曾条件挂载的隐藏 `HeadlessExtractor`（全窗 1% 不透明度隐藏实例）已删除，**勿恢复**：隐藏实例加载始终起不来、也不共享可见 Web 的渲染/质询/访客态，正是旧一键提取 20s 超时的根因；就绪探测两级轮询（1.2s 取 `innerHTML.length`、≥2KB 取整页 HTML、40s 时限且**自 `onPageEnd` 起算**）与 `verdictOnProbe`/`verdictOnExtract` 复用 `common/WebExtractPlanner.ets` 纯函数（设备端套件离线覆盖；**内容优先于时限**——已就绪内容跨过时限仍提取/写入，时限只停止等待不丢弃内容；`onPageEnd` 会重置时限基准并立即触发一次探测，但**不作完成信号**——质询多轮 reload 重复触发、是否成稿仍由正文判定；`applySeed` 仅在 `browserSrc` 变化时重置 `webMounted`，否则二次 `openReading` 会让探针永久跳过、一直转圈到超时）；提取走 `ArticleExtractService.extractAsync`，成功后复用 `writeOutcome`（平台身份一致回填快照并原地阅读，身份不符压临时阅读页）、意图清除；失败留在 BROWSER 并 toast「没翻出正文（可能需要登录或验证），可点「打开原文」手动提取」、意图清除；进行中态在阅读层 BrowserPane 叠「正在翻出正文…」pill，详情页用 `isExtractPending` 复用 ReaderView loading）；D15 手动回落口保留：「打开原文」（`openInAppBrowser`）与 `ReadingShell.retryCurrent` 书签态分流 `switchToBrowser()`；操作行知乎/微博/抖音「提取正文」/其余「重新抓取」——操作行动态 label 直接内联 `Text`，经带参 `ActionLabel` 传参会跨选中残留（代码约定「带参 @Builder」坑的又一实例）；`ReaderView` 知乎/微博/抖音空态文案按宿主区分（平台名按链接映射）——内联详情栏（`immersive=false`）CTA「提取正文」无引导行，沉浸阅读层（`immersive=true`）保留「去浏览器提取」+ 引导行（该宿主 onRetry 仍路由浏览器，文案必须如实）；`documentStartScripts()`/`MAX_WEB_HTML` 公共件在 `common/WebDocument.ets`（ReadingShell 使用）；通用 DOM 提取的桥接解码 `decodeWebHtml`（`common/WebHtmlCodec.ets`）还原 `\n`/`\t`/`\r` 三分支（`\\` 分支先行，页面内真正的字面 `\n` 内容经 `\\n` 仍还原为字面、不被双解）——`runJavaScriptExt` 桥接的真实换行不再以字面 `\n` 混入正文，浏览器模式「阅读」与各平台一键提取的通用分支共享该解码（`ReadingShell.gatherArticle` 唯一调用面）；微博裸 HTTP 抓取一律跳过（`applyMetadata` 直接 FAILED：访客系统以 200 返回标题 `Sina Visitor System`）；通用拦截页守卫 `common/BlockedPage.ets` 的 `isBlockedPage` 命中标题/HTML 特征即判抓取失败、不写标题描述正文（存量脏标题不批量清理）；微博正文以渲染后 DOM 文本为准（`common/WeiboDom.ets`：页面内按 `feed_list_content`/`weibo-text`/`WB_text` 取最大可见文本，`cleanWeiboPostText` 过滤导航/热搜/播放器行；一键提取与浏览模式阅读共用；返回文本须含字母/数字/中文，纯引号或标点视为未命中（访客墙空引用占位会返回字面 `""`，曾整段写入引号），未命中即失败、MUST NOT 写整页，一键提取也不回退整页 HTML）；`ArticleExtractor.largestWeiboPost` 作为 HTML 路径兜底（绕过通用正文比例与 200 字符门槛）。知乎「打开APP」横幅剔除走通用 junk 过滤：`JUNK_NAME_PIECES` 的 `appbanner` token 命中侧栏 `Card AppBanner` 下载卡（spike 取证横幅在正文容器外、类名稳定；`AppBanner` 是 CamelCase 无分隔符，既有 `banner` piece 不命中，token-by-token 拆词后整子树移除）；移动版横幅变体类名未取证（本机默认 UA 含 PC、知乎恒下发桌面版），按已声明限制降级；存量污染快照不批量清理，重新提取逐条覆盖。标题：页面 `document.title` 未登录为访客系统文案、不得使用（`saveUrl` 存空且去重时自愈，`applyWebExtract` 重新提取时重置为域名）；知乎/微博回填门控按 `platformKeyOf` 匹配同一平台身份（`samePlatformPage`：知乎忽略分享/风控参数与 www 漂移，微博忽略 `from`/`#comment`）——`ReadingShell.gatherArticle` 先比 `isSameUrl` 再退回平台键（live URL 漂移仍可回填）；一键提取抽到正文即复用 `writeOutcome`（平台身份一致回填快照并原地阅读，身份不符才压临时阅读页）、不得死等 perfect URL 匹配到超时；`isSameUrl`/`samePlatformPage` 回填门控由手动「阅读」与一键提取共用；抓取失败可观测性：`MetadataService.fetch` 三失败路径（rejected/empty/exception）+ `applyMetadata` FAILED/EMPTY 分叉 hilog 输出 url+responseCode（14.2）；公众号标题/正文靠 `MetadataService` 抓取，微信文章页 ~3.5MB、`id="js_content"` 在 ~546K——**正文快照可用的三前提**：请求带 `HttpHeaders.BROWSER_UA` 真移动 UA（假 UA 被平台区别对待）、`Limits.fetchBytes` ≥2MB（512KB 截断令快照成代码垃圾，用户实测根因）、`ArticleExtractor.cutUnterminatedNoise` 尾切（截断窗内首个未闭合代码型标签起整段丢弃，防 `var __INLINE_SCRIPT__` 泄入正文）；小红书走专用 SSR 解析（`common/XhsNote.ets`：从 `"data":{"noteData":{…}}` 取 title/desc/imageList，正文=desc 清洗+图片块；抓取改走 `discovery/item/<id>?xsec_token=…`、仅抓取时忽略 `app_platform`（android 变体实测落安全页）；无 noteData/安全页不写快照；自动抓取与阅读层「阅读」都不再走通用 `ArticleExtractor`；`samePlatformPage` 按 note id 判同一页；`applyMetadata`/`applyWebExtract` 对空/域名/`小红书`/` - 小红书` 泛化标题用 noteData.title 修复）；抖音走可见提取家族：`isBlockedPage` 抖音错误壳标记（title「在抖音记录美好生活」+ HTML「请尝试在抖音内观看」；「抱歉出错了」是通用感叹、按 design D1 有意不标记），`applyMetadata` 对 DOUYIN 短路返回 FAILED（对齐微博访客墙口径），收笺 fail-open 不变；`needsVisibleExtract` 覆盖抖音，`__FP_DY_DETAIL` 捕获钩子三通道（PC UA 的 www 页 `/aweme/v1/web/aweme/detail/` XHR、移动 UA 驻留 share 页的 `/web/api/v2/aweme/iteminfo/`/`slidesinfo` XHR——真机平板移动 UA 不去 www、www 通道不触发——及 SSR `_ROUTER_DATA.loaderData[*].videoInfoRes` 槽空回落），keep-first + 载荷须含 `"aweme_id"` 门控（防空槽/守卫响应毒化），钩子落 `common/WebDocument.ets` 与 `documentStartScripts()` 同址；解析纯函数 `common/DouyinNote.ets`（`XhsNote`/`BilibiliOpus` 家族位次，正则取字段避开 JSON 类型断言：标题=caption 去尾部话题串、正文=caption 原文切段、`media_type` 分叉视频/图集块、`text_extra[].hashtag_name` 话题列表）+ `core/service/DouyinExtractService.ets`（taskpool 4s 超时 + 同步回退，对齐 `XhsExtractService`）；话题标签并集去重经 `applyWebExtract(id, article, title, tags)` 单事务并入（标签合并与快照写、rev/dirty/notify 同一仓库写；platform-tags 能力，微博/小红书后续同语义扩展）；state 探针统一走 `ReadingShell.encodedStateFromWeb(script)`（percent-encode 过桥，B站 opus 与抖音共用）。设备运行时 `URLSearchParams.get` 对缺失键返回 `undefined`（非声明的 `null`），`=== null` 守卫会漏判抛 `Cannot read property length of undefined`——取参统一走 `PlatformLink.ets` 的 `queryParam`（`typeof` 收窄），新增取参勿直调 `searchParams.get`（真机分享 B站视频收笺失败的根因）。能力规格见 `openspec/specs/platform-link/`。
- **B站 opus 正文（bilibili-opus-body）**：`/opus/<id>` 是 SSR，正文在 `__INITIAL_STATE__.detail.modules`（m 页根为 `opus.detail`）的 `MODULE_TYPE_CONTENT.paragraphs`：`para_type:1` 文本（节点 `word.words`/`rich.text`）、`2` 图片（`pic.pics[]`）、`6` 关联游戏卡跳过；相册工具栏（收起/查看大图/旋转）不在结构化数据里。移动 UA 下 `www.bilibili.com/opus` 经 3xx 到 `m.bilibili.com/opus` 仍是 SSR（`t.bilibili.com/<id>` 才是壳），`applyMetadata` 解析成功即写快照、失败维持「打开并提取」。可见 Web 用 `window.__INITIAL_STATE__`（SSR 脚本执行后自删，勿读 `document.body.innerHTML`），经 `encodeURIComponent` 过桥后复用 `common/BilibiliOpus.ets`（`bilibiliOpusStateScript`）。文本反转义 `\n\r\t\uXXXX`，空行切段、段内单 `\n` 保留；图片用 JSON 原始 URL（不带 `@264w`）升级 https 并带宽高。解析走 taskpool（`BilibiliOpusExtractService`）；桥接反转义共享件是 `common/WebBridge.ets`。能力规格见 `openspec/specs/platform-link/`。

- **分享详情页会话收口（share-detail）**：`ShareAbility` 把 `UIExtensionContentSession` 存进 `AppState.shareSession`
  （勿改回存 `UIExtensionContext`）；`SharePage` 收口必走 `session.terminateSelfWithResult({ resultCode })`——
  保存成功 `ShareAbilityResultCode.CLOSE`、取消与系统返回（`onBackPress`）`BACK`；`getSharedData` 失败按官方样例
  `session.terminateSelf()` 中止、不加载空表单。旧收口销毁扩展上下文不向分享面板上报结果码，真机会等到
  「system share result time out」；保存失败提示必须页内 `hintText`——`AppState.toast()` 只在 `Index` 渲染，
  扩展会话独立 `@Entry` 看不到。能力规格见 `openspec/specs/share-detail/`。

- **分享出**：三入口（书签行「…」面板「打开」后、批量栏仅选中书签>0、阅读层「⋯」菜单「复制链接」后）统一走
  `common/ShareOut.ets`（单条 HYPERLINK 记录 + DETAIL 预览；多条聚合为一条 PLAIN_TEXT 记录、内容单行空格分隔
  URL、DEFAULT 预览）。平台约束（真机实测）：系统分享不支持多条纯文本/链接记录分发——BATCH 批量通道仅对
  File 记录有效（错误码 1003702001），QQ 把文本记录按整段 schema 解析（行内标题、换行均触发「schema不合法」），
  备忘录只收首条、华为分享拒发多记录；故多条只能聚合单行文本。API 26 无面板 `close()`，`ShareOut.dismiss()` 落地
  为 off('dismiss')+释放引用（幂等吞错），宿主 `aboutToDisappear` 收口。App Linking 收端基础设施已休眠预置：
  `module.json5` 独立 skill（https + dunodoge.com + pathStartWith "s" + domainVerify）+ `EntryAbility` /s 路由进阅读层
  + `ShareUtil.shareLinkOf/shareLinkTargetOf`；发端包装暂缓——待服务器 `/.well-known/applinking.json`（appIdentifier
  6917619579162930870）与 `/s` 302 端点、AGC 应用链接发布上线后，ShareOut 两处 `link.url` 改回 `shareLinkOf(...)` 即启用。
  能力规格见 `openspec/specs/share-out/`。
- **书签行快捷操作（单列菜单 + 左滑 + 可撤回删除 + 全屏文件夹选择页）**：行尾「…」弹层为单列菜单——`MenuRow`
  私有 struct（`StreamHome.ets`）：44vp 行高、hover/press `surface_alt`、危险项红字、focusable + Enter/Space；非回收站
  操作集 = 分享/多选/移动到文件夹/归档/标记已读/删除（「打开」「加星标」已移除，由行主体点击与行尾星标承担），回收站 =
  恢复/彻底删除/多选。左滑走内建 `ListItem.swipeAction`，end 用 `SwipeActionItem` 对象形态：分享/删除两块 64vp
  `surface_alt` 图标块（分享 `sys.symbol.share` 复用 `ShareOut.shareBookmarks`，删除 danger 红 `sys.symbol.trash`）+
  `onAction` 长距删除区（默认 56vp，超阈值抬手直接删除）；`edgeEffect` 默认 Spring 即非线性展开/回弹，勿自研手势。
  禁用谓词 = 回收站视图 || 批量选择态 || 已删行，禁用时 `SwipeActionOptions` 不设 end（无划出内容即无手势）。
  删除按钮与 `onAction` 统一软删（`deleteMany`）+ 带「撤回」toast（回调 `restoreMany`，失败提示「恢复失败，请到回收站
  找回」）；分享后 `ListScroller.closeAllSwipeActions()` 收起露出区（`streamScroller` 与 List 一对一绑定）；swipe
  展开即关「…」弹层（`onStateChange` 到 EXPANDED 置 `showActions=false`）；菜单「删除」仍走 AlertDialog 确认。
  toast 基建：`AppState.toastWithAction(text, ToastAction.of(label, run))`——显式类禁裸对象字面量，带操作停留
  5000ms、纯 `toast` 2400ms 且清空操作，`runToastAction` 执行回调并清空（ohosTest `Toast.test.ets` 覆盖）。
  全屏文件夹选择页 `FolderPickerPage` 挂 `Index` 根 Column 的第二个 `bindContentCover`——阅读层 cover 在根 Stack，
  一节点一 cover 勿同节点双绑；入口 = 行菜单「移动到文件夹」写 `AppState.folderPickOpen` / `folderPickBookmark`
  （整 Bookmark 对象非裸 id：选择页同步取标题与当前归属，免挂载期异步查询）；`FolderPicker` 的 `confirmMode` 仅供
  该页（`pick`/`pickRoot`/`submitCreate` 只高亮暂存 + 下钻并发 `onStage`，MUST NOT `onPick`），详情编辑器/批量栏/
  文件夹面板三个内联使用点不传参行为零变化；未点底部「移到这里」确认条离开零归属写入——只暂存不落库
  （confirmMode 下「新建文件夹」是真写入，离开仍保留；`onWillDismiss` 放行 + `onDisappear` 复位）。
  能力规格见 `openspec/specs/stream-row-actions/`、`openspec/specs/bookmark-folders/`。
- **浏览器书签镜像（browser-bookmark-sync）**：`extension/`（MV3，独立构建）作为 WebDAV 的第三个对端，
  按 `FlowPage/v1` 合同读写 items/folders/tombstones；镜像根可选书签栏/其他书签/任意文件夹，接管前把子树
  备份到 IndexedDB（不上行），回退 = 暂停同步 → 恢复备份 → 清台账重认领（不得向远端发 DELETE/墓碑）。
  镜像根在流笺侧用一个根级文件夹表示（书签栏 `kind='toolbar'`、其他书签 `kind='unfiled'`、普通文件夹
  `kind=''`，按 kind/同名 find-or-create）；流笺根级条目直接落在镜像根下并保留原 `folderId`。默认根必须按
  固定 id `'1'/'2'`、成对默认标题，或回退到合成根（**不得只按根下前两个文件夹**）——华为浏览器
  6.11.2.300 根下直接是用户顶层文件夹（学习/开发/…），没有默认文件夹节点，合成根即「书签栏（全部书签）」；
  保存/接管前校验根存在且为文件夹，失效根阻止备份，同步中父节点失效回落到镜像根并计入「修正」，浏览器
  位置越界（`Index out of bounds`）改为省略 index 重试；下载侧同父同名流笺文件夹共享已映射浏览器文件夹（alias），
  不再创建第二个浏览器文件夹（旧版误接管的重复「学习」由此收敛）。
  图标由 `AppScope/resources/base/media/foreground.png` 派生 16/32/48/128；设置页三段式含连接测试与
  书签树诊断（`extension/options/`）。
  上行只写 `url/title/folderId/createdAt/updatedAt/rev/deviceId`，`deviceId` 固定 `ext:<uuid>`；下行不改
  阅读态/星标/标签/备注/摘录/快照。扩展侧 LWW 用本地事件时间 `dirtyAt` 与远端 `updatedAt` 比较，412 保持
  dirty 下轮再收敛；浏览器事件只置脏 + `alarms` 周期同步。App 侧 `upsertFromRemote` 对「不同 id 同
  `url_key`」按 LWW 收敛（败者墓碑 + conflict 记录，快照/正文索引随胜者保留），并对 `ext:` 记录保留
  App 专有字段；`SyncRecord.fromBookmark` 上传时不回传 `ext:` 身份。身份链两端共用
  `contracts/url-key-vectors.json`（`normalizeUrl` + 六平台 `canonicalize/platformKeyOf` + 短链展开后形态）。
- 上传竞态：PUT 前记录 `rev + updatedAt`，成功后仅当仍匹配才回填 ETag 并清 `dirty`；不匹配说明同步期间
  又被编辑，必须保持 dirty。
- 传输层瞬时失败重试（`WebDavTransport.request()` 内，覆盖所有动词）：429/502/503/504 与 `NET_*` 网络错误
  按 500/1000/2000ms 退避、最多 3 次尝试；`Retry-After` 优先但 >5s 快速失败；401/403/404/409/412 等不重试
  （LWW/If-Match 快速失败语义不变）。决策纯逻辑在 `WebDavRetryPlanner`，重试成功不计入报告失败数。
- 限流自适应节流与熔断早停（`WebDavPacer`，同文件）：重试耗尽于 429/503 才激活全局节流（基础 1000ms，
  `Retry-After` 融合上限 30s，成功 ×0.8 衰减、<100ms 退出）；节流下连续 3 次耗尽 → 传输层置熔断、后续请求
  立即抛 `THROTTLED_ABORT`，引擎跳过剩余阶段并报「服务器限流，本轮提前结束，剩余条目下次同步继续」，
  未处理条目不计失败（`SyncReport.throttled`）。坚果云等 ~1 req/s 服务商的批量上传/下载靠节流磨过、
  硬限流窗口靠早停兜底；正常服务器零额外等待。
- 同轮集合同步顺序：文件夹先于书签（`SyncEngine.run()`），避免服务商限流时大批书签上传耗尽配额导致
  文件夹阶段持续饥饿（云端 folders 目录空）。能力规格见 `openspec/specs/webdav-sync/`。
- **快照 opt-in 同步（snapshot-sync）**：开关 `flowpage_settings.sync_snapshots` 默认 false，每轮开始读一次；
  关闭态零快照请求。远端 `FlowPage/v1/snapshots/<id>.txt`（一笺一文件、与本地字节一致），目录按需 MKCOL。
  上传阶段在书签之后、墓碑之前：`SnapshotStore.listFiles` 的 `size:mtime` 对 `sync_state.snap_ledger:<id>`
  台账 diff，变化/新增才 PUT，成功写台账并同时写 `snap_remote:<id>`（同轮索引可用）。每轮一次
  `propfindSnapshots()` 维护 `snap_remote:<id>`（新增/变更覆盖、远端消失删行），只记清单不下载。
  打开链路在 `FlowRepository.loadArticle`：本地无可读快照（DB path 与 canonical 文件都判）且索引命中才
  `getSnapshot` → `SnapshotStore.save` → 台账 → `bookmark_body` → `notify()`；本地优先绝不覆盖，
  `snapshotStatus=OFF` 跳过，失败 toast 回落。墓碑两处阶段（远端墓碑与本地墓碑推送）删除远端快照并清
  `snap_ledger:`/`snap_remote:`（仅对上传过的 id 发 DELETE，避免 folder id 与重复 404）。传输层五个
  snapshots 动词全部复用 `request()` 的重试/Pacer/熔断。阅读位置仍只存本机。能力规格见
  `openspec/specs/snapshot-sync/`，决策见 `docs/adr/0009-snapshot-opt-in-sync.md`。
- 数据库没有版本号/事务迁移框架：建表用 `CREATE TABLE IF NOT EXISTS`，加列同时改 `Database.SQL_BOOKMARK`
  并在 `Database.applySchema()` 的 `addColumn()` 列表补一条吞异常的 `ALTER TABLE`（现有 `dirty` /
  `link_status` / `link_checked_at` / `domain` 即此模式）；`SyncStoreTest` 用旧表结构验证迁移幂等。

## 性能约束（阅读页）

- **禁止在 UI 线程循环调用 `ArticleExtractor.extract()` 或 `ReaderSearchCore.searchBlocks()`**。阅读页链路
  （`ReaderPageLoader.load()`、`ReadingShell.extractFromWeb()`、`FlowRepository.applyMetadata()`）必须走
  `ArticleExtractService.extractAsync()`（taskpool，4 s 超时 + 同步回退）；阅读页搜索必须走
  `ReaderSearchService.search()`（taskpool，2 s 超时 + 同步回退，索引构建 ≤10 ms 留 UI 线程一次性）。
  `ArticleDocument` 不是 Sendable，跨线程只传 HTML 与 `ArticleCodec` 字符串/`number[]`。
- 热点正则必须模块级复用（`ArticleExtractor`、`MetadataService` 均如此），不要在函数内 `new RegExp`
  或堆重复 `replace` 链；改动抽取器后要复测耗时。
- transient 页性能预算（Pura 70 / 648 块 / 101,620 字符）：首屏布局 ≤ 600 ms，单次「点击链接→新页可读」
  ≤ 1.7 s。模拟器口径（2026-10-25 第三轮）：layout 中位 259 ms、click→layoutDone 672 ms、
  leaf500(1,999 块) layout 272 ms / 总 1,048 ms。`ReaderView` 首屏 `INITIAL_BLOCKS=200`、每次
  `BLOCK_BATCH=200`，**不要**一次挂载整篇（实测 648 块一次挂载约 3 s、VmRSS 553 MB）；改窗口/恢复/搜索
  逻辑后要复测 `uitest dumpLayout` 节点数、`VmRSS` 与 1/5/10/20 次下钻。
- **下钻整帧间隔由新页 200 块构建主导**（第三轮对照实验：初次打开 ≈ 下钻 layout），旧页销毁边际成本
  ≈0–20 ms——不要再把该帧归因给「拆解」，也不要为拆解引入双槽延迟销毁（收益/风险倒挂，已评估否决）。
- 改 `ReaderView` 必须保留：目录、进度、位置恢复（含窗口外块）、搜索命中、链接点击、临时页「收藏这一页」。
  **已知边角（未修）**：位置恢复到窗口外块在超大页上时序敏感（10×200 ms 重试内测量未完成即耗尽则回落顶部
  且进度条残留目标值，第三轮 4 试 1 失）；改恢复逻辑时优先验证 leaf500 尾部恢复。
- **阅读栈内存形态机**：`ReadingShell.back()` 出栈即裁 `entries` 尾部（被弹层无前进路径）；push 后 600 ms
  空闲把非当前层 article 压为 `ArticleCodec.encode()` 串（`entry.compact`），pop 回时 decode（12–15 ms/648 块，
  ≪100 ms 门限）。改栈逻辑必须保持这两条不变量，并复测 20 层 VmRSS。
- 判断主线程阻塞用 20 ms `setInterval` 心跳并记录最大间隔；只看 hilog 阶段时间戳会把「上一页拆解/GC」
  误判成网络耗时。模拟器测量注意：连续 `dumpLayout`+`hdc file recv` 会触发病毒扫描风暴污染心跳
  （出现过 6.7–8.1 s 假阻塞），心跳采样必须在无并发 hdc 操作的静默窗口；`uitest keyEvent`（ESC）在长会话
  后可能被系统焦点吞掉，UI 驱动 pop 用界面「返回」按钮。
- 本节性能数字是当前权威口径（易变数字唯一维护点）；复测方法与各轮原始数据见
  `docs/records/05-browser-link-reading.md` 与 `openspec/changes/archive/2026-10-26-reader-perf-round3/`。

## 代码约定

- ArkTS 严格子集：禁止 `any`、`as` 断言、结构化类型、动态属性访问；对象字面量必须有显式类型上下文。
  存量 `as` 只剩平台类型边界（`JSON.parse` ×2、WebDAV 动词/响应头、HTTP 响应头收口在
  `common/HttpHeaders.ets`、`BusinessError` 统一收口在 `common/PlatformError.ets`），新增业务代码不要再用 `as`。
- 主 UI 统一 V2 装饰器；**只有** `entry/src/main/ets/widget/pages/` 的桌面卡片使用 V1
  `@Component` + `@LocalStorageProp`（FormKit 约束），不要混用。
- 文件夹管理属主页：`FolderPanel` 挂在最左页面栏——≥1000vp 停靠在 `SideNav` 内（导航项下方，栏宽 280vp，
  ☰ 可收起/展开，默认展开）；<1000vp 由悬浮页签迷你栏打开左侧抽屉（遮罩，点外部/返回关闭，入口唯一）。
  抽屉主导航同源 `NavList`，主页头部不放 标签/同步/设置，<1000vp 无 ☰ 只剩品牌块，≥1000vp 保留 ☰。
  树的展开集合、滚动位置与抽屉开合在
  `AppState`；跨列多选与拖拽会话也走 `AppState` / `FolderDragSession`，投放由侧栏直接提交。点树行把流过滤到
  该文件夹的**直属书签**（`BookmarkQuery.folderId` 等值，子文件夹内容经其行下钻；树行计数仍含全部子孙）。
  长按拖拽只改归属（`bookmark.folder_id` / `folder.parent_id`），**不写** `position` / `createdAt`；
  批量与拖拽共用 `FlowRepository.batchMove/batchMoveOut/batchDelete`，单次 `notify()`。行操作入口是行尾
  「…」`sys.symbol.more` 锚定面板（桌面右键同入口；单列菜单与左滑操作集见「书签行快捷操作」条），不要再加长按菜单
  或 context menu；无拖拽路径经 `FolderPicker`。树行点击/无障碍/键盘挂全高 42vp 行容器，勿挂随文字高度包裹的
  内容子 Row（内容行高度=文字高度，行内上下留白点击会落空——真机反馈根因）；「…」与多选勾选靠子节点命中优先
  保持独立热区，改名中整行点击走 `editingId` 早退守卫。树行反馈背景分级
  row_drop > row_selected > surface_alt > 透明，选中行不被 hover/按压覆盖（驱动机制同图标条）。`SideNav` 根
  Column 勿加底部 padding：自由窗底缘会残留空白纸面，底部贴合与系统栏避让交给安全区机制。
- 动态文案不要只放在带参 `@Builder` 里：实测 `ReadingShell` 的「网页/阅读」标签在模式切换后会残留旧值，
  改为直接内联 `Text` 或提升到 `@Local` 状态；其余带参 builder 的静态文案不受影响。
- `ForEach` 键值必须覆盖行内会显示的可变字段（如 `${id}|${name}|${count}`）：普通 DTO 不是 `@ObservedV2`，
  只用稳定 id 作键时数据源替换会复用旧行、名称/计数停在旧值，直到页面重建才更新。现有示例见
  `FolderPanel` 树行、`StreamHome` 书签行（含 `rev|updatedAt`）与 `TagsPage` 标签行；往行内加新可变字段时同步加入键值。
  嵌套 `ForEach` 时外层键也必须随内层可见内容变化，否则外层行复用、内层不会重建。
- 图标一律 `SymbolGlyph` + `sys.symbol.*`（☰ 与资料库迷你栏图标按状态映射 `open_sidebar`/`close_sidebar`
  ——展开/打开显 open、收起显 close，真机反馈校准勿反；加=`plus`、更多=`more`、
  关=`xmark`；资源名以 SDK `ets-loader/sysResource.js` symbol 组为准，勿凭记忆猜名）。`SymbolGlyph.fontColor`
  只收 `Array<ResourceColor>`（`[$r(...)]`）。hover/按压反馈用 `onHover((isHover: boolean)=>…)` 与
  `onTouch` Down/Up/Cancel 驱动 `@Local`，条件切换 `surface_alt` 背景（`hdsEffect.pressShadow`
  在非 HDS 组件实测不渲染）；Button 先 `stateEffect(false)`；**不要用 `stateStyles`**
  （plain 组件按压背景残留、hover 误触发），API 26 也无 `hoverable` 属性。小按钮热区用 `responseRegion`
  扩到 44vp，别放大可视尺寸。
- 内置 Web 复用 `INTERNET` 权限，不要新增权限；`target=_blank`/`window.open` 用
  `javaScriptOnDocumentStart` 中和，ArkTS 不能给 `ControllerHandler.setWebController` 传 `null`。
  离开浏览模式后 Web 会卸载，调用 `WebviewController` 前必须检查 `webMounted`。
- 颜色一律 `$r('app.color.*')`（`resources/base|dark/element/color.json` 成对维护）。当前没有 i18n 层，
  页面文案是内联中文，只有应用名/Ability 标签在 `string.json`。
- 界面文案禁未实现功能预告占位与定位/抒情式 slogan（侧边栏 footer、关于 tagline、页面副题已删），
  数据行为/隐私告知与空状态引导保留；设置页版本号运行时读包配置 `versionName`，不要硬编码。
  规格见 `openspec/specs/ui-copy/`。
- 日志 `hilog`，domain `0x0000`，TAG `'flowpage'`。
- 注释只写代码表达不出的约束，英文，与该文件现有风格一致。
- 提交遵循现有 Conventional Commits（`fix(sync): ...`、`docs: ...`）；**未经明确要求不要 commit/push**。

## 待决事项

1. 是否提供第二台鸿蒙设备，用于碰一碰、分布式与更多跨端验收。
2. 是否配置 App Linking 域名并完成 `/.well-known/applinking.json` 校验。
3. 内置浏览器是否扩展为多标签/无痕（当前单标签、可编辑地址、阅读模式切换）。
4. 服务卡片与键盘完整路径的人工验收由谁在何时完成。

## 文档地图

- 文档索引：[docs/README.md](docs/README.md)；分层架构详解：[docs/wiki/](docs/wiki/README.md)。
- 方向性决策（为什么这样做）：[docs/adr/](docs/adr/README.md)，append-only，推翻走 Superseded 链。
- 进行中与已完成变更：`openspec/changes/`；能力规格（系统持久行为契约）见 `openspec/specs/`；规划新变更先看 `openspec/config.yaml` 内的项目约束。
- `docs/quality/`、`docs/records/` 是只追加的历史快照；文档里的勾选只是声明，落地与否必须回代码与测试
  验证。现有 `docs/records/01-implementation-log.md` 含历史批次记录，可能落后于代码（例如“28 个用例”、
  已删除的 `BrowserPage`/Permissions），以源码和本文件为准。
