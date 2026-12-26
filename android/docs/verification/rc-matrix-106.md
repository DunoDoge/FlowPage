# 106 项 RC 追踪矩阵（§13.3）

> 基线：`android/foundation-integration` @ 7ec0047；分支 `android/a/rc-matrix`。设备基准：Pixel_Tablet / Pixel_10 **模拟器**（API 36，非真机）。
> 覆盖 design 2.2–2.5：**I01–I18(18) + L01–L31(31) + R01–R27(27) + T01–T30(30) = 106 项**（脚本统计见 §E）。
> 状态口径（design D02）：**M**=已实现+测试+证据；**C**=仅矩阵内确认/开放；**N**=未验证/待真机（入口隐藏无占位）。未验证项如实 N，不升不编造。
> 列：ID | 能力摘要（含边界） | 四份规格 Requirement/Scenario | 任务 | 测试/证据 | 状态。

## §1 106 项明细

| ID | 能力摘要（含边界） | 规格 Requirement/Scenario | 任务(tasks.md) | 测试/证据 | 状态 |
|---|---|---|---|---|---|
| I01 | 手动输入 → 单条预览 → 确认后立即可见；取消零写入（边界：`Prepare/ConfirmIntakeUseCase`；本地失败保留预览） | android-bookmark-intake/spec.md | §4 | intake.md | M |
| I02 | 只接受显式 HTTP/HTTPS（边界：无 scheme、纯文本和危险 scheme 拒绝；`LinkNormalizer`） | android-bookmark-intake/spec.md | §4 | intake.md | M |
| I03 | 查重和保存共用规范化 URL（边界：fragment/确认跟踪参数移除，内容参数保留） | android-bookmark-intake/spec.md | §4 | intake.md | M |
| I04 | 重复返回文件夹路径或回收站位置（边界：总数不增；确认时再次查 Room） | android-bookmark-intake/spec.md | §4 | intake.md | M |
| I05 | 批量逐条预览、识别数、移除和完整 URL 查看（边界：LazyColumn；草稿私有文件；移除项不落库） | android-bookmark-intake/spec.md | §4 | intake.md | M |
| I06 | 新增/已存在/无效/失败分项报告和单项重试（边界：独立事务与 operationId；成功项不回滚） | android-bookmark-intake/spec.md | §4 | intake.md | M |
| I07 | 系统文本/链接分享进入单条或批量预览（边界：确认前零写入，取消无收藏） | android-bookmark-intake/spec.md | §4 | intake.md + system-compatibility.md | M |
| I08 | 用户点击粘贴才读取剪贴板并展示识别结果（边界：无链接/读取失败零写入；无后台读取） | android-bookmark-intake/spec.md | §4 | intake.md + system-compatibility.md | M |
| I09 | 外部 HTTP 链接交付复用统一确认流程（边界：不因来源绕过校验；`IntakeSource.EXTERNAL`） | android-bookmark-intake/spec.md | §4 | intake.md + system-compatibility.md | M |
| I10 | 支持窗口中外部拖入复用收笺和去重（边界：非链接零写入；应用内整理手势优先） | android-bookmark-intake/spec.md | §4 | intake.md + system-compatibility.md | C |
| I11 | 空输入、未识别链接各有独立空态和下一步（边界：确认禁用，不创建空 Bookmark） | android-bookmark-intake/spec.md | §4 | intake.md | M |
| I12 | 飞行模式本地保存、待抓取/待同步真实可见（边界：不等待远端；重启仍在） | android-bookmark-intake/spec.md | §4 | intake.md | M |
| I13 | 元数据/正文/可选增强失败仍保存并给回退标题（边界：提交后抓取；版本守卫回写；可打开原文） | android-bookmark-intake/spec.md | §4 | intake.md | M |
| I14 | 本地保存失败明确未收藏、输入可恢复（边界：重试同 operationId，至多一条） | android-bookmark-intake/spec.md | §4 | intake.md | M |
| I15 | 长链接/长文本完整校验与保存（边界：仅显示省略；完整值可核验，无显示截断落库） | android-bookmark-intake/spec.md | §4 | intake.md | M |
| I16 | 已有目标确认前消失后重新判定（边界：不打开已删详情；可按当前事实新增） | android-bookmark-intake/spec.md | §4 | intake.md | M |
| I17 | 1000 项预览可滚动、可操作、进度真实（边界：预览 ≤2s；新增+已存在+无效+失败=1000） | android-bookmark-intake/spec.md | §4 | performance.md §10.1 | M |
| I18 | 未验证收笺形式无入口（边界：能力注册表只返回真实动作） | android-bookmark-intake/spec.md | §4 | release.md §14 + integration.md + verifyReleaseFeatureGating | M |
| L01 | LibraryScreen 显示本地真实 Bookmark 和计数（边界：Room/Paging；提交后刷新，无占位数据） | android-library-management/spec.md | §5–§7 | library.md | M |
| L02 | 初始空库/智能视图空/筛选空/搜索空分别引导（边界：`ContentState` 不混淆空态） | android-library-management/spec.md | §5–§7 | library.md | M |
| L03 | 读取失败显示错误和重试，保留条件及滚动上下文（边界：READ_ERROR 不映射为空库） | android-library-management/spec.md | §5–§7 | library.md | M |
| L04 | 离线浏览、搜索、编辑、移动、标签和删除完整可用（边界：同步状态独立；重启保持） | android-library-management/spec.md | §5–§7 | library.md | M |
| L05 | 全部/未读/星标/归档/回收站及真实计数（边界：互斥状态由 SmartView 清除；操作后收敛） | android-library-management/spec.md | §5–§7 | library.md | M |
| L06 | 文件夹+标签+关键词+智能视图交集及条件 chips（边界：`LibraryQuery`；逐项/全部清除） | android-library-management/spec.md | §5–§7 | library.md | M |
| L07 | 最新/最早/标题/域名作用于完整筛选并回第一页（边界：四种全序含 ID 决胜；新 Paging generation） | android-library-management/spec.md | §5–§7 | library.md | M |
| L08 | 中文无声调拼音、拉丁忽略大小写、空标题回退、`#` 组（边界：预计算 titleSortKey/titleInitial） | android-library-management/spec.md | §5–§7 | library.md | M |
| L09 | 排序偏好在重启/重建/筛选变化后保持（边界：仅 SettingsRepository，本机不同步） | android-library-management/spec.md | §5–§7 | library.md | M |
| L10 | 标题/摘要/域名/备注/正文大小写不敏感子串搜索（边界：元数据 OR BodyIndex；无语义搜索前置） | android-library-management/spec.md | §5–§7 | library.md | M |
| L11 | 正文命中标记和上下文片段（边界：片段失败回退原摘要，结果与游标不变） | android-library-management/spec.md | §5–§7 | library.md | M |
| L12 | 索引前台回填不阻塞首屏和元数据搜索（边界：未覆盖正文暂不命中；完成后 Room 刷新） | android-library-management/spec.md | §5–§7 | library.md | M |
| L13 | 连续分页和分组跳转无重复/遗漏（边界：keyset 游标、失效重载、结果更新提示） | android-library-management/spec.md | §5–§7 | library.md | M |
| L14 | 多选移动/已读/星标/归档/删除及一次一致刷新（边界：`BatchWriteCoordinator`；选择只存 ID） | android-library-management/spec.md | §5–§7 | library.md | M |
| L15 | 批量成功/跳过/失败真实分项，消失项跳过（边界：SAVEPOINT 回滚单项；失败不冒成功） | android-library-management/spec.md | §5–§7 | library.md | M |
| L16 | 文件夹树层级、展开、含后代计数；过滤只看直属（边界：递归计数与直属查询分开） | android-library-management/spec.md | §5–§7 | library.md | M |
| L17 | 新建/改名/移动保持同父唯一且禁止循环（边界：同事务校验，非法操作零关系变化） | android-library-management/spec.md | §5–§7 | library.md | M |
| L18 | 文件夹子树和成员一起回收；单条/整组恢复（边界：deletionGroup；祖先链、冲突显式处理） | android-library-management/spec.md | §5–§7 | library.md | M |
| L19 | 标签新建/改名/合并/删除实时更新关联和计数（边界：合并不删 Bookmark；复合关联去重） | android-library-management/spec.md | §5–§7 | library.md | M |
| L20 | 当前筛选随源标签合并迁移，无关标签不改筛选（边界：`LibraryQueryReducer` 同事务后收敛） | android-library-management/spec.md | §5–§7 | library.md | M |
| L21 | 详情编辑标题/备注/文件夹/标签一次一致提交（边界：校验/写失败保留输入；标题重排） | android-library-management/spec.md | §5–§7 | library.md | M |
| L22 | 显式已读/未读，未读视图和行状态立即更新（边界：离线在本地提交，不等远端） | android-library-management/spec.md | §5–§7 | library.md | M |
| L23 | 星标/归档驱动当前视图，默认流排除归档（边界：详情显示新状态；归档视图可查） | android-library-management/spec.md | §5–§7 | library.md | M |
| L24 | 回收站 30 天恢复文件夹/标签/星标/归档/已读（边界：到期前不物理删除；关系仍有效才恢复） | android-library-management/spec.md | §5–§7 | library.md | M |
| L25 | 彻底删除/清空回收站明确不可恢复和数量（边界：取消零变化；确认走墓碑/PurgeJournal） | android-library-management/spec.md | §5–§7 | library.md | M |
| L26 | 列表/详情/选择在对象删除或不可用后一致腾空（边界：软删关普通入口；墓碑取消正文媒体） | android-library-management/spec.md | §5–§7 | library.md | M |
| L27 | 旧列表/搜索/详情响应不得覆盖新条件/对象（边界：generation + flatMapLatest + id 守卫） | android-library-management/spec.md | §5–§7 | library.md | M |
| L28 | 长标题/备注/名称列表安全省略，详情完整可读（边界：搜索/排序/保存使用完整原值） | android-library-management/spec.md | §5–§7 | library.md | M |
| L29 | 返回先关菜单/选择器/批量态，再详情和页面历史（边界：保留已提交结果与列表上下文） | android-library-management/spec.md | §5–§7 | library.md + system-compatibility.md | M |
| L30 | 1000 条筛选/排序/搜索首屏 ≤1s；滚动冻结 ≤500ms（边界：预计算排序键、索引、keyset Paging） | android-library-management/spec.md | §5–§7 | performance.md §10.2/§10.4 | N（滚动冻结待真机/首屏达标） |
| L31 | 未验证整理动作不出现在菜单（边界：动作注册表与能力矩阵一致） | android-library-management/spec.md | §5–§7 | release.md §14 + integration.md + verifyReleaseFeatureGating | M |
| R01 | Reader 按快照顺序显示已支持文字/列表/引用/链接/图片/视频（边界：sealed ArticleBlock；未知块安全降级不重排） | android-reader/spec.md | §7–§8 | reader.md | M |
| R02 | 无快照显示真实空态及当前可用获取/原文动作（边界：不渲染假正文；无可用动作时不显示按钮） | android-reader/spec.md | §7–§8 | reader.md | M |
| R03 | 损坏/截断/不支持版本与无正文明确区分（边界：完整校验失败不冒充全文；Bookmark 保留） | android-reader/spec.md | §7–§8 | reader.md | M |
| R04 | 离线显示本地正文和已缓存媒体（边界：未缓存媒体离线占位，不自动外跳或清位置） | android-reader/spec.md | §7–§8 | reader.md | M |
| R05 | 当前对象删除后停止正文媒体并安全退出（边界：generation 取消旧内容，无残留操作入口） | android-reader/spec.md | §7–§8 | reader.md | M |
| R06 | 长文所有块可达，媒体到达不重置位置（边界：LazyColumn 稳定 key；不固定截断） | android-reader/spec.md | §7–§8 | reader.md | M |
| R07 | 字体/行距/主题立即生效并重启保持（边界：只改本机显示偏好，不改快照或 URL） | android-reader/spec.md | §7–§8 | reader.md | M |
| R08 | 每篇位置独立在本机恢复（边界：snapshotHash+blockKey+offset；防抖保存） | android-reader/spec.md | §7–§8 | reader.md | M |
| R09 | 正文更新后位置失效回最近文字块或起点并提示（边界：blockKey→ordinal→start 回落链） | android-reader/spec.md | §7–§8 | reader.md | M |
| R10 | 阅读位置不上传、下载、合并、导出或被远端覆盖（边界：DTO 白名单和 outbox 断言） | android-reader/spec.md | §7–§8 | reader.md | M |
| R11 | 阅读器不自行开启快照同步，本地已有快照优先（边界：默认关时无远端快照请求） | android-reader/spec.md | §7–§8 | reader.md | M |
| R12 | 图片仅真实进入视口后下载，缓存命中不重复请求（边界：VisibilityTracker；无全篇 preload） | android-reader/spec.md | §7–§8 | reader.md | M |
| R13 | 已缓存图片离线可用，加载不改变文字锚点（边界：Coil 磁盘缓存；稳定 key/占位） | android-reader/spec.md | §7–§8 | reader.md | M |
| R14 | 下载/解码失败有稳定占位和单图重试（边界：不整页空白、不无限请求、文字可读） | android-reader/spec.md | §7–§8 | reader.md | M |
| R15 | “阅读时加载图片”默认开；关闭零下载且禁查看器（边界：设置重启保持；隐藏占位不可点击） | android-reader/spec.md | §7–§8 | reader.md | M |
| R16 | 本篇图片全屏查看、缩放、长图滚动、切换和原位返回（边界：单图无假切换；对象消失立即关闭） | android-reader/spec.md | §7–§8 | reader.md | M |
| R17 | 媒体地址/替代文本/封面/标题/时长/简介不进文字语义（边界：字符数/摘要/复制/索引只取文字块） | android-reader/spec.md | §7–§8 | reader.md | M |
| R18 | 视频卡显示已知信息，缺封面/简介安全省略（边界：无有效地址不显示播放动作） | android-reader/spec.md | §7–§8 | reader.md | M |
| R19 | 视频只使用已验证内嵌或系统播放页（边界：未验证内嵌回落有效网页，不显示假播放器） | android-reader/spec.md | §7–§8 | reader.md + system-compatibility.md | M |
| R20 | 视频拉起/播放失败保留正文位置并提供网页回落（边界：离线不伪装播放中；外部应用不存在可提示） | android-reader/spec.md | §7–§8 | reader.md + system-compatibility.md | M |
| R21 | 关闭、离开或退后台停止音频和加载，无双重声音（边界：MediaSessionController 单实例；明确动作再播） | android-reader/spec.md | §7–§8 | reader.md + system-compatibility.md | M |
| R22 | 正文链接临时阅读/系统网页，不自动收藏，返回原位（边界：可另行明确收笺；本地总数不自动变化） | android-reader/spec.md | §7–§8 | reader.md + system-compatibility.md | M |
| R23 | 链接失败保留正文；非 HTTP scheme 明确确认（边界：取消不交付、不收藏、不反复跳转） | android-reader/spec.md | §7–§8 | reader.md + system-compatibility.md | M |
| R24 | 打开原文使用保存的完整链接并有系统网页回落（边界：失败保留 Bookmark 与阅读上下文） | android-reader/spec.md | §7–§8 | reader.md + system-compatibility.md | M |
| R25 | 正文/占位/视频/设置读屏、焦点和大字体可操作（边界：链接/选择/播放不遮挡，动作按内容顺序） | android-reader/spec.md | §7–§8 | reader.md | M |
| R26 | 1000 文字块及混合媒体首屏 ≤1s，冻结 ≤500ms（边界：只加载可见图片，懒渲染全部块） | android-reader/spec.md | §7–§8 | performance.md §11 | N（滚动冻结待真机/首屏达标） |
| R27 | 未验证提取、播放、查看器和格式无可用入口（边界：仅真实说明和已验证降级） | android-reader/spec.md | §7–§8 | release.md §14 + integration.md + verifyReleaseFeatureGating | M |
| T01 | SAF/打开方式/文件分享直达 HTML/JSON 导入预览（边界：内容嗅探；确认前零写入；不误入收笺） | android-data-transfer/spec.md | §9–§11 | transfer.md + system-compatibility.md | M |
| T02 | HTML 恢复多级文件夹、最深归属和创建时间；语义标记默认只忽略属性（边界：同父同名合并；普通树和成员保留；不写类别、路径标签或回写属性） | android-data-transfer/spec.md | §9–§11 | transfer.md | M |
| T03 | JSON 校验版本、必需字段和实体关系，悬空 folderId 可定位（边界：未来版本/整体无效零写入；未知引用进入预览问题且不保留坏外键） | android-data-transfer/spec.md | §9–§11 | transfer.md | M |
| T04 | 空文件、无书签 HTML、无实体 JSON 独立空态（边界：不创建空文件夹/Bookmark，不报成功） | android-data-transfer/spec.md | §9–§11 | transfer.md | M |
| T05 | 导入前执行已声明大小和条目上限（边界：超限零写入；近上限不静默截断） | android-data-transfer/spec.md | §9–§11 | transfer.md | M |
| T06 | 默认重复导入幂等，复用位置且无额外同步变更（边界：URL/nameKey 查重；含标记文件重复导入也无类别写入、rev/outbox 变化） | android-data-transfer/spec.md | §9–§11 | transfer.md | M |
| T07 | 合并预览明确字段和数量，只改授权范围（边界：ImportMergePolicy；未选字段不变；合并目标悬空时不移动） | android-data-transfer/spec.md | §9–§11 | transfer.md | M |
| T08 | 新增/合并/已存在/跳过/失败分项，失败可定位重试（边界：悬空新项/合并跳过，已有默认项不改；不创建占位 Folder 或默认落根） | android-data-transfer/spec.md | §9–§11 | transfer.md | M |
| T09 | HTML/JSON/诊断导入导出离线可用（边界：不依赖账号、网络或同步成功） | android-data-transfer/spec.md | §9–§11 | transfer.md | M |
| T10 | 导出预览明确格式、Bookmark/Folder/Tag、回收站和根级回退数量（边界：确认时重新核对范围；悬空 Bookmark 计入总数且不静默丢弃） | android-data-transfer/spec.md | §9–§11 | transfer.md | M |
| T11 | HTML 重建树、根级/悬空回退条目和创建时间，文件名含日期（边界：正确转义；无占位 H3；不含标签、本机偏好或默认不支持的标记属性） | android-data-transfer/spec.md | §9–§11 | transfer.md | M |
| T12 | JSON 还原可解析元数据、树、标签和已读/星标/归档（边界：悬空 folderId 输出 null 根级；不含坏引用、凭据、诊断、位置和设置） | android-data-transfer/spec.md | §9–§11 | transfer.md | M |
| T13 | 空范围默认禁用生成；显式零条文件有明确空结构（边界：不创建伪装成功的非空文件） | android-data-transfer/spec.md | §9–§11 | transfer.md | M |
| T14 | 仅 SAF 目标完整写入/关闭后报成功（边界：取消/不可写/中断为取消或失败，可重试） | android-data-transfer/spec.md | §9–§11 | transfer.md + system-compatibility.md | M |
| T15 | 长文本、换行、非 ASCII 和标记符号往返保真（边界：预览省略不进文件；统一转义） | android-data-transfer/spec.md | §9–§11 | transfer.md | M |
| T16 | 行/详情/Reader 分享先预览，含链接和标题/摘要（边界：空标题回退链接；当前对象复核） | android-data-transfer/spec.md | §9–§11 | transfer.md + system-compatibility.md | M |
| T17 | 批量分享为一条单空格分隔单行完整链接文本（边界：仅非回收站 Bookmark；文件夹/回收站无动作） | android-data-transfer/spec.md | §9–§11 | transfer.md + system-compatibility.md | M |
| T18 | 分享不可用/失败/取消不显示成功且可重试（边界：本地数据、选择和阅读位置不变） | android-data-transfer/spec.md | §9–§11 | transfer.md + system-compatibility.md | M |
| T19 | 文件交互只访问用户交付 URI（边界：不申请全量存储权限；权限拒绝仍可 SAF） | android-data-transfer/spec.md | §9–§11 | transfer.md + system-compatibility.md | M |
| T20 | 设置仅显示真实项并立即本机持久化（边界：图片与快照开关独立，默认偏好不同步） | android-data-transfer/spec.md | §9–§11 | transfer.md | M |
| T21 | 同步页显示真实连接、最近时间、进行中和四类计数（边界：手动入口调用 SyncEngine，无假进度） | android-data-transfer/spec.md | §9–§11 | transfer.md | M |
| T22 | 离线/认证/限流/服务/本地错误分别呈现恢复动作（边界：不阻塞收藏、阅读和转移） | android-data-transfer/spec.md | §9–§11 | transfer.md | M |
| T23 | 诊断离线查看、用户主动导出、默认不上传（边界：报告白名单；无 URL/正文/凭据/查询） | android-data-transfer/spec.md | §9–§11 | transfer.md | M |
| T24 | 空诊断不可导出；读取/导出失败可重试且保留记录（边界：取消不报成功，不创建空成功报告） | android-data-transfer/spec.md | §9–§11 | transfer.md | M |
| T25 | 清缓存只清可重建临时文件（边界：收藏/快照/位置/设置/outbox 全保留） | android-data-transfer/spec.md | §9–§11 | transfer.md | M |
| T26 | 全量清理明示数量/不可恢复/远端默认不删并断开同步（边界：清凭据、关系、快照、媒体、位置、队列和诊断） | android-data-transfer/spec.md | §9–§11 | transfer.md + system-compatibility.md | M |
| T27 | 清理失败保留“未完成”和可重试范围，应用安全可入（边界：WipeJournal；同步保持断开；残留不冒完成） | android-data-transfer/spec.md | §9–§11 | transfer.md + system-compatibility.md | M |
| T28 | 导入/导出/分享确认前对象变化重新核对范围（边界：expectedVersions；Folder 到达/消失同步更新回退数，不导出已删除 Bookmark） | android-data-transfer/spec.md | §9–§11 | transfer.md | M |
| T29 | 1000 条导入预览 ≤3s，HTML/JSON 导出 ≤5s，关系与回退计数守恒（边界：流式解析/写入，固定基准设备） | android-data-transfer/spec.md | §9–§11 | performance.md §12 | M |
| T30 | 未支持文件、选项、标记保真、分享目标和清理能力无入口（边界：只显示真实动作；未确认的导入落根选项和类别保真保持 N） | android-data-transfer/spec.md | §9–§11 | release.md §14 + integration.md + verifyReleaseFeatureGating | M |

