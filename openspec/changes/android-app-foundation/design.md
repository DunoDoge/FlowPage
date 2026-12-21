# Design

## Context

本变更从空目录建立独立 Android 工程。需求动机见 `proposal.md - Why`；行为规范以三份能力规格为准，本文只规定实现方式、接口契约和验收门槛。

当前约束：

- 本地已提交数据必须先于远端响应成为界面事实；无网络、无账号也必须进入可用主界面。
- 首个远端服务仅验证坚果云 WebDAV；其他服务不得因使用同一协议而被标记为已支持。
- 自动同步只能由应用进入前台触发；离线变更、冲突、墓碑和未确认操作必须持久化。
- 正文快照同步默认关闭且本地已有快照优先；阅读位置、凭据和诊断不进入同步内容。
- 本变更交付可验证的最小竖切，完整收藏与阅读业务由后续变更扩展。
- 最低系统版本、SDK 级别、应用标识、签名责任和部分同步契约尚未确认，集中列入“实施前阻塞项”，本文不填假定值。

## Goals / Non-Goals

**Goals:**

- 用单一生产 `app` 模块形成清晰、可测试、可供两人并行开发的包边界。
- 建立 Kotlin + MVVM/UDF + Compose 的应用外壳，统一导航、返回、生命周期、分享、权限和无障碍行为。
- 建立 Room、DataStore、私有文件快照分工明确的本地事实源及统一事务写入入口。
- 建立可幂等续传的 WebDAV 对账管线，严格约束条件写、LWW、墓碑、outbox、重试和限流。
- 用类型化接口、版本化记录、错误模型、共享 golden fixtures 和分层测试降低联调风险。
- 给出可执行的构建、发布、分工、合并、迁移和回滚门槛。

**Non-Goals:**

- 不在底座中实现完整正文抽取、生成式能力或完整业务页面。
- 不引入后台自动同步、定时轮询或后台调度替代品。
- 不承诺字段级合并、端到端内容加密或未实测服务商兼容性。
- 不在契约确认前固定依赖版本、远程字段线格式或签名参数。
- 不用多进程服务、复杂事件总线或过早模块拆分解决当前规模的问题。

## Decisions

### D01：独立工程，单一生产 `app` 模块，包内分层

**选择**：新建独立 `android/` Gradle 工程，只设一个生产 `app` 模块；先以包边界而不是 Gradle 模块拆分职责：

```text
android/
├── settings.gradle.kts
├── build.gradle.kts
├── gradle/libs.versions.toml
└── app/
    └── src/
        ├── main/java/<applicationId>/
        │   ├── app/                 # Application、Activity、导航、依赖容器
        │   ├── core/model/          # 纯 Kotlin 领域模型与值对象
        │   ├── core/contracts/      # Repository、同步、存储、错误接口
        │   ├── core/ui/             # 语义 tokens 与通用组件
        │   ├── core/database/       # Room 实体、DAO、迁移
        │   ├── core/datastore/      # 类型化本机偏好
        │   ├── core/files/          # 私有快照与临时文件
        │   ├── core/library/        # 本地 Repository 与事务协调
        │   ├── core/network/        # HTTP 与 WebDAV 协议
        │   ├── core/sync/           # 对账、outbox、重试、LWW
        │   ├── core/security/       # 凭据与密钥
        │   ├── core/diagnostics/    # 脱敏日志与本地诊断
        │   └── feature/{collection,sync,settings}/
        ├── test/                    # JVM 单元和契约测试
        └── androidTest/             # 真机/模拟器集成与 UI 测试
```

依赖方向固定为 `app/feature → core/contracts → core/model`，实现包可被组合根依赖，不得反向依赖页面。`<applicationId>` 是占位符，不是已确认包名。

**理由**：一个应用、两名开发者、底座竖切阶段，包分层已能隔离职责，同时避免多模块配置和跨模块 API 维护成本。

**备选与否决**：

- 按 feature/core 立即拆多个 Gradle 模块：否决，增加构建、版本和接口样板，且尚未出现独立复用或按需交付证据。
- 所有代码放在少数大包：否决，容易让页面直接访问 DAO/网络，破坏统一写入和并行所有权。
- 多 Activity 按页面拆分：否决，增加跨页面状态和返回栈协调成本，不构成模块边界。

### D02：Kotlin + MVVM/UDF + 结构化并发

**选择**：全部生产代码使用 Kotlin。页面采用 ViewModel + 单向数据流：UI 发送类型化 intent，ViewModel 调用 Repository，界面只消费不可变 `StateFlow<UiState>`；查询使用 `Flow`/`PagingData`，写操作使用 `suspend`。一次性操作结果使用带消费标识的 effect，不作为可重复执行命令。数据库、文件和网络工作在相应 IO 调度器执行，UI 不直接持有线程或协程作用域。

**理由**：Room、Compose 和生命周期均能直接观察流；不可变状态和显式 intent 能避免旋转、进程恢复后重复提交。

**备选与否决**：

- MVP/MVC 或可变单例状态：否决，状态来源和生命周期责任不清晰。
- 全局事件总线驱动写入：否决，难以追踪来源、保证顺序和恢复执行现场。
- Java 与 Kotlin 混用：否决，当前无存量代码约束，混用增加空安全和接口成本。

### D03：Compose + Material3 基础组件 + 自建语义 tokens

**选择**：使用 Jetpack Compose 和 Material3 基础行为，业务页面不得直接散落硬编码颜色、字号或间距。自建 `AppColorTokens`、`AppTypographyTokens`、`AppSpacingTokens`、`AppShapeTokens`、`AppFeedbackTokens`，通过 `CompositionLocal` 提供 `surface`、`contentPrimary`、`actionPrimary`、`statusSuccess`、`statusWarning`、`statusError` 等语义。组件消费语义而不是具体色值；明暗主题使用同一语义集合。

**理由**：声明式 UI 与 UDF 状态天然匹配；自建语义层保留视觉一致性，Material3 提供基础交互而无须自造所有控件。

**备选与否决**：

- View/XML 与 Compose 混合新建：否决，双套状态、主题和无障碍路径增加维护面。
- 直接使用 Material 默认色角色而不定义应用语义：否决，跨页面成功/警告/错误含义容易漂移。
- 完全自绘基础控件：否决，焦点、触控和读屏成本高且没有收益。

### D04：单 Activity、Navigation Compose、系统返回与状态恢复

**选择**：单 Activity 承载三个一级目的地：收藏、同步、设置。Navigation Compose 保存各目的地返回栈；切换时使用状态保存/恢复，列表位置和筛选由各自 ViewModel、`SavedStateHandle` 与可保存滚动状态承担。系统返回顺序固定为“弹层/详情 → 当前导航历史 → 系统默认退出”；一级根页面不注册吞事件的返回处理器。小体积未提交草稿放入 `SavedStateHandle`，已提交内容只认 Room。每个写命令携带持久化 `operationId`；SavedStateHandle 只负责在进程恢复后带回该标识，Room 中的 `OperationReceipt` 才负责返回首次提交的原结果并防止重复写。该机制不依赖同步是否配置或授权。

**理由**：导航库与系统返回分发一致，进程回收后可恢复任务现场；持久化收据与操作标识共同避免重复执行，而不是假设同步 outbox 永远存在。

**备选与否决**：

- 自建全局返回栈：否决，容易与系统返回、预测返回动画和生命周期脱节。
- 仅在内存保存滚动/草稿或 operationId：否决，进程回收后缺少已提交结果，无法安全重放。
- 以同步 outbox 代替本地操作收据：否决，未配置/未授权同步时根本没有 outbox，且 outbox 的合并与完成清理不等于原结果保留。
- 在根页面统一拦截返回并自定义退出：否决，违反系统退出语义。

### D05：系统分享、按操作权限、无障碍和适配作为组件契约

**选择**：接收分享使用 Android `ACTION_SEND` 的文本/链接入口，先产生内存草稿和确认页，确认后才调用 Repository；取消只丢弃草稿。发出分享使用系统 Sharesheet，只组装用户选择的链接和文字。首版核心流程不声明非必要运行时权限；未来权限经 `PermissionGateway` 将“操作 → 权限 → 拒绝降级”显式建模，禁止启动时集中申请。Compose 组件统一提供名称、角色、选中状态、状态和操作反馈，焦点顺序遵循视觉任务顺序；图标按钮必须有语义文本，主要热区至少 48dp × 48dp，高风险操作保留间距。布局使用可换行、可伸缩约束，不以固定高度截断 200% 字体下的关键操作。

**理由**：系统组件减少权限和兼容分支；把语义与降级放进通用组件，可以在底座阶段验收而不是逐页补漏。

**备选与否决**：

- 自建分享面板或接收后直接保存：否决，前者偏离系统习惯，后者违反确认边界。
- 首次启动一次申请全部权限：否决，违反按操作请求。
- 只用图标颜色表达状态、固定文本高度：否决，读屏和大字体场景不可用。
- 权限拒绝后禁用整个应用或同步：否决，只允许禁用直接受影响能力。

### D06：组合根手工构造注入

**选择**：`AppContainer` 在 Application 组合根构造 Repository、数据库、网络和同步对象，经构造函数及 ViewModel Factory 注入。公开接口保持构造注入，不在业务类中查找全局服务。

**理由**：当前对象图规模可控，手工注入依赖明确、构建简单、测试可直接替换 fake。

**备选与否决**：

- Hilt：暂否决，当前单一模块和少量组合根不足以抵消注解处理器与规则成本；对象图复杂后可再评估，接口无需改变。
- 服务定位器或业务类直接读全局单例：否决，隐藏依赖并增加测试隔离难度。

### D07：Room + KSP + Paging，显式约束和迁移

**选择**：Room 保存收藏、文件夹、标签及关联、同步状态、outbox、冲突、墓碑、阅读位置和快照元数据。DAO 使用编译期 SQL 校验，Room 编译器走 KSP；大列表通过 Paging 与稳定书签 ID 驱动懒加载。唯一性、关联清理和必要的检查约束进入数据库，跨记录业务约束由事务协调器执行。开启 schema 导出；所有已发布版本之间使用显式 `Migration`，禁止 destructive fallback。查询只暴露只读结果，DAO 不暴露给页面。

**理由**：Room 提供编译期 SQL、编译期关系映射和观察者失效刷新，同时仍可利用 SQLite 事务与索引。

**备选与否决**：

- 裸 SQLite/SQLDelight：否决当前引入；前者缺少编译期实体绑定和观察集成，后者增加一套运行时与契约，当前无跨端复用需求。
- kapt：否决，KSP 的注解处理成本更低。
- 内存一次加载全部千条数据：否决，无法形成可扩展列表基线。
- 允许开发期破坏性迁移进入发布版本：否决，会清空用户事实源。

### D08：Preferences DataStore 保存本机偏好，禁止明文偏好和双写

**选择**：显示、排序、阅读偏好和逐设备同步开关使用 Preferences DataStore 的类型化 key，经 `SettingsRepository` 暴露 `Flow` 和事务化更新；不使用明文 `SharedPreferences`。同一值只能在 DataStore 或 Room 中有一个权威副本，禁止异步双写。该边界与“设置以本地数据库为准”的规格字面存在解释冲突，故 B-02 是实施阻塞项：推荐确认 DataStore 是本机偏好的唯一本地事实存储，Room 是实体、关系与同步状态的唯一事实源。若规格坚持所有设置必须入 Room，则改用 Room 设置表，DataStore 仅保留凭据密文等启动级数据，不能静默采用当前推荐方案。

**理由**：DataStore 提供类型化 key、协程流和事务更新，适合小型设备偏好；避免双写可消除跨存储原子性缺口。

