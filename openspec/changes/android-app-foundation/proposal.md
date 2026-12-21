# Proposal

## Why

需要从零建立一套可独立安装、运行、测试和发布的 Android 应用，为华南区域赛初赛前的完整作品交付提供稳定底座。若页面、数据、同步和构建各自先行而缺少统一契约，两人并行开发会在联调阶段集中返工，并放大收藏数据丢失、远端覆盖和演示不可复现的风险。

## What Changes

- 新建独立 `android/` Gradle 工程，确定 Kotlin、Android UI、应用导航、本地数据、网络、日志、测试和构建基线。
- 建立设计 tokens、通用组件、页面状态规格和 Android 系统交互规则，使核心页面保持一致的信息架构与视觉语言，同时遵循 Android 返回、分享、权限和无障碍习惯。
- 建立以本地数据库为事实源的 Repository 层，统一书签、文件夹、标签、设置、正文快照、缓存和同步状态的写入入口。
- 建立 WebDAV 同步客户端及版本化记录契约，覆盖 ETag/rev、增量对账、条件写、冲突、墓碑、离线 outbox、重试限流和按连接隔离状态。
- 建立成员A 主实现、成员B 质量与验收（写测试代码、评审、设备/性能/安全验收、文档）的接口先行、每日集成、契约测试和发布门禁。
- 建立仅记录结果、耗时、错误类别与请求数的本地诊断，不默认上传，不记录 URL、正文、凭据或查询内容。
- 本变更只交付底座及可验证的最小竖切；完整收藏、整理和阅读功能由 `android-collection-reader` 承接，AI 能力由 `android-ai-companion` 承接。

**范围**：Android 手机应用、独立工程、本地优先、坚果云首个认证服务、前台自动与手动同步、离线读写、可重建本地缓存、千条级验收基线。

**非目标**：本变更不实现完整业务页面、生成式问答或自动化智能体；不引入付费模型作为运行前提；不修改其他平台代码和既有能力规格；不承诺未实测 WebDAV 服务商兼容。

## Capabilities

### New Capabilities

- `android-app-shell`: Android 工程、导航、设计系统、页面状态、系统返回、权限、兼容性与应用生命周期基线。
- `android-local-library`: 本地事实源、实体关系、Repository 写入、快照/缓存、设置和离线数据生命周期。
- `android-webdav-sync`: WebDAV 配置、凭据、增量同步、条件写、冲突与墓碑、离线队列及同步状态隔离。

### Modified Capabilities

无。

## Impact

- 新增 `android/` 工程及独立的 Android 需求、设计、测试和构建文档。
- 新增 Kotlin/Gradle/Android SDK 以及经设计确认的 Android 第三方依赖；既有模块保持零改动。
- Android 代码使用 `./gradlew :app:assembleDebug :app:testDebugUnitTest` 等门禁；只有触碰仓库既有工程时，才追加其对应检查和构建门禁。
- 同步记录与快照格式须通过共享 golden fixtures 验证；Android 交付文档自包含，不引用其他平台实现细节。

## Open Questions

- 最低 Android 版本、targetSdk、首发设备与系统版本矩阵需在技术探针前确认。
- Android 包名、签名责任人、应用名称和图标交付规范需确认。
- 完整双向编辑同步作为最终范围，需要与早期“仅新增收笺写远端”的限制完成正式变更确认。
- 坚果云测试账号、第二台 Android 验证机及真机演示环境需在联调前落实。