## §2 分段计数（脚本统计）

| 段 | 计数 | 区间 |
|---|---|---|
| I | 18 | I01–I18 |
| L | 31 | L01–L31 |
| R | 27 | R01–R27 |
| T | 30 | T01–T30 |
| **合计** | **106** | — |

> 脚本：`grep -cE '^\| (I|L|R|T)[0-9]{2} \|'` 于 design.md 得 I=18/L=31/R=27/T=30；本文件明细同序 106 行。

## §3 状态汇总

- **M = 103**（已实现+JVM/仪器测试+证据）；**C = 1**（I10 窗口拖放，仅矩阵内确认/窗口矩阵）；**N = 2（行级）**（L30、R26 滚动冻结，软件 GPU 未达标，待真机）。注：此 N2 仅为**行级未达标能力**；另有多项 real-device-only 子行为（真实分享目标/SAF/WebDAV/读屏/视频真实播放/签名产物完整端到端/真实双端同步/位置隔离）属对应 M 项的**真机限制**，单列 §5，**不**计入行级 N2、也不升为 M/C。
- 其余 real-device-only 子行为（真实分享目标/SAF/WebDAV/读屏/视频真实播放/签名产物完整端到端/真实双端同步）作为 M 项的**真机限制**单列 §5，不影响其契约/设备级 M 判定。