**备选与否决**：

- 明文 SharedPreferences：否决，缺少协程/事务语义，也不适合承载秘密。
- Room 与 DataStore 镜像同一偏好：否决，崩溃时无法保证两份一致。
- DataStore 存大型正文或凭据明文：否决，前者超出用途，后者违反秘密保护要求。

### D09：私有文件保存正文快照，数据库只保存元数据

**选择**：快照正文存入应用私有文件目录，Room 保存书签 ID、相对文件名、格式版本、摘要、字节数、状态和错误类别。写入采用同目录临时文件、完整校验、原子重命名，再提交数据库元数据；启动和读取时通过“数据库引用 + 文件存在性 + 摘要”对账。文件已写而数据库未提交的孤儿由清理任务在下次前台启动回收；数据库提交后文件缺失只把快照标为可重新获取，不删除书签。快照、阅读位置和缓存分别管理，清缓存不得删除已保存快照或阅读位置。

**理由**：大二进制/文本不入关系查询，数据库保持轻量；文件与数据库无法组成真正跨资源事务，因此采用可恢复顺序而不是宣称绝对原子。

**备选与否决**：

- 正文作为 Room BLOB/TEXT：否决，增大数据库页和查询备份成本。
- 只存文件不存元数据：否决，无法可靠表达损坏、版本和同步增量状态。
- 先提交数据库再异步写文件并假定成功：否决，会扩大可见引用缺口。

### D10：统一写入门面和事务协调器，本地与远端回写共用约束

**选择**：页面只调用 `LibraryRepository`；同步只调用 `SyncLocalStore`。二者都进入 `LibraryWriteCoordinator`，共享链接去重、文件夹树、标签复用、删除恢复和刷新规则。每次本地用户操作都在一个 Room 事务内完成领域记录、关联、版本戳和 `OperationReceipt`；仅在已配置且已授权同步时才同事务写/合并 outbox。即使不产生 outbox，收据也必须提交。远端回写在另一个明确事务内完成实体、SyncRecord、冲突和 outbox 状态，不生成回声 outbox，也不复用本地用户操作收据。写入来源使用 `LOCAL_USER`、`REMOTE_SYNC`、`RESTORE`、`PURGE` 等封闭枚举决定 outbox 策略。Room 失效通知驱动所有打开页面观察同一提交结果。

**理由**：事务是唯一允许改变本地事实的边界，来源标记解决“远端应用再次上传”的循环。

**备选与否决**：

- 页面直接调用 DAO：否决，会绕过校验、版本和待同步状态。
- 用户写入与同步回写各复制一套约束：否决，入口语义必然漂移。
- 文件、数据库和远端放在同一伪事务中：否决，外部系统不能参与 SQLite 原子提交；本地先提交、远端后确认。

### D11：OkHttp + Android XmlPullParser + kotlinx.serialization

**选择**：

- HTTP 使用 OkHttp，统一连接/读取超时、TLS、拦截器、响应分类和测试替换；认证头只对已验证的 HTTPS origin 注入，不自动跨 origin 跟随重定向。
- WebDAV XML 使用 Android 命名空间感知的 `XmlPullParser`，按 `DAV:` 命名空间和局部名解析 multistatus、status、href、getetag，逐资源保留状态；禁止正则解析 XML。
- JSON 使用 kotlinx.serialization 编译期序列化插件和显式 DTO，禁止以 `Map<String, String>` 或动态字段访问充当契约。
- JVM 协议测试使用 MockWebServer 精确断言方法、条件头、状态与请求数。

**理由**：三者分别覆盖成熟 HTTP、命名空间 XML 和类型安全 JSON，且均可在无真实远端时确定性地测试。

**备选与否决**：

- `HttpURLConnection`：否决，拦截、测试和一致超时处理需要更多自建代码。
- 把 WebDAV XML 当普通字符串或先转 JSON：否决，容易破坏命名空间、多状态与转义。
- `org.json` 手工取值：否决，字段类型和必需性约束分散，向前兼容策略难统一。
- 允许任意重定向并复用认证头：否决，存在秘密泄露和错误上传风险。

### D12：版本化线格式，严格校验核心字段、容忍未知扩展

**选择**：所有远端 JSON 记录都有 `schemaVersion` 和封闭 `recordType`，核心身份、版本和 payload 必需字段执行严格类型、缺失和取值校验。当前主版本内未知 JSON 字段忽略，以便向后添加可选字段；缺失必需字段、错误类型、未知主版本、未知实体类型或未知关键枚举不猜测、不套用，标为 `UNSUPPORTED_SCHEMA`/`REMOTE_PROTOCOL_ERROR` 并保留待处理。未知字段不得在读写往返中承诺原样保留。WebDAV 缺失 ETag、rev 或非法状态同样视为未对账，不能当作一致。共享 golden fixtures 固定正常、未知可选字段、未来版本、损坏 XML/JSON、条件冲突和墓碑样例。

**理由**：“严格核心 + 容忍扩展”兼顾数据安全与增量演进；盲目全拒绝会阻断升级，盲目全接受会污染事实源。

**备选与否决**：

- 任何未知字段都拒绝：否决，可选扩展会破坏旧客户端向前兼容。
- 缺失字段使用静默默认值继续覆盖远端：否决，可能把不完整记录当事实。
- 先实现私有线格式再补 fixtures：否决，两人及多版本联调无法获得稳定契约。

### D13：ProcessLifecycle 前台触发，Connectivity 驱动真实 OFFLINE，单轮协调器而非后台调度

**选择**：使用 ProcessLifecycleOwner 观察应用前后台，并以 `ConnectivityObserver` 监听本机网络能力。启动时先读有效连接与授权，再读网络状态：未配置才是 UNCONFIGURED；已配置但无网络必须直接呈现 OFFLINE，不能先显示 IDLE。IDLE、PARTIAL、AUTH_FAILED、RATE_LIMITED、SERVICE_ERROR 在联网丢失时均迁移到 OFFLINE；SYNCING 丢失网络时停止派发新请求并迁移 OFFLINE，当前请求按有界网络错误路径收尾。OFFLINE 的 pending/outbox 和上一轮计数保持真实可见。

每次 `ON_START` 在“已验证配置、已授权、联网、无当前轮”条件满足时请求一次自动同步；前台网络从不可用恢复且满足同一组条件时，也从 OFFLINE 请求一轮。手动入口复用同一 `SyncCoordinator`，离线点击只保留/呈现 OFFLINE，不进入假 SYNCING。协调器用 single-flight/Mutex 合并重复请求并公开 `StateFlow<SyncUiState>`。后台收到网络恢复回调只更新待同步标记，不得发起自动新请求；回到前台时再执行。进入后台后，自动轮不得再派发新条目；手动轮可由明确生命周期作用域继续，但不得派生后台自动轮。进程重启后由下一次前台或手动操作恢复 outbox，不设置后台定时器。

**理由**：直接对应“进入前台/前台网络恢复一次、后台不发起自动请求”，独立 Connectivity 状态让同步页在请求发生前就能真实呈现离线，single-flight 同时满足重复回调不并发。

**备选与否决**：

- WorkManager、AlarmManager、JobScheduler 或后台 Service 定时同步：否决，均会绕过前台边界。
- 只在请求失败后推断 OFFLINE：否决，已配置但离线的启动/IDLE 无法及时呈现，且会制造无谓请求。
- 后台网络恢复立即同步：否决，违反前台自动触发边界；只记录待同步，等待下一次 ON_START。
- 每个页面各自启动同步或监听网络：否决，容易并发重复和状态不一致，应由 SyncCoordinator 统一。
- 仅靠按钮防抖：否决，无法统一前台、网络恢复、手动和恢复触发。

### D14：ETag/rev 对账、严格条件写、墓碑先于记录删除

**选择**：远端每类实体使用稳定实体 ID 派生的逻辑资源名；WebDAV ETag 只作为 opaque 条件令牌，rev/版本戳在版本化记录中表达。PROPFIND 只先取资源版本元数据；本地 SyncRecord 中 ETag 相同才跳过内容传输，缺失或不一致则进入未对账流程。新增使用 `If-None-Match: *`，更新和删除使用最近确认的 `If-Match`；412 不盲重试，进入冲突对账。彻底删除先在独立墓碑资源中条件写入删除版本，确认后再条件删除实体资源。收到早于或等于已收敛墓碑版本的迟到记录不得复活；普通缓存清理不得接触墓碑。具体资源布局由 fixtures 确认，不在本文虚构固定路径。

**理由**：条件写让服务端拒绝过期前提，墓碑提供独立删除事实，二者共同防止覆盖和复活。

**备选与否决**：

- 无条件 PUT/DELETE：否决，会直接覆盖并发版本。
- 仅按本地 rev 跳过远端检查：否决，无法发现其他写入者。
- 只删记录不保留墓碑：否决，旧设备可让实体复活。
- 把 ETag 当可解析数字或跨服务稳定值：否决，协议只保证 opaque 比较语义。

### D15：整记录 LWW，确定性版本戳，冲突留痕

**选择**：同一实体不拼接字段。建议版本戳为 `VersionStamp(modifiedAt, rev, writerId)`：先比较修改时间，再比较 rev，最后比较稳定的写入者 ID；同实体 ID 不能单独作为版本并列裁决依据。胜者的完整授权元数据 payload 一次替换本地/远端版本，删除墓碑作为完整版本参与同一裁决。每次条件写冲突写入 `SyncConflict`，记录双方 rev、ETag、发生时间、版本戳和胜者，不记录 payload、正文、URL 或凭据。时间精度、rev 类型、writerId 生成与线格式属于 B-05 待确认契约，未确认前不得宣称 fixtures 已冻结。

**理由**：确定性全序保证各端选择同一完整版本；独立冲突记录提供可审计依据而不泄露内容。

**备选与否决**：

- 字段级合并：否决，超出整记录 LWW 规格并增加关系不一致风险。
- 时间相同用本机 ID 或随机选择：否决，各端可能得到不同胜者。
- 静默覆盖或只留日志：否决，规格要求本机可查询冲突。
- 引入混合逻辑时钟作为当前前提：暂否决，会扩展未确认线格式；先用明确版本戳并通过 fixtures 固定，时钟偏差列为风险。

### D16：持久化 outbox、按版本确认、单请求最多三次和持续限流早停

**选择**：本地提交同时写 outbox，条目含稳定 `operationId`、连接、实体、操作类型、目标版本和状态。远端只确认对应目标版本后才标记完成；失败、冲突和未处理项保留。对同一实体的未发送更新可在事务内合并到最新版本，已被本轮快照领取的操作不得被覆盖；确认只作用于匹配的 `operationId + targetVersion`，不能确认后续新编辑。重试不创建新实体 ID 或 operationId。

每轮串行处理请求。429、502、503、504 和网络中断采用递增延迟，总尝试数最多 3；`Retry-After <= 5s` 可覆盖下一延迟，超过 5s 立即停止该尝试并保留待处理。401/403 不自动重试并停止本轮后续写入。429/503 重试耗尽后降低后续请求频率；连续 3 个请求均因此耗尽即结束本轮，剩余项保持待处理。重试计数按请求执行期维护，不把崩溃后的队列永久判死。

**理由**：稳定身份和精确确认覆盖“远端成功、本地确认前崩溃”；串行与早停控制服务商压力并保证本轮有限结束。

**备选与否决**：

- 内存队列或发送后立即移除：否决，重启丢失且会把未确认显示为成功。
- 无限重试、遵守任意长 Retry-After：否决，违反有界要求。
- 并行无界上传提高首同步速度：否决，放大限流、冲突和重复确认复杂度。
- 401/403 也按网络错误重试：否决，增加无效请求并模糊重新认证路径。

