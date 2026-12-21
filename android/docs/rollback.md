# 回滚手册（Android 独立应用）

> 状态：W8 发布合规（tasks.md §15.5）交付物。适用平台：仅 Android 独立应用。
> 配套：[release.md](release.md)、[database-migrations.md](database-migrations.md)、
> [sync-recovery.md](sync-recovery.md)。
> 原则：**向更高 versionCode 前向修复，不降级、不删远端数据。**

## 1. 核心原则

1. **只前向修复**：出现问题时，修复缺陷并发布**更高 versionCode** 的新版本；**不发布更低 versionCode 的降级版本**，
   也不要求用户卸载重装。Android 不允许在同一签名下达低 versionCode 覆盖升级，降级会破坏数据与升级所有权。
2. **不删远端数据**：修复/回滚过程**绝不**删除用户 WebDAV 服务上的数据，也不“清空重同步”。墓碑与冲突记录保持完整，
   避免远端数据被误删或复活策略被破坏。
3. **停分发优先**：若问题影响数据安全或核心可用性，先在分发渠道**停止继续分发受影响版本**，再前向修复并发布。

## 2. 触发回滚的情形

- 发布版本存在严重崩溃、数据损坏、同步条件写退化、或隐私/安全缺陷。
- 迁移失败或导致数据丢失。
- 许可/合规问题导致必须下线该产物。

## 3. 处置步骤（前向修复）

1. **停止分发**：在分发渠道将受影响版本下线 / 暂停，避免新增安装；保留已安装用户数据。
2. **定位**：以门禁（Debug/Release + `verifyReleaseCompliance`）与真机日志复现，确认根因；不得以删除本地或远端数据规避。
3. **修复**：在集成分支修复；**若涉及数据库结构**，新增显式 Room Migration，`exportSchema` 保持开启，
   **禁止 destructive fallback**；schema 版本递增并补充迁移测试。
4. **提升版本**：`versionCode` 必须**大于**受影响版本（例如 1 → 2），`versionName` 同步更新。
5. **重跑门禁**：Debug 与 Release 门禁 + `verifyReleaseCompliance` 全绿；在基准设备安装签名产物完成冒烟。
6. **发布**：Owner 用正式密钥重新签名并发布更高版本；在发布记录登记新产物 SHA-256 与根因/修复摘要。
7. **复核远端**：确认 WebDAV 远端数据与墓碑未被改动；如需清理冲突，仅在应用内按既有冲突策略处理。

## 4. 数据库与契约兼容

- Room schema 仍为 **v1**（当前）；后续任何 schema 变化必须：显式 Migration、导出新 schema、`MigrationTestHelper` 覆盖、
  禁用 destructive fallback。
- golden fixtures `fixtureVersion = 1`；线格式变更遵循契约流程并同时更新 fixtures 与序列化/同步测试。
- 同步记录兼容：结果 DTO 兼容 1 个主版本；未知可选字段忽略、未来主版本隔离不应用。

## 5. 回滚禁止项

- ❌ 发布更低 versionCode 的“回退包”。
- ❌ 卸载重装、清空应用数据作为常规修复手段。
- ❌ 删除或重置用户 WebDAV 远端数据、墓碑或冲突记录。
- ❌ 关闭 lint、删除测试或以 debug 证书重签发布包。

## 6. 验证清单

- [ ] 受影响版本已停止分发。
- [ ] 根因已定位，修复未删除本地/远端用户数据。
- [ ] versionCode 已提升且大于受影响版本。
- [ ] Debug / Release 门禁与 `verifyReleaseCompliance` 全绿。
- [ ] 基准设备冒烟通过（离线启动 / 写入 / 迁移 / 分享 / 同步入口 / 返回 / 诊断安全）。
- [ ] 新产物 SHA-256 与根因/修复摘要已登记。
- [ ] 远端 WebDAV 数据与墓碑完好。