## §4 B-00 ~ B-08 阻塞项关闭确认

| 阻塞项 | 决策/关闭证据 | 状态 |
|---|---|---|
| B-00 底座落实（tasks §1.1） | `docs/contracts.md` + `docs/database-migrations.md` + `integration.md`（构建/哈希基线） | 已关闭 |
| B-01 106 项矩阵计数（§1.2） | 本文件 §1/§2：I18/L31/R27/T30=106 无重漏 | 已关闭 |
| B-02 设备/网络矩阵（§1.3） | `performance.md`/`system-compatibility.md`（模拟器基准；真机部分见 §5 待真机） | 已关闭（决策；真机待真机） |
| B-03 字段回写范围（§1.4） | `RemotePayloadWhitelistTest`（批准字段白名单）+ `docs/contracts.md` | 已关闭 |
| B-04 URL/排序/nameKey fixtures（§1.5） | `IntakeDataset`/`TransferDataset` + 单测（IntakeDatasetTest/TransferDatasetTest 等） | 已关闭 |
| B-05 snapshot schema/媒体（§1.6） | `SnapshotDocument`（`CURRENT_SCHEMA_VERSION=1`，SnapshotDocument.kt:33）+ `reader.md` + `ReaderDataset`/`ReaderDatasetTest` fixtures | 已关闭 |
| B-06 HTML/JSON 变体/上限（§1.7） | `HtmlBookmarkParser`/`JsonBookmarkParser` + `transfer.md` | 已关闭 |
| B-07 长任务/恢复（§1.8） | `FileDraftStore`/`WipeJournalEntity`/`WipeJournalEntry` + 清理/迁移用例 | 已关闭 |
| B-08 依赖许可（§1.9） | `docs/business-dependencies.md`：**B-08 Owner 批准（2026-12-21，三库准入）** + `verifyDependencyLicenses` PASSED（185） | 已关闭 |