### D17：快照同步独立开关、内容摘要增量、本地优先

**选择**：快照同步使用每设备、每连接的独立开关，默认 false。关闭时同步计划器不创建任何远端快照读取、写入、列举或删除动作。开启后以 `connectionId + bookmarkId + contentHash` 判断增量，只上传上次成功后变化的快照；快照失败只影响快照状态，不回滚元数据事务。远端快照仅在本地缺失且远端索引明确存在时按需拉取，本地已有快照绝不因远端内容不同而覆盖。阅读位置表不进入任何远端 DTO、outbox 或快照 payload。

**理由**：把快照与元数据分离可满足默认零快照流量，并避免派生内容反向破坏本地阅读材料。

**备选与否决**：

- 默认开启或远端新者覆盖：否决，违反主动开启和本地优先。
- 快照与元数据同一事务成败：否决，快照故障会误伤已提交元数据。
- 将阅读位置附在快照中：否决，违反永不同步边界。

### D18：Android Keystore 加密凭据，固定事件日志与最小本地诊断

**选择**：使用 Android Keystore 中不可导出的 AES/GCM 密钥加密应用密码；私钥不出 Keystore，密文、IV、keyVersion 和 alias 保存在应用私有存储。密钥失效或解密失败只要求重新认证，不清除本地库或 outbox；凭据密文从备份中排除。认证秘密只在验证/请求所需内存中存在，界面不得回显原秘密。

日志只输出固定事件码和封闭错误类别，禁止拼接 URL、查询、正文、账号、认证头、远端响应体和文件路径。本地 `SyncDiagnostic` 只含结果、耗时、错误类别和请求数，使用有界本地集合，可离线查看，默认无上传通道。SyncConflict 是独立业务审计记录，不能借诊断名义额外记录内容。

**理由**：密钥与密文分离降低静态提取风险；封闭诊断字段从模型层阻止敏感信息落盘。

**备选与否决**：

- 明文数据库/偏好或硬编码密钥加密：否决，不能提供有效秘密保护。
- 默认接入分析或崩溃上传 SDK：否决，与仅本地诊断边界不符。
- 依赖“发布时再看日志”人工脱敏：否决，必须通过类型和自动化测试双重约束。

### D19：封闭结果与错误模型，不把传输异常直接暴露给页面

**选择**：Repository 和同步接口返回 `AppResult<T>`/专用 sealed outcome；预期业务失败使用 `AppError(code, retryable, operation)`，其中 `operation` 和 `code` 是枚举，原始异常仅留在受控内部边界且不得直接记录其 message。重复收藏是成功的 `Existing` 结果并返回已有位置，不作为通用异常。同步结果分别统计成功、待处理、冲突和失败；页面状态区分未配置、离线、同步中、认证失败、被限流、服务异常和部分完成。内容页采用“内容 + 非阻塞离线/刷新/错误状态”，初始空库与筛选无结果是不同 sealed 状态。

**理由**：类型化结果让调用方必须处理分支，也避免把服务响应文本或技术堆栈当用户提示。

**备选与否决**：

- 所有错误都抛异常或用字符串 code：否决，容易漏处理且难以稳定映射文案。
- 任一失败就显示整页错误：否决，会遮蔽仍可用本地内容。
- 重复链接静默成功并新增：否决，违反唯一性和位置反馈。

### D20：debug/release 分流、签名门禁、依赖与许可治理

**选择**：debug 使用可替换 fake/受控服务配置、详细固定事件日志且不做代码压缩；release 禁用调试日志与调试服务配置，启用 R8/资源压缩，并对签名后的产物执行完整冒烟。release 的 applicationId、versionCode/versionName、签名配置不填假定值；缺少正式签名参数时发布门禁必须失败，不能回退为 debug 签名。签名材料通过本地受保护 Gradle 属性或 CI secret 注入，仓库只保留无秘密示例。

依赖通过 version catalog 集中管理，Compose 使用 BOM 对齐，启用依赖锁定和 Gradle 校验元数据；具体 AGP、Kotlin、AndroidX、OkHttp 等版本在 SDK/JDK 阻塞项确认后由兼容性探针锁定，不在本文编造。许可报告选用 Gradle License Report Plugin 生成 release 依赖清单，再按确认的许可 allowlist 自动检查；发现未知或不允许许可即阻断发布。

**理由**：可复现依赖、明确签名责任和 release 实测比“debug 可运行”更能保证演示与交付。

**备选与否决**：

- 提交 keystore、密码或使用 debug 证书发布：否决，存在秘密泄露和升级所有权风险。
- release 暂不 lint/不运行测试：否决，无法覆盖压缩、签名和Manifest差异。
- 每次构建自动采用最新依赖：否决，构建不可复现。
- 仅人工浏览依赖名称而不生成许可清单：否决，传递依赖容易遗漏。

### D21：JVM、设备集成、UI、受控服务与真机组成分层测试

**选择**：纯 Kotlin 逻辑在 `test` 使用 JUnit4、kotlinx-coroutines-test 和 Turbine；HTTP 使用 MockWebServer；Room、迁移、文件和权限行为在 `androidTest` 使用真实 Android 环境，不用 Robolectric 代替 SQLite/Keystore 最终验收。Compose UI Test 验证语义和状态，UI Automator 验证系统分享、返回和权限。WebDAV 分三层： fixtures/MockWebServer 契约、受控 WebDAV 服务的千条端到端、坚果云测试账号的最终兼容验收。共享 golden fixtures 同时驱动序列化与同步测试。

**理由**：每层只承担其擅长验证的边界，既保持快速反馈，又不把 mock 结果误当真实服务兼容性。

**备选与否决**：

- 全部依赖真机手测：否决，回归慢且无法稳定制造冲突、限流和中断。
- 全部使用 mock：否决，无法证明 SQLite、系统返回和真实 WebDAV 行为。
- 以 Robolectric 作为唯一数据库/密钥测试：否决，不能替代真实设备实现差异。

### D22：千条性能采用可追踪设备验收，不新增生产模块

**选择**：固定 1000 条书签及文件夹/标签关联数据集。冷启动由外部 `adb`/Perfetto 验收脚本执行“结束进程 → 冷启动 → 首个本地内容可交互 trace 点”，同时记录启动指标；滚动通过设备 UI 驱动与 Perfetto/FrameMetrics 检查 10 秒窗口。查询、保存到可见、同步请求数通过插桩和本地诊断交叉核验。使用 release-like 签名构建、关闭调试日志，在确认的基准设备上测量；每次验收运行均须满足规格阈值，不以平均值掩盖超标运行。生产代码仍保持单 `app` 模块。

**理由**：外部冷启动测量不会受同进程插桩预热影响，trace 点把“显示启动页”与“本地内容可操作”区分开。

**备选与否决**：

- 只用 JVM 耗时或开发者主观感受：否决，无法覆盖真实渲染和 IO。
- 为 Macrobenchmark 立即新增测试 Gradle 模块：当前否决，优先保持最小工程；若后续确认其测量收益高于模块成本，可仅增加测试模块而不改变生产包边界。
- 只报平均值或最快一次：否决，会掩盖规格不允许的超时和冻结。

### D23：共享接口先行、A 主实现 / B 质量验收、交叉评审和每日集成

**选择**：`core/contracts`、`core/model`、错误模型与 golden fixtures 为共享契约；成员A 为主实现工程师，承担全部生产代码（应用外壳、UI、构建、本地持久化、同步、安全）；成员B 为质量与验收工程师，承担全部测试代码、代码评审、设备/性能/安全验收与证据文档。契约变更必须先于依赖它的功能合入，由成员A 起草、成员B 评审。成员A 在 Android 集成分支下切短生命周期功能分支，每日合入并运行门禁；共享文件冲突由成员A 实现、成员B 评审合并，数据库/fixture/构建文件由成员A 串行修改、成员B 评审。

**理由**：明确文件与接口所有权减少机械冲突，fake 让成员A 与成员B 在实现未就绪时仍可并行，合同测试解决语义冲突。

**备选与否决**：

- 两人自由修改所有文件、月底一次性合并：否决，会把接口和构建冲突集中到联调末期。
- 先各自实现再倒推接口：否决，容易形成重复模型与不兼容假设。
- 由作者自行合并契约 PR：否决，缺少消费方和实现方交叉检查。

### D24：`OperationReceipt` 独立于 outbox，为所有本地写提供跨进程幂等原结果

**选择**：新增 Room `OperationReceipt`，以 operationId 为主键，包含 operationKind、规范化命令信封的单向 requestFingerprint、结果 schemaVersion/resultKind/resultPayload、completedAt 和 retentionUntil。resultPayload 采用按 operationKind 注册的封闭结果 DTO allowlist，足以重建首次 `AppResult`（包括 Created/Existing 等原结果）；不得保存原始正文、凭据、搜索查询或完整命令文本。requestFingerprint 只用于发现“同 ID 不同命令”，不保存可逆查询内容。

本地写事务先按 operationId 读取/占用唯一键并校验 operationKind+requestFingerprint：已有完成收据时直接反序列化并返回首次结果，不再执行领域写、版本递增或 outbox 合并；无收据时才执行命令，并在同一事务写领域数据、收据及可选 outbox。唯一主键和数据库写串行化覆盖进程重建及多进程竞争，不能在事务外“查无后再写”。事务失败/回滚不留完成收据，用户可从原输入重试；同 ID 不同 fingerprint 返回 `OPERATION_ID_CONFLICT`，不得覆盖旧收据。

进程恢复通过 SavedStateHandle 中的 operationId 找到收据并返回原结果，不依赖 UI 重放动作。收据不参与同步、导出或诊断，清缓存不得删除。retentionUntil 的保留时长由新增 B-11 确认；确认前已完成收据不自动清理。确认后的前台分批清理仍须排除存在未完成 outbox 或进行中新草稿引用的收据；全量清空本机用户数据时删除全部收据。

**理由**：outbox 只表达“待同步意图”，可能因未授权而不存在或因合并/确认而失去原结果；独立收据才能在所有本地写路径保证同 operationId 重放返回原结果。

**备选与否决**：

- 仅靠 outbox 去重：否决，无法覆盖未配置/未授权同步，且不能可靠重建 Created/Existing 等首次结果。
- 仅用 SavedStateHandle、内存缓存或静态单例：否决，进程回收后丢失。
- 永久保存所有完整命令和响应：否决，会扩大正文/查询等敏感数据面；只保存最小指纹和类型化原结果。
- 不校验 requestFingerprint 而直接复用同 ID：否决，调用方错误复用 ID 时会把另一命令的结果错返。

### D25：墓碑时序保持不变，文件夹先于书签下载、上传和冲突收敛，迟到引用不丢 Bookmark

**选择**：核对只读历史契约后，保留“文件夹实体的比对与上传先于书签集合”和“墓碑对账/墓碑上传相对时序不变”。现有 D16 只有重试、节流和熔断，没有实体顺序，本条补齐而不改写其请求预算。

一轮同步采用明确的阶段顺序：

1. 按 D14 先完成墓碑对账与删除保护；墓碑上传及实体记录删除仍遵守原相对时序，不因本条改为另一套删除顺序。
2. 下载先处理 Folder，再处理 Bookmark；Folder 下载冲突先按 LWW 写清胜者，再进入 Bookmark 阶段。Bookmark 引用的 Folder 尚未下载、上传失败或迟到时，仍保存 Bookmark 和原 folderId，普通列表可见并标未解析归属；后续 Folder 到达经 Room 刷新自动归位。
3. 上传先完成 Folder 阶段的全部已处理项，再进入 Bookmark 阶段。单项 Folder 冲突/失败保留其 outbox，但不阻塞其他 Folder；除 401/403、持续限流熔断或生命周期停止等全局终止外，书签阶段仍可执行。其引用允许短暂指向未到远端 Folder，并在后续轮次收敛。
4. 条件写冲突按 Folder 阶段→Bookmark 阶段处理；不得以书签冲突结果反向改写 Folder。每类仍逐实体整记录 LWW、保留 SyncConflict 和精确 outbox，不做字段级拼接。
5. 限流早停时保留未处理项；下一轮仍从 Folder 阶段开始，避免大量 Bookmark 长期让 Folder 饥饿。已确认项不因阶段重排而重复计数。

该取舍优先降低层级引用缺失和 Folder 饥饿，但接受 Bookmark 可能先于迟到 Folder 暂存/上传；因此未知 folderId 不得作为丢弃 Bookmark 的理由。

**备选与否决**：

- Bookmark 先于 Folder：否决，会扩大未解析归属窗口，并违背历史集合上传顺序。
- 任意并发混排 Folder/Bookmark：否决，限流早停后顺序不可复现，Folder 容易饥饿。
- 任一 Folder 失败就阻止全部 Bookmark：否决，单点冲突会造成不必要的书签饥饿；仅全局终止条件可以阻断后续阶段。
- 遇未知 folderId 丢弃 Bookmark 或清空归属：否决，违反迟到引用容错；应保留并等待后续刷新。

### D26：三段式质量门与 CI/Agent 自动化审查

**选择**：建立“本地 pre-push 门禁 → 远端 CI（JVM 单测+lint+静态分析+依赖许可）→ Agent 自动化审查（安全/内置规则/契约漂移/测试造假一级筛查）→ 人工关键路径签字”的多段质量门，作为所有 PR 与每日集成的统一事实源。门禁与 CI 只作用于 `android/` 工程，设备与真机套件保留在本地基准设备执行、不上云；Agent 审查仅作一级筛查，其通过不替代人工签字。门禁命令复用 15.1–15.4 的 `verifyDependencyLicenses`、`verifyReleaseSigning`、`verifyNoSensitiveDiagnostics` 以及 golden fixtures 与 canary grep。

**理由**：两人 + AgentTeam 并行时，多个实现子代理各自的本地门禁易不一致或自证通过；统一自动化门禁提供可追溯的共同真相，Agent 一级审查缓解人工评审瓶颈，同时把设备/真机等重资产留本地以控制成本与 flaky 风险。

**备选与否决**：

- 只靠各 agent 本地自测、无统一门禁：否决，结果不可比且易作弊。
- 把设备/模拟器测试搬上 CI：否决，成本高、慢且易 flaky，保留本地基准设备执行。
- 用 Agent 审查结论直接替代人工签字或发布门禁：否决，审查会误报/漏报，关键路径与发布仍须人签核。
- 为比赛引入完整 CD 自动发版：否决/推迟，收益有限且占用工期，赛后按需再评估。

## Architecture and Interface Contracts

### 2.1 上下文与组件视图

```plantuml
@startuml
actor 用户
[系统分享面板] as Share
[系统权限与返回分发] as System
package "Android app" {
  [App Shell / Compose] as Shell
  [LibraryRepository] as Library
  [SyncEngine] as Sync
  [CredentialStore] as Credentials
}
[Room] as Db
[Preferences DataStore] as Prefs
[私有快照文件] as Files
[坚果云 WebDAV] as Dav

用户 --> Shell : 浏览/编辑/手动同步
Share --> Shell : ACTION_SEND 草稿
Shell --> Share : 用户确认的链接/文字
System --> Shell : 返回/权限结果/生命周期
Shell --> Library : Flow + suspend
Library --> Db : 本地事务
Library --> Files : 快照元数据之外的文件操作
Shell --> Prefs : SettingsRepository
Sync --> Db : 对账提交/状态
Sync --> Dav : 前台 HTTPS / WebDAV
Sync --> Credentials : 仅请求时读取秘密
@enduml
```

```plantuml
@startuml
package "app / feature" {
  [Navigation + Android interaction] as Nav
  [Collection ViewModel] as CollectionVm
  [Sync ViewModel] as SyncVm
  [Settings ViewModel] as SettingsVm
}
package "core" {
  interface LibraryRepository
  interface SettingsRepository
  interface SyncEngine
  interface WebDavClient
  [LibraryWriteCoordinator] as Writer
  [SyncCoordinator] as Coordinator
  [VersionArbiter] as Arbiter
  [SnapshotStore] as Snapshots
  [DiagnosticsRepository] as Diagnostics
}
[Room DAOs] as Daos
[OkHttp WebDavClient] as Http
[KeystoreCredentialStore] as Keystore

Nav --> CollectionVm
Nav --> SyncVm
Nav --> SettingsVm
CollectionVm --> LibraryRepository
SyncVm --> SyncEngine
SettingsVm --> SettingsRepository
LibraryRepository --> Writer
Writer --> Daos
Writer --> Snapshots
SyncEngine --> Coordinator
Coordinator --> Writer
Coordinator --> Arbiter
Coordinator --> WebDavClient
Coordinator --> Diagnostics
WebDavClient ..> Http
Http --> Keystore : 内存凭据
@enduml
```

组合根只允许依赖实现；feature 只依赖接口。同步不在 UI 协程内直接调用 DAO 或 OkHttp。Room 的提交流、DataStore 的偏好流和 SyncEngine 的状态流分别表达事实，任何远端临时对象不得直接成为“已保存”UI 状态。

### 2.2 接口稳定性与调用约束

| 接口 | 消费方 / 实现方 | 稳定性 | 关键后置条件 |
|---|---|---|---|
| `LibraryRepository` | A 消费，B 实现 | 稳定，需双方评审 | 返回成功即本地事务已提交；可观察流收到同一事实 |
| `SettingsRepository` | A 消费，B 实现 | 稳定 | 返回成功即设备偏好已持久化，不做双写 |
| `SyncEngine` | A 消费，B 实现 | 稳定 | 相同轮次 single-flight；结果计数真实且可恢复 |
| `WebDavClient` | 仅 B 的同步层使用 | 内部实验，fixtures 冻结后稳定 | 所有响应映射为类型化传输结果，不泄露秘密 |
| `SyncLocalStore` | B 的 SyncEngine 使用 | 内部稳定 | 每个远端实体变更及同步记录原子提交 |
| `SnapshotStore` | B 实现，阅读扩展消费 | 实验 | 缺失/损坏可降级，不删除书签 |
| `CredentialStore` | 同步设置和认证提供者使用 | 稳定 | UI 不可读取原密码；密钥失败不破坏本地库 |
| `DiagnosticsRepository` | A 查看，B 写入 | 稳定 | 仅四类允许数据，无网络出口 |

接口演进只优先添加新方法和可选结果；修改现有语义必须同时更新调用方、fake、golden fixtures 与测试。禁止以字符串键值包替代参数对象。

### 2.3 核心接口签名

以下签名是任务拆分契约，不是逐行实现。`OperationId` 由调用命令生成并保存；所有 ID、ETag、版本戳均有强类型包装，线格式再序列化为确认后的基本类型。

```kotlin
interface LibraryRepository {
    fun observeBookmarks(query: LibraryQuery): Flow<PagingData<BookmarkSummary>>
    fun observeBookmark(id: BookmarkId): Flow<Bookmark?>
    fun observeFolders(): Flow<List<FolderNode>>
    fun observeTagCounts(): Flow<List<TagCount>>

    suspend fun saveBookmark(
        draft: BookmarkDraft,
        operationId: OperationId
    ): AppResult<SaveBookmarkOutcome>

    suspend fun updateBookmark(
        id: BookmarkId,
        change: BookmarkMetadataChange,
        operationId: OperationId
    ): AppResult<Bookmark>

    suspend fun moveBookmark(
        id: BookmarkId,
        targetFolderId: FolderId?,
        operationId: OperationId
    ): AppResult<Unit>

    suspend fun replaceTags(
        id: BookmarkId,
        tagNames: List<String>,
        operationId: OperationId
    ): AppResult<Unit>

    suspend fun softDeleteBookmark(id: BookmarkId, operationId: OperationId): AppResult<Unit>
    suspend fun restoreBookmark(id: BookmarkId, operationId: OperationId): AppResult<Unit>
    suspend fun purgeBookmark(id: BookmarkId, operationId: OperationId): AppResult<Unit>
    suspend fun createFolder(command: CreateFolderCommand, operationId: OperationId): AppResult<Folder>
    suspend fun renameFolder(command: RenameFolderCommand, operationId: OperationId): AppResult<Folder>
    suspend fun moveFolder(command: MoveFolderCommand, operationId: OperationId): AppResult<Folder>
    suspend fun softDeleteFolder(id: FolderId, operationId: OperationId): AppResult<Unit>
    suspend fun restoreFolder(id: FolderId, operationId: OperationId): AppResult<Unit>
}

sealed interface SaveBookmarkOutcome {
    data class Created(val bookmark: Bookmark) : SaveBookmarkOutcome
    data class Existing(val bookmarkId: BookmarkId, val folderPath: List<Folder>) : SaveBookmarkOutcome
}
```

`updateBookmark` 的字段范围受 B-04 约束。`moveBookmark(null)` 表示根级。远端引用未知文件夹不属于用户输入错误：同步回写保留 `folderId` 并立即可查询，文件夹到达后由观察查询自动归位。因此 Bookmark 的 `folderId` 不设即时硬外键；普通列表不过滤未知归属，恢复归位由 JOIN/查询和 Room 刷新完成。

```kotlin
interface IdempotentOperationRunner {
    suspend fun <T> execute(command: IdempotentCommand<T>): AppResult<T>
}

interface OperationReceiptStore {
    suspend fun findForReplay(
        operationId: OperationId,
        operationKind: OperationKind,
        requestFingerprint: String
    ): AppResult<OperationReceipt?>

    suspend fun pruneCompleted(
        olderThanEpochMillis: Long,
        limit: Int
    ): AppResult<Int>
}
```

`IdempotentCommand` 携带 operationId、kind、规范化命令指纹、结果 schemaVersion 和实际写回调。`IdempotentOperationRunner` 由 LibraryWriteCoordinator 实现，所有本地用户写共用；`OperationReceiptStore` 的完成写入只暴露给写入协调器内部。`findForReplay` 遇到同 ID 不同 kind/fingerprint 返回 `OPERATION_ID_CONFLICT`，已有收据则按其 resultKind 和版本化 resultPayload 重建首次结果。`pruneCompleted` 仍须在事务中排除未完成 outbox 和活跃草稿引用，不能按时间单独硬删。