> 结论：**B-00~B-08 全部关闭**（决策/证据如上；真机相关子项见 §5）。

## §5 待真机 N 项清单（如实，不伪装）

| 未验证项 | 原因/证据 | 对应 ID |
|---|---|---|
| 滚动冻结 ≤500ms | debug+swiftshader 软件 GPU 未达标（`performance.md §10.4/§11.4`） | **L30、R26** |
| 真实双端同步（双向编辑/删除恢复/冲突 LWW/快照 opt-in/B-03 字段/位置隔离） | emulator 出网 OFFLINE，无法连真实坚果云（`sync-acceptance.md`） | 同步组（B-03/§13.2）；不属 I/L/R/T 单行 |
| 签名产物完整端到端 UI（阅读/整理/迁移导出预览/诊断/清理） | emulator UI 自动化未到达（`release-smoke.md §8`） | T29(导出)/M 项真机限制 |
| 真实 chooser 分享目标 / 真实 SAF 选择器 / 真实 WebDAV 远端 / 真人读屏(TalkBack) | 需真机真实目标/服务（system-compatibility.md/release-smoke.md） | T16/T17/T18/T14、R25 等真机限制 |
| 视频真实播放/真实音频（R19/R20/R21 真实端） | 控制器/JVM 级已 M，真实音频待真机 | R19/R20/R21 真机限制 |