```kotlin
interface SettingsRepository {
    val settings: Flow<LocalSettings>
    suspend fun updateDisplay(settings: DisplaySettings): AppResult<Unit>
    suspend fun updateSorting(settings: SortSettings): AppResult<Unit>
    suspend fun updateReading(settings: ReadingSettings): AppResult<Unit>
    suspend fun setMetadataSyncAuthorized(connectionId: ConnectionId, enabled: Boolean): AppResult<Unit>
    suspend fun setSnapshotSyncEnabled(connectionId: ConnectionId, enabled: Boolean): AppResult<Unit>
}

interface SnapshotStore {
    suspend fun open(bookmarkId: BookmarkId): AppResult<SnapshotHandle>
    suspend fun write(snapshot: SnapshotWrite): AppResult<ArticleSnapshot>
    suspend fun markUnreadable(bookmarkId: BookmarkId, error: SnapshotError): AppResult<Unit>
    suspend fun remove(bookmarkId: BookmarkId): AppResult<Unit>
    suspend fun reconcileOrphans(): AppResult<Unit>
}

interface SyncEngine {
    val state: StateFlow<SyncUiState>
    suspend fun requestSync(trigger: SyncTrigger): AppResult<SyncRunResult>
    fun observeConflicts(connectionId: ConnectionId): Flow<List<SyncConflict>>
}

interface SyncLocalStore {
    suspend fun loadRoundSnapshot(connectionId: ConnectionId, limit: Int): AppResult<SyncRoundSnapshot>
    suspend fun applyRemote(record: RemoteRecord): AppResult<RemoteApplyOutcome>
    suspend fun acknowledge(ack: RemoteAck): AppResult<Unit>
    suspend fun retainPending(operationId: OperationId, error: AppError): AppResult<Unit>
    suspend fun retainConflict(conflict: SyncConflict): AppResult<Unit>
    suspend fun purgeExpired(nowEpochMillis: Long): AppResult<PurgeOutcome>
}

interface WebDavClient {
    suspend fun verifyConnection(): TransportResult<ConnectionVerification>
    suspend fun list(set: RemoteEntitySet): TransportResult<List<RemoteResourceStat>>
    suspend fun get(resource: RemoteResourceRef): TransportResult<RemoteResourceContent>
    suspend fun create(resource: RemoteResourceRef, body: RemotePayload): TransportResult<RemoteWriteAck>
    suspend fun update(resource: RemoteResourceRef, etag: ETag, body: RemotePayload): TransportResult<RemoteWriteAck>
    suspend fun delete(resource: RemoteResourceRef, etag: ETag): TransportResult<RemoteDeleteAck>
}

interface CredentialStore {
    suspend fun hasUsableCredentials(connectionId: ConnectionId): Boolean
    suspend fun replace(connectionId: ConnectionId, material: CredentialMaterial): AppResult<Unit>
    suspend fun readForAuthentication(connectionId: ConnectionId): AppResult<CredentialMaterial>
    suspend fun clear(connectionId: ConnectionId): AppResult<Unit>
}

interface DiagnosticsRepository {
    suspend fun record(entry: SyncDiagnostic): AppResult<Unit>
    fun observe(): Flow<List<SyncDiagnostic>>
    suspend fun clear(): AppResult<Unit>
}
```

`SyncLocalStore.loadRoundSnapshot` 是有界批次视图，不是把全部正文加载进内存。`RemoteAck` 必须同时携带 operationId 和目标版本，以防旧响应确认新编辑。`CredentialMaterial` 是仅限内存的敏感类型，不出现在实体、日志、诊断、fixture、分享或 UI state 中。

### 2.4 错误与结果模型

```kotlin
sealed interface AppResult<out T> {
    data class Success<T>(val value: T) : AppResult<T>
    data class Failure(val error: AppError) : AppResult<Nothing>
}

data class AppError(
    val code: AppErrorCode,
    val operation: OperationKind,
    val retryable: Boolean
)

data class SyncRunResult(
    val succeeded: Int,
    val pending: Int,
    val conflicts: Int,
    val failed: Int,
    val contentTransferRequests: Int,
    val errors: Map<AppErrorCode, Int>
)
```

`Map<AppErrorCode, Int>` 的 key 是封闭枚举且只用于聚合计数，不承载任意协议字段。主要错误映射如下：

| 来源 | `AppErrorCode` | retryable / 本轮动作 | UI 与数据语义 |
|---|---|---|---|
| 无网络、连接中断、超时 | `OFFLINE` / `NETWORK_INTERRUPTED` / `TIMEOUT` | 按 D16 有界重试 | 本地功能保留，非阻塞提示 |
| 401 | `AUTHENTICATION_FAILED` | false；停止后续远端写 | 重新认证，本地和 outbox 保留 |
| 403 | `PERMISSION_DENIED` | false；停止后续远端写 | 显示权限不足，不显示已连接成功 |
| 412 | `CONDITION_CONFLICT` | 不盲重试；先对账 | 增加冲突计数和 SyncConflict |
| 429 | `RATE_LIMITED` | 最多 3 次；长等待则待处理 | 显示被限流并计入降速/早停 |
| 502/503/504 | `SERVICE_UNAVAILABLE` | 最多 3 次；符合早停条件即停 | 服务异常或部分完成 |
| 其他 4xx/非法 207 | `REMOTE_PROTOCOL_ERROR` | false，保留待处理 | 不上报全部成功，不展示原始响应体 |
| 核心字段缺失/类型错误 | `REMOTE_PROTOCOL_ERROR` | false，隔离该记录 | 不写入事实源，不影响其他记录 |
| 不支持的主版本/实体类型 | `UNSUPPORTED_SCHEMA` | 客户端升级前不可自动应用 | 保留待处理并提示版本不兼容 |
| 同父重名/文件夹成环 | `FOLDER_NAME_CONFLICT` / `FOLDER_CYCLE` | false | 保留原树和全部归属 |
| SQLite 写入失败 | `LOCAL_WRITE_FAILED` | 由调用方显式重试 | 输入保留，原列表不消失 |
| 快照缺失/损坏 | `SNAPSHOT_MISSING` / `SNAPSHOT_CORRUPT` | 用户重新获取 | 元数据、标签、归属继续可见 |
| Keystore 密钥失效 | `CREDENTIAL_UNAVAILABLE` | false | 重新认证，不清本地数据 |
| 生命周期取消 | `CANCELLED` | 下次前台/手动继续 | 不把取消统计为全部成功 |

## 3. Data Model

### 3.1 设计目标与字段确认规则

- 身份与关系能跨重启、跨连接、跨远端写入保持稳定。
- 所有同步记录携带可比较的完整版本；所有删除有独立墓碑。
- 本地偏好、快照和阅读位置不会被误纳入远端元数据。
- 常用查询有索引，关系写入与 outbox 具备同一事务边界。

**确认规则**：规格只确认了下表的语义，不等于确认了 Kotlin 属性名、SQL 列名或 JSON 字段名。标记“规格语义”的字段仍需通过 B-05 固定线格式；标记“设计建议”的字段是为了满足可靠性而新增的实现提案；标记“待确认”的字段不得由实现者自行宣布已冻结。表结构属于内部设计，远端是否包含该字段以“同步边界”列为准。

### 3.2 领域模型与身份

| 模型 | 建议字段 | 身份、版本与约束 | 同步边界 / 确认状态 |
|---|---|---|---|
| `Bookmark` | `id: BookmarkId`；`url: NormalizedUrl`；`title: String`；`folderId: FolderId?`；`rev: Long`；`modifiedAt: Long`；`writerId: WriterId`；`deletedAt: Long?`；`purgeAfter: Long?` | `id` 为随机稳定 opaque ID；`url` 唯一；版本为 `VersionStamp(modifiedAt, rev, writerId)`；至多一个文件夹；软删保留 30 天 | URL、标题、归属、版本、删除属于规格语义；ID 生成、时间/rev 类型、writerId 和完整可同步字段待确认 |
| `Folder` | `id: FolderId`；`parentId: FolderId?`；`name: String`；`nameKey: String`；`rev/modifiedAt/writerId`；`deletedAt/purgeAfter` | 单父树；同父 `nameKey` 唯一；移动前递归拒绝自身/子孙；版本戳同 Bookmark | 树、同父唯一、删除属于规格语义；大小写/空白规范化、回收站重名范围待确认 |
| `Tag` | `id: TagId`；`name: String`；`nameKey: String`；`rev/modifiedAt/writerId` | `nameKey` 全库唯一，同名复用；版本戳同上 | 多对多和去重属于规格语义；名称规范化及远端表达待确认 |
| `BookmarkTag` | `bookmarkId: BookmarkId`；`tagId: TagId` | 复合主键；软删书签保留关联；彻底删除级联清理 | 关系属于规格语义；随 Bookmark payload 还是独立记录由 B-05 确认 |
| `ArticleSnapshot` | `bookmarkId: BookmarkId`；`relativePath: String`；`formatVersion: Int`；`contentHash: String`；`byteCount: Long`；`localUpdatedAt: Long`；`status: SnapshotStatus`；`lastError: AppErrorCode?` | 每书签至多一个当前快照；文件摘要对账；缺失误判不得删 Bookmark | 文件与格式为规格语义；具体文档块、摘要算法、格式版本和远端快照索引待确认 |
| `ReadingPosition` | `bookmarkId: BookmarkId`；`locatorType: LocatorType`；`locatorValue: String`；`updatedAt: Long` | 每书签一个本机位置；无效时回可读起点 | 本机恢复属于规格语义；locator 结构待阅读契约确认；永不进入同步 |
| `LocalSettings` | `display: DisplaySettings`；`sort: SortSettings`；`reading: ReadingSettings`；每连接的 `metadataSyncAuthorized` 与 `snapshotSyncEnabled=false` | Preferences DataStore 类型化 key，单写者；不参与收藏清理 | 持久化、快照默认关属于规格语义；DataStore 事实源边界受 B-02 阻塞 |
| `OperationReceipt` | `operationId: OperationId`；`operationKind: OperationKind`；`requestFingerprint: String`；`resultSchemaVersion: Int`；`resultKind: String`；`resultPayload: String`；`completedAt: Long`；`retentionUntil: Long?` | operationId 主键；与本地领域写同一事务；重放返回首次类型化结果；无同步授权也保存；只存最小结果 allowlist 与单向命令指纹 | 不存正文、凭据、查询或完整命令；不同步、不导出、不进诊断；保留期由 B-11 确认，清缓存不删，全量本机清理删除 |

Bookmark 的 `url` 指规范化后的链接。`LinkNormalizer.normalize(raw): AppResult<NormalizedUrl>` 是唯一入口；重复保存先查唯一索引并返回 `Existing(bookmarkId, folderPath)`。规范化步骤、保留参数和大小写规则必须由 fixtures 固定，不允许实现者自行扩散跟踪参数列表。

Folder 在数据库中使用非空 `parentKey` 承载根级哨兵，并在领域层映射为 `parentId=null`，从而以普通复合唯一索引覆盖根级同级重名，避免 SQL NULL 不参与唯一冲突。`parentKey` 与 `parentId` 映射只在实体映射器中处理；不在远端契约暴露根级哨兵。名称唯一约束覆盖仍保留在回收站的记录，彻底清理后才释放名称；若 B-06 选择其他恢复语义，需配套迁移和 fixtures。

### 3.3 同步模型

| 模型 | 建议字段 | 身份、版本与生命周期 | 禁止内容 / 确认状态 |
|---|---|---|---|
| `SyncConnection` | `id: ConnectionId`；`provider: Provider.JIANGUO_WEBDAV`；`endpoint: String`；`account: String`；`credentialAlias: String`；`verifiedAt: Long?` | ID 随机生成；所有 SyncRecord/outbox 按 connectionId 隔离；配置切换须重新验证和授权 | 不含密码；地址/账号不得进入日志诊断；endpoint 规格语义明确，表示方法为建议 |
| `SyncRecord` | `connectionId`；`entityType`；`entityId`；`lastSyncedVersion: VersionStamp?`；`etag: ETag?`；`lastSyncedAt: Long?`；`state: RecordSyncState`；`lastError: AppErrorCode?` | 以 `(connectionId, entityType, entityId)` 为主键；只有确认后更新 lastSyncedVersion；ETag 缺失则下轮仍未对账 | 不存正文、URL 或凭据；rev/ETag 为规格语义，其余为设计建议 |
| `Outbox` | `operationId: OperationId`；`connectionId`；`entityType`；`entityId`；`kind: UPSERT/DELETE/TOMBSTONE`；`targetVersion`；`baseVersion: VersionStamp?`；`enqueuedAt: Long`；`status: OutboxStatus`；`lastError: AppErrorCode?`；`completedAt: Long?` | operationId 唯一；确认匹配 operationId+targetVersion；PENDING/IN_ROUND/CONFLICT/COMPLETED 等状态封闭；失败不标记完成 | 不含 payload 副本或正文；关系从本地事实表读取；持久化与确认语义为规格要求 |
| `Tombstone` | `entityType`；`entityId`；`version: VersionStamp`；`deletedAt: Long` | 以 `(entityType, entityId)` 全局唯一，独立于具体连接；拒绝不高于墓碑版本的复活；缓存清理不可删；每连接 ETag 由 `entityType=TOMBSTONE` 的 SyncRecord 保存 | 保留期和远端资源布局待确认；墓碑本身为规格语义 |
| `SyncConflict` | `conflictId`；`connectionId`；`entityType/id`；`localRev/remoteRev`；`localEtag/remoteEtag: ETag?`；`localVersion/remoteVersion`；`occurredAt: Long`；`winner: LOCAL/REMOTE/TOMBSTONE`；`resolution: LWW` | 每次条件写冲突追加，不覆盖历史；可按实体查询 | 必须无 payload、正文、URL、查询和凭据；双方 rev/ETag、时间、裁决属于规格语义 |
| `SnapshotSyncRecord` | `connectionId`；`bookmarkId`；`contentHash`；`etag: ETag?`；`lastSyncedAt: Long` | `(connectionId, bookmarkId)` 唯一；hash 不变跳过内容传输 | 不含阅读位置；快照同步默认关且本地优先为规格语义 |
| `SyncDiagnostic` | `result: SyncResultKind`；`durationMillis: Long`；`errorCategory: AppErrorCode?`；`requestCount: Int` | 有界本地集合；只允许离线读取和清除，无上传接口 | 严格只有结果、耗时、错误类别、请求数；技术主键如需存在不得含业务信息 |

`VersionStamp` 建议作为不可变值对象在领域模型使用，其比较顺序固定为 `modifiedAt → rev → writerId`。连接切换不能重放旧 connectionId 的 outbox 到新连接；新连接的首次上传必须再次获得用户授权，具体迁移体验见 B-07。

### 3.4 远端记录信封与严格兼容

```kotlin
data class SyncEnvelope<T>(
    val schemaVersion: Int,
    val recordType: RecordType,
    val entityId: String,
    val rev: Long,
    val modifiedAt: Long,
    val writerId: String,
    val payload: T
)
```

该信封是**待 fixtures 确认的建议形状**，不是已确认线格式。ETag 来自 WebDAV，不要求复制进 JSON。Bookmark payload 只容纳 B-04/B-05 确认的授权元数据；禁止混入 LocalSettings、ReadingPosition、SyncDiagnostic、CredentialMaterial 和本地文件路径。Tombstone 使用独立记录形状，不含被删内容。SnapshotDocument 的块结构不在本底座中虚构，由后续阅读契约和 fixtures 定义。

序列化规则：

1. 当前支持主版本内，未知可选字段忽略；必需字段不可借默认值掩盖缺失。
2. 数值溢出、非法 rev、非法时间、空实体 ID、未知关键枚举均拒绝应用。
3. 未来主版本和未知记录类型保留远端资源及本地待处理状态，不 DELETE、不覆盖、不标记完成。
4. XML `207 Multi-Status` 必须逐 `response` 检查状态；HTTP 200 不自动代表每个子资源成功。
5. `href` 只用于服务端资源定位并进行安全解码/同源校验，不作为实体身份，不进入诊断。
6. 远端返回正文大小设上限并流式读取；超限归类协议错误，防止内存耗尽。

## 4. Implementation Flows

### 4.1 本地写入、恢复和详情腾空

```plantuml
@startuml
start
:接收类型化命令和 operationId;
:校验输入并规范化链接/名称;
:开启 Room 事务并按 operationId 读取唯一收据;
if (OperationReceipt 已存在?) then (是)
  :校验 operationKind + requestFingerprint;
  :一致则返回首次持久化原结果，不一致返回操作 ID 冲突;
  :不写领域数据、不递增版本、不产生新 outbox;
  commit
  stop
else (否)
endif
:检查唯一性、树和关联约束;
:写领域记录及关系;
:递增版本戳;
:同事务写 OperationReceipt 及首次结果;
if (需要同步且已授权?) then (是)
  :同事务写/合并 outbox;
else (否)
  :不产生远端意图，收据仍须提交;
endif
:提交事务;
:Room invalidation 刷新列表/详情/计数;
stop
@enduml
```

- 链接去重、标签复用、书签与标签关联、版本戳、OperationReceipt 和可选 outbox 必须在同一事务；任一失败回滚到操作前。收据存在性读取和唯一键占用不得放在事务外，以防跨进程竞争造成双写。
- 本地幂等验收必须覆盖未配置同步、已配置未授权、已配置离线和进程被杀后重放；相同 operationId+命令指纹返回首次结果且不重复，指纹不同返回 `OPERATION_ID_CONFLICT`。保留期清理、活跃草稿保护和全量本机清理另按 D24/B-11 验证。
- 文件夹移动在同一事务内使用递归查询检查目标是否在自身子树，再执行同父名称唯一检查；失败不写任何成员归属。
- 软删只设置删除与到期字段，保留文件夹/标签关联；恢复在同一事实表上清除删除标记。到期清理由下一次前台任务触发，不依赖后台调度。
- 彻底删除在数据库事务中写墓碑、删普通实体/关联/派生索引并登记 `PurgeJournal`；提交后删除快照文件，全部完成才报告成功。异常或进程中断由启动/下次前台的 journal 补偿，普通搜索只查已提交实体，不会命中残留文件。
- `SnapshotStore` 的写入与 Bookmark 元数据分离；快照失败不会回滚标题、链接或关系。
- 详情页通过 `selectedId.flatMapLatest(observeBookmark)` 观察事实源。空结果仅清空与该 selectedId 对应的详情；切换选中会取消旧查询，旧响应不能重新插入已删书签或清空新选中。

### 4.2 数据库索引、事务和迁移边界

建议索引至少覆盖：Bookmark 的唯一 `url`、`folderId`、`deletedAt/purgeAfter`、`modifiedAt`；Folder 的 `(parentKey, nameKey)` 唯一索引与 `parentKey` 查询索引；Tag 的唯一 `nameKey`；BookmarkTag 的双向关联索引；Outbox 的 `(connectionId, status, enqueuedAt)` 与 `(entityType, entityId)`；SyncRecord/Tombstone 的实体索引；SyncConflict 的 `(connectionId, entityType, entityId, occurredAt)`。最终排序字段和筛选组合由 B-04/B-05 及千条查询探针确认，不能无依据为每列建索引。

`withTransaction` 只允许在写入协调器中使用；网络请求、正文解析、文件哈希和大列表构建禁止占用数据库事务。数据库迁移只操作本地 schema，不在迁移中调用远端。每个迁移需具备旧版本 schema 导出、升级后约束检查和代表性数据保留测试。

### 4.3 连接验证与启用

1. 输入服务地址、账号和应用密码；默认只展示坚果云。
2. 在启用前明确提示“内容未采用 E2EE，服务提供方可能访问远端内容”；HTTPS 和 Keystore 不被描述为内容加密边界。
3. 使用只读 `PROPFIND Depth: 0` 验证地址、认证和权限，不创建收藏资源、不上传任何数据。
4. 将 401、403、地址不可达/TLS/超时、协议错误分别映射；失败草稿不能显示已连接，也不能触发 outbox。
5. 验证成功后才将连接标为可用并加密保存凭据；用户另行授权元数据同步。正文快照开关保持 false，必须单独主动开启。
6. 已保存凭据失效时只改变连接状态，保留本地事实、outbox 和冲突记录。

### 4.4 前台对账状态机

```plantuml
@startuml
[*] --> UNCONFIGURED
[*] --> OFFLINE : 启动时已有有效配置且授权，但无网络
UNCONFIGURED --> IDLE : 验证成功、授权且联网
UNCONFIGURED --> OFFLINE : 配置/授权状态恢复后确认无网络
IDLE --> OFFLINE : 网络丢失
IDLE --> SYNCING : ON_START / 手动且联网
OFFLINE --> SYNCING : 前台网络恢复且已配置授权 / ON_START
OFFLINE --> UNCONFIGURED : 清除连接配置
SYNCING --> OFFLINE : 网络丢失，停止派发新请求
SYNCING --> AUTH_FAILED : 401/403，停止后续写
SYNCING --> RATE_LIMITED : 限流耗尽或长 Retry-After
SYNCING --> SERVICE_ERROR : 服务/协议失败
SYNCING --> PARTIAL : 同时存在成功与待处理/冲突/失败
SYNCING --> IDLE : 全部确认且无待处理
PARTIAL --> OFFLINE : 网络丢失
AUTH_FAILED --> OFFLINE : 网络丢失，保留认证状态原因
RATE_LIMITED --> OFFLINE : 网络丢失
SERVICE_ERROR --> OFFLINE : 网络丢失
AUTH_FAILED --> IDLE : 重新验证成功且联网
RATE_LIMITED --> SYNCING : 下次前台/手动且联网
SERVICE_ERROR --> SYNCING : 下次前台/手动且联网
PARTIAL --> SYNCING : 下次前台/手动且联网
SYNCING --> PARTIAL : 自动轮进入后台，安全边界停止且仍有待处理
SYNCING --> IDLE : 自动轮进入后台且全部已确认
@enduml
```

状态归一化必须先读取连接/授权，再读取 Connectivity；不能从“初始默认 UNCONFIGURED”经一次假同步才发现离线。`IDLE`、`PARTIAL` 必须携带上一轮真实结果，不能抹掉 pending/conflict 计数。`OFFLINE` 保持连接身份、上一轮结果、outbox 和可辨识离线文案，同步页无需发起请求即可呈现；手动离线请求只返回 OFFLINE 结果，不伪造 SYNCING。

网络恢复只有在应用前台、配置和授权有效且 single-flight 空闲时才启动一轮；后台回调仅记录待同步，回到前台再处理。`OFFLINE` 不阻止本地读写。相同 SyncEngine 的重复 `requestSync` 返回当前轮结果，不并发创建第二轮。网络回调只提供触发提示，传输异常仍可把错误分类为 OFFLINE/NETWORK_INTERRUPTED；不得因假阳性网络能力无限重试。

单轮执行顺序（与 D25 一致）：