> 上述 N/真机项均**如实标注**，不因契约/JVM 测试而升为 M/C。

## §6 N 项入口隐藏无占位（§12.6）

- 四组功能门控：`FeatureDependencies.production(releasedGroups=…)` 对未释放组依赖置 null → 入口隐藏、无占位、无假入口；`ReleaseFeatureGatingTest` 覆盖过滤。
- 静态门禁：`verifyReleaseFeatureGating` **PASSED**（release=[INTAKE,LIBRARY,READER,TRANSFER]，debug superset，无 destructive fallback/占位 token）；`verifyReleaseNoDebugArtifacts` PASS（无 fake）。
- I18/L31/R27/T30（全组入口审查）：无未验证形式/动作/文件/分享/清理能力入口；未确认增强保持 N 且无入口。

## §7 自检（真实结果）

- **OpenSpec strict**：`openspec validate android-collection-reader --strict` → `Change 'android-collection-reader' is valid`（exit 0）。
- **分段计数**：I18 / L31 / R27 / T30 = **106**（§2）。
- **全量 Markdown 内链**：§8 索引链接均指向实存文件（link-check 结果见提交说明；无断链）。
- **禁用词 grep**：本文件 CLEAN（平台中立，无任何非 Android 平台术语；按仓库 check-forbidden-terms 口径核验）。

## §8 规格与证据索引（内链）

四份规格：
- [收笺 spec](../../../openspec/changes/android-collection-reader/specs/android-bookmark-intake/spec.md)
- [整理 spec](../../../openspec/changes/android-collection-reader/specs/android-library-management/spec.md)
- [阅读 spec](../../../openspec/changes/android-collection-reader/specs/android-reader/spec.md)
- [转移 spec](../../../openspec/changes/android-collection-reader/specs/android-data-transfer/spec.md)

验证文档： [intake.md](intake.md) · [library.md](library.md) · [reader.md](reader.md) · [transfer.md](transfer.md) · [performance.md](performance.md) · [system-compatibility.md](system-compatibility.md) · [release-smoke.md](release-smoke.md) · [sync-acceptance.md](sync-acceptance.md) · [integration.md](integration.md)