1. **固定连接快照**：读取 connectionId、授权和快照开关；连接变更使旧轮停止派发新写入，旧 outbox 不迁移到新连接。
2. **只读对账**：列举墓碑、Folder、Bookmark 的 ETag；与 SyncRecord 比较，ETag 未变则跳过内容 GET。无 ETag/rev 的记录保持未对账。
3. **远端回写本地**：先墓碑，再 Folder，最后 Bookmark。Folder 的校验/LWW/冲突先完成并提交，再处理 Bookmark；每个实体的领域数据、Tombstone、SyncRecord、Conflict 和 outbox 状态在一个本地事务提交。Bookmark 的 folderId 即使尚未解析也保留，Bookmark 本体继续可见。
4. **处理删除意图**：保持既有墓碑对账与上传相对时序；先条件确认墓碑资源，再按已知 ETag 条件删除实体。成功只确认匹配版本；412 进入对应实体阶段的冲突流程。
5. **处理新增/更新意图**：先串行处理全部 Folder，再处理 Bookmark。新增以不存在为前提，更新以最新已知 ETag 为前提；单项 Folder 失败/冲突保留待处理但不扩散到其他项。只有全局认证/权限、熔断或生命周期边界才停止后续 Bookmark 阶段。不得把远端响应直接显示为成功，必须完成本地确认事务。
6. **冲突裁决**：按 Folder→Bookmark 的当前阶段就地执行。412 后读取双方版本并追加 SyncConflict；若本地版本获胜，以远端新 ETag 重新执行一次有前提写入；若远端/墓碑获胜，本地完整应用胜者，outbox 从 CONFLICT 在后续对账转为 `RESOLVED_REMOTE_WON`，不得伪标 COMPLETED 或再次上传败者。Bookmark 胜者引用未知 Folder 时仍保存原引用，等待后续归位。
7. **快照阶段**：仅开关为 true 时执行；内容 hash 未变跳过。快照失败独立计数，不改变元数据确认结果。
8. **收尾**：提交本轮结果、耗时、错误类别和请求数；保留所有未确认 outbox。下一轮仍从 Folder 阶段开始，再处理 Bookmark 和迟到的未解析归属。

远端写入返回 2xx 但无 ETag 时，可以在条件成功后确认该次 outbox 操作，但 SyncRecord 的 ETag 保持空，下一轮必须重新对账，不能据此跳过内容。若需读回确认，该请求计入请求数且同样受认证、限流和前台规则约束。

### 4.5 崩溃与竞态处理

- **远端成功、本地未确认**：重启保留 IN_ROUND 为待恢复并转回 PENDING；以相同实体 ID、目标版本和条件前提重试。若远端已是目标版本，通过对账确认而不是新增副本。
- **同步期间本地再编辑**：生成新 operationId 和更高版本；旧 ack 的 targetVersion 不匹配，不得完成新 outbox。
- **配置切换**：旧轮不能继续向新 origin 写；旧连接的 SyncRecord/outbox 隔离保留，新连接需重新授权初始对账。
- **未来 schema**：只隔离相应资源，不删除旧数据，不阻塞其他已知类型；结果呈现部分完成/待处理。
- **详情切换**：依靠 Flow 取消和 selectedId 守卫，不用延迟定时器猜测旧查询结束。
- **进程恢复**：SavedStateHandle 只恢复目的地和草稿，Room 恢复已提交事实，outbox 由下一次允许的前台/手动轮恢复；不自动重放 UI 点击。

## 5. Test and Acceptance Strategy

### 5.1 分层测试清单

| 层级 | 工具与替身 | 必测内容 | 完成标准 |
|---|---|---|---|
| JVM 单元 | JUnit4、coroutines-test、Turbine、fake clock | 链接规范化 fixtures；树循环；LWW 全序；outbox 合并与精确 ack；重试/早停；状态 reducer；错误映射 | 所有分支确定性、无真实网络/文件；重复执行结果一致 |
| 序列化契约 | kotlinx.serialization、XmlPullParser、共享 golden fixtures | 正常/未知可选字段/未来版本/缺字段/错类型；XML 命名空间、多状态、坏 ETag；墓碑和快照边界 | fixture 期望逐字段通过；敏感字段白名单之外不得序列化 |
| HTTP 集成 | OkHttp + MockWebServer | PROPFIND/GET/PUT/DELETE；If-None-Match/If-Match；401/403/412/429/5xx；Retry-After；三次上限；连续限流早停；无快照流量 | 请求方法、头、顺序和数量可断言；无无条件覆盖 |
| 本地设备集成 | `androidTest`、真实 Room/SQLite、临时私有目录、MigrationTestHelper | 事务回滚；标签/文件夹计数；软删恢复；到期清理；迟到文件夹；快照损坏；journal 补偿；每个已发布迁移 | 重启后事实一致，无半成品；书签元数据不受快照故障影响 |
| UI/系统 | Compose UI Test、UI Automator、设备场景 | 离线首次启动；三目的地状态；逐层返回；分享取消/确认；权限拒绝；空/筛选/错误；旋转与进程恢复；200% 字体；读屏语义；48dp 热区 | 无重复提交；本地内容始终可用；系统任务可由读屏完成 |
| 双端同步 | 两个设备/模拟器 + 受控 WebDAV | 离线编辑、部分成功、重启续传、并发 412、同时间戳裁决、迟到上传、墓碑防复活、连接隔离 | 两端完整记录一致；冲突可查询；无重复、无复活 |
| 服务商验收 | 坚果云测试账号、至少两台确认的支持设备 | 验证、增量、条件写/删、限流观测、快照开关、E2EE 文案 | 实测结果留档；未通过项不得标支持或绕过条件写 |
| 安全与脱敏 | 静态扫描、日志/fixture 断言、设备文件检查 | Keystore 不可导出；备份排除密文；日志/诊断/导出/分享无秘密；诊断无 URL/正文/查询 | 自动测试注入 canary 秘密和 URL 后所有出口均无匹配 |

测试替身必须实现与生产相同的接口并验证后置条件。fake 不得把失败一律改为成功来让 UI 测试通过；UI 至少覆盖本地写失败、同步部分完成和认证失败。

### 5.2 千条性能验收

| 指标 | 固定方法 | 通过阈值 |
|---|---|---|
| 冷启动到本地首屏可交互 | 1000 条及关联；release-like；外部冷启动 + Perfetto trace 点 | 每次验收运行 ≤ 2 秒 |
| 连续滚动 | 同一数据集连续驱动 10 秒；检查 Perfetto/FrameMetrics 和应用 trace | 不出现 > 500ms 界面冻结 |
| 常用列表/筛选 | 在确认设备上测 Room 查询到结果可用；记录 SQL 计划与耗时 | 每次 ≤ 1 秒 |
| 单条元数据保存到可见 | 从 Repository 调用 trace 到对应 Compose 内容可见 | 每次 ≤ 500ms |
| 首次千条元数据对账 | 受控服务预置 1000 条；核对本地/远端 ID 和版本集合 | 最终无遗漏、无重复 |
| 无变化增量对账 | 首轮成功后立即再跑；分别统计版本检查和内容 GET/PUT | ≤ 30 秒，内容传输请求数 = 0；限流等待单列 |

性能测试前固定设备电量、温度、网络和服务数据，记录设备、系统版本、构建哈希、运行次数和每次结果。不得用高端开发机替代确认的基准设备，也不得把限流等待藏进普通耗时。

## 6. Build and Release Gates

### 6.1 工程与变更门禁

在 `android/` 目录执行，所有任务使用仓库内 Gradle Wrapper：

```bash
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

PR 必过上述门禁；涉及 Room/文件/系统行为时追加 `:app:assembleAndroidTest` 并在可用设备运行对应套件，涉及序列化时必须运行 golden fixtures。lint 新 error 为零容忍；既有 warning 不能无记录增加。所有新增依赖同时提交 version catalog、锁文件、校验元数据和许可报告变化。

### 6.2 debug / release

| 项 | debug | release |
|---|---|---|
| 服务配置 | fake、MockWebServer、受控测试服务；仅调试网络安全配置允许明确测试地址 | 仅用户验证的 HTTPS 服务，无测试后门 |
| 日志 | 固定事件码和封闭类别，可较详细但仍无敏感数据 | 默认关闭调试日志，只保留必要固定错误事件 |
| 优化 | 不压缩，便于调试 | R8 + resource shrink；对签名产物重跑核心测试 |
| 签名 | 本机 debug 证书，仅用于开发 | 正式证书由确认责任人/CI 注入；禁止 debug 证书兜底 |
| 分发 | 内部测试 | applicationId、版本、图标、许可、隐私说明和回滚负责人齐全 |

计划中的 release 门禁：

```bash
./gradlew :app:lintRelease :app:testReleaseUnitTest :app:assembleRelease
```

分发需要 AAB 时追加 `:app:bundleRelease`。另设 `verifyReleaseSigning`、`verifyDependencyLicenses`、`verifyNoSensitiveDiagnostics` 三个工程任务；它们分别检查非 debug 正式证书与完整性、许可 allowlist、诊断字段和禁用上传出口。任务不存在或签名参数缺失都视为失败，不得跳过。签名 APK 上至少运行离线启动、收藏写入、迁移、分享、前台同步和返回冒烟；发布结果包含 APK/AAB 哈希、依赖许可清单和测试报告。

## 7. Two-Person Delivery Plan

### 7.1 共享接口与职责

| 所有者 | 独占主责文件/包 | 交付物 | 完成标准 / 对方验收 |
|---|---|---|---|
| A | `app/`、`core/ui/`、`feature/`、Gradle 构建脚本与 version catalog 主维护 | 离线 shell、tokens、三目的地、返回/生命周期、分享/权限、页面状态、同步/设置 UI、UI 测试、性能驱动和发布门禁 | 用 B 的 fake 即可完成核心 UI 场景；B 评审事实源/同步状态未被 UI 伪造 |
| B | `core/database/`、`core/datastore/`、`core/files/`、`core/library/`、`core/network/`、`core/sync/`、`core/security/`、`core/diagnostics/` | Room/DataStore/快照、Repository、WebDAV、outbox/LWW/墓碑、凭据和诊断、JVM/集成测试 | A 仅通过接口完成真实本地竖切和同步；A 评审 API 可消费性、错误与状态完整性 |
| A+B 共同 | `core/model/`、`core/contracts/`、错误码、共享 golden fixtures、测试数据集 | 类型化模型、接口 fake、fixtures、契约变更说明 | 双方 approve；序列化、消费方 fake 和实现方测试同时更新 |

构建脚本由 A 合并，B 新依赖通过 PR 说明用途、大小、许可和替代方案；schema、migration 和 fixtures 由 B 排期串行修改，A 可提交消费方期望测试但不能并行覆盖。任一方发现接口不足，先提交契约 PR 和失败测试，不在 feature 内私加平行 DTO。

### 7.2 依赖顺序与可拆分阶段

| 阶段 | A 交付 | B 交付 | 前置依赖 / 集成出口 |
|---|---|---|---|
| 0：契约 | 构建骨架、UI state 需求、接口消费测试 | 模型、DAO/同步草案、fixtures 和 fake | B-01～B-07 中对应项确认；接口 PR 双方批准 |
| 1：离线竖切 | 空库/列表/编辑/详情、导航与返回、分享确认 | Room 事务、去重、树/标签、DataStore、快照降级 | A 可先接 fake；合入后真实离线新增→列表→详情→重启恢复通过 |
| 2：同步并行 | 同步设置/状态/冲突/诊断 UI，前台触发生命周期接线 | OkHttp/XML/JSON、Keystore、outbox、LWW、重试 | B-04/B-05 冻结；MockWebServer 和 fixtures 先行，UI 不等待真实服务 |
| 3：每日集成 | 真实 SyncEngine 替换 fake，处理离线/部分完成 | 联调条件写、墓碑、快照开关、连接隔离 | 两台测试端；冲突、断网重启和零快照流量验收 |
| 4：性能发布 | 性能脚本、200% 字体/读屏、release UI 冒烟 | 查询优化、千条同步、安全与迁移测试 | B-01/B-08/B-09 等验收项落实；全部门禁与签名产物通过 |

### 7.3 分支、合并、评审与冲突处理

- 从仓库当前主干建立 `android/foundation-integration` 集成分支；A/B 功能分支分别使用 `android/a/<topic>`、`android/b/<topic>`。若仓库分支保护规则不同，只调整名称，不改变接口先行和每日集成频率。
- 功能分支保持短生命周期；每日开始前合入集成分支最新提交，每日结束前提交可构建 PR。禁止在共享分支强推，禁止把未完成功能通过常驻开关伪装为成功。
- 每个 PR 由另一方评审。契约、数据库迁移、Keystore、条件写、LWW、签名变更必须附测试与风险说明；仅双方明确批准才可合并。
- 文本冲突先恢复双方意图再运行契约测试；语义冲突以规格和 fixtures 为准，不能选择“能编译的一侧”。同一实体 schema/outbox 变更由 B 给出合并顺序，A 配合更新消费测试。
- 每日集成至少运行 debug assemble、lint、JVM 测试和 fixtures；有设备日运行 Room/UI/同步套件。失败当天由导致语义变化的作者主修，另一方配合，不继续叠加依赖该失败的功能。
- 集成竖切满足出口后才合入主干；主干发布候选必须再从签名产物复测，不能以个人分支结果代替。

## External Dependencies

所有版本在 B-01 关闭后通过兼容性探针锁定；禁止使用动态版本。下表只确认用途和边界，不预先宣称具体版本或许可审查已通过。

| 依赖 | 用途与对应决策 | 主要风险 / 缓解 | 退出或替换边界 |
|---|---|---|---|
| Compose BOM、Material3、Navigation Compose | UI、tokens 载体、三目的地导航；D03/D04 | 与 SDK/Kotlin 兼容及包体增长 → BOM 对齐、锁版本、设备矩阵测试 | UI 组件只依赖语义 tokens，页面不暴露库私有类型到数据契约 |
| Lifecycle ViewModel、Runtime Compose、ProcessLifecycleOwner | 生命周期状态、StateFlow 采集和前台触发；D02/D13 | 错误作用域导致重复采集/后台请求 → 生命周期测试，后台自动请求数断言 | SyncEngine 接口不变，可替换触发器；禁止替换为后台调度 |
| Room、KSP、Paging / Paging Compose | 本地事实源、迁移、编译期 SQL、懒加载；D07 | schema/索引迁移风险 → 导出 schema、MigrationTestHelper、千条查询计划 | DAO 仅位于实现包，Repository 与领域模型保持稳定 |
| Preferences DataStore | 本机偏好；D08，受 B-02 阻塞 | 事实源解释和迁移 → 确认边界、单写者、显式数据迁移 | 若规格要求 Room 设置表，只替换 SettingsRepository 实现，不做双写 |
| Kotlin coroutines、kotlinx.serialization | 结构化并发、类型化 JSON；D02/D11/D12 | 协程取消和未知字段兼容 → fake clock、fixtures、主版本隔离 | 序列化仅位于远端 DTO 边界，不泄漏到 UI/Room 实体 |
| OkHttp | HTTPS/WebDAV 请求、条件头和超时；D11 | 重定向、TLS、拦截器泄露认证 → origin 白名单、无敏感日志、MockWebServer | WebDavClient 是唯一消费边界，可替换传输实现 |
| JUnit4、coroutines-test、Turbine、MockWebServer | JVM 单元、Flow 与协议测试；D21 | fake 与生产语义漂移 → 共享接口和契约测试，双方评审 | 仅 test 依赖，不进入 release 运行时 |
| AndroidX Test、Compose UI Test、UI Automator、MigrationTestHelper | 设备集成、系统交互、迁移；D21/D22 | 设备差异与测试脆弱 → 固定矩阵、语义定位、真实服务补验 | 仅 androidTest/验收工具，不进入生产代码 |
| Gradle License Report Plugin | release 依赖许可清单；D20 | 插件与构建工具兼容、传递依赖遗漏 → 兼容性探针、报告差异评审、allowlist 门禁 | 仅构建期；失败时停止发布，而不是略过许可审查 |

不引入分析上传、远程配置、后台同步框架或依赖注入框架。新增任何运行时依赖必须给出用途、备选方案、否决理由、许可、包体/启动影响和移除边界，并由 A/B 交叉批准。

## Risks / Trade-offs

- **[WebDAV 服务对 ETag、If-Match DELETE 或 If-None-Match 支持存在差异]** → 先用只读探针和受控服务验证，再对坚果云实测；缺失版本标识按未对账，不能降级为无条件覆盖。
- **[客户端时钟偏差会让 LWW 选出不符合用户感知的胜者]** → 固定完整版本全序并保留冲突记录；不伪装成因果一致性，重要字段范围扩大前重新评估版本策略。
- **[Room 与文件无法真正同事务]** → 临时文件、原子重命名、摘要校验、PurgeJournal 和启动补偿；任何快照异常保留 Bookmark。
- **[远端成功但本地 ack 前崩溃会重复请求]** → 稳定实体/操作 ID、条件写、目标版本 ack 和对账确认；重试不得生成新实体。
- **[整记录 LWW 会丢弃败者修改]** → 这是规格的明确取舍；冲突可查询，禁止字段拼接，后续如需字段合并必须走规格变更。
- **[单生产模块可能随代码增长出现包依赖腐蚀]** → 接口可见性、包所有权、评审和依赖方向检查；只有出现独立交付/复用证据才拆模块。
- **[手工 DI 在对象图变大后增加样板]** → 当前以可维护性换少量构建复杂度；只有测量到组合根成本后才评估 DI 框架。
- **[前台同步会错过后台期间的远端变化]** → 这是明确产品边界；回到前台立即对账并允许手动触发，不用后台调度绕过。
- **[串行千条首轮同步耗时较长]** → 规格对首轮要求最终正确而非固定秒数；有界批次、增量跳内容和限流优先，不能为速度牺牲条件写。
- **[未知未来记录可能被旧客户端忽略]** → 明示部分完成/待处理并保留资源；发布兼容说明，升级后再对账。
- **[Keystore 密钥因系统操作失效]** → 凭据重新录入，本地事实和 outbox 不动；密文备份排除避免恢复到无密钥环境。
- **[脱敏导致线上问题定位信息有限]** → 用固定事件码、错误类别、耗时和请求数定位；不通过记录 URL/正文换取可观测性。
- **[两名开发者共享单模块易产生构建和模型冲突]** → A/B 文件所有权、契约双人批准、schema/fixture 串行和每日集成。
- **[R8 与序列化/协议解析在 release 出现差异]** → 签名 release 冒烟和 fixtures 重跑；keep 规则只按实测最小添加，不全局关闭优化。

## Migration Plan

1. **实施前冻结边界**：确认 B-01～B-07 中影响当前任务的项目，建立空工程、接口、fake 和 fixtures；未确认字段不得进入生产序列化。
2. **首个本地版本**：初始化 Room schema、导出文件和私有目录约束；插入/查询/回收站/outbox 从事务测试开始。DataStore key 设版本化迁移说明，不保留双写。
3. **首个同步版本**：先上线只读验证和 fixtures，再启用条件写；以受控服务完成首轮、增量、冲突、删除、崩溃恢复后连接坚果云测试账号。
4. **后续本地迁移**：每个已发布 Room 版本都保留显式升级链和 MigrationTestHelper；禁止 destructive fallback。跨 DataStore 不兼容变更使用显式数据迁移，失败给出可恢复错误，不静默清空收藏。
5. **后续远端格式演进**：同一主版本只添加可选字段并补未知字段 fixture；不兼容变更提升主版本，新旧记录按版本读取，旧端不删除未来记录。快照格式独立版本化。
6. **发布**：先内部 debug/受控服务，再签名 release 真机，再开放分发。每步保留构建哈希、schema 版本、fixtures 版本、依赖许可和验收报告。

**回滚策略**：

- 本地写失败由 SQLite 事务回滚；快照/journal 异常由补偿恢复，不通过清空数据库解决。
- 新同步逻辑异常时关闭该连接的同步授权并停止新远端写，保留 outbox、墓碑、冲突和本地数据；修复后从前台对账继续。不得用删除远端资源作为回滚。
- Android 已安装高版本不能安全降级到读取旧 schema 的包。发布回滚采用“停止分发 + 更高 versionCode 的前向修复包”；若必须撤回 UI 功能，保持新 schema 可读并关闭功能入口。
- 数据库只实现已发布版本的向上迁移；旧应用遇到更新 schema 不得破坏性打开。发布前在代表设备验证升级与前向修复路径。
- 正式签名不可用时停止发布，不换 debug 证书、不更换 applicationId 逃避升级责任。

## 实施前阻塞项

以下不是可随意后补的 Open Questions。表内“阻塞点”表示最迟必须确认的阶段；涉及工程参数、身份和规格的 B-01～B-05 在对应实现开始前必须关闭。

| ID | 待用户/责任人确认 | 阻塞点 | 未确认时允许的工作 |
|---|---|---|---|
| B-01 | minSdk、targetSdk、compileSdk、JDK/AGP/Kotlin 兼容基线；首发与最低/最新系统设备矩阵；千条基准设备 | Gradle 与兼容性实现前 | 纯设计、接口草案、无版本号测试计划 |
| B-02 | “设置以本地数据库为准”与 DataStore 的事实源边界；推荐 DataStore 唯一保存设备偏好 | SettingsRepository 生产实现前 | 接口与 fake；禁止双写落地 |
| B-03 | applicationId、应用名称、图标规范、versionCode/versionName；签名责任人、证书保管/CI secret、分发渠道 | 工程身份与 release 配置前；签名在发布前必须关闭 | 使用占位符的构建设计，不生成可发布身份 |
| B-04 | 完整双向编辑的授权字段清单；Bookmark/Folder/Tag 哪些变更进入远端；连接级还是条目级授权 | Sync DTO、outbox 与同步 UI 实现前 | 本地 Repository、只读连接验证和协议测试骨架 |
| B-05 | 共享 golden fixtures 的正式版本：schemaVersion、rev/时间/writerId 类型与比较、资源布局、JSON 字段、URL 规范化、Folder/Tag nameKey、BookmarkTag 线表达、快照格式/索引/hash | 生产序列化、规范化与远端对账前 | 仅消费标记为草案的接口和测试样例 |
| B-06 | 删除文件夹是否级联/如何展示成员；回收站期间重名规则；恢复时无效归属处理；墓碑保留期限 | 文件夹删除/恢复和到期清理实现前 | 书签软删、普通树查询及约束测试 |
| B-07 | 切换 WebDAV 连接时旧 outbox 展示、初始全量授权、是否允许同库换账号；推荐隔离旧队列并重新授权 | 连接切换生产流程前 | 单连接验证与隔离数据模型 |
| B-08 | 坚果云测试账号、正式服务地址、第二台验证机、受控 WebDAV 服务；实测 ETag 和条件 PUT/DELETE 能力 | 服务商联调与支持声明前 | MockWebServer/fixtures 和本地功能 |
| B-09 | 可接受依赖许可 allowlist、隐私说明责任人和发布检查签字人 | release 候选前 | 依赖清单生成与差异审查 |
| B-10 | 应用数据备份/设备迁移策略；凭据密文排除已确定，其余数据库、快照和偏好的备份范围 | Manifest 备份规则与发布前 | 默认不宣称支持备份恢复，安全测试先行 |
| B-11 | OperationReceipt 的保留时长、批量清理额度和结果 DTO 的兼容保留范围 | 自动清理与发布迁移前 | 未确认前不自动清理完成收据；不同步、不导出，缓存清理不得触碰 |

## Open Questions

无可安全推迟的契约问题。未确认项均会改变实现、验收或发布责任，已全部列为阻塞项；非阻断的颜色具体色值、间距具体档位和文案润色可在 D03/D19 的语义契约内由 A 实现并通过 UI 评审，不需要改变本设计。