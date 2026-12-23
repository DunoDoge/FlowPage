# 验证记录：reader 8.2 —— 外链强类型策略（ExternalContentNavigator / VideoOpenPolicy）

> 平台范围：Android 独立应用。批次（§8.2）在短分支 `android/a/media-external`（base `integration` HEAD `d642cd1`）实现并 FF 合并。矩阵：**R18、R19、R20、R22、R23、R24、R27**。UI 接线（视频卡/正文链接可点、CustomScheme 确认）属 §8.5。

## Git
`d37a744` 策略核心 / `40418a9` Reader 接线+DI / `5f8f1d2` 测试 —— FF 合入 integration。

## 实现要点（矩阵证据）
- **R18/R19/R27 视频策略**：`VideoOpenPolicy.resolve(video)`——空/非 http(s) `playPageUrl`→`NoVerifiedAction`（无动作）；已验证内嵌平台且 host 命中该平台域名→`Embedded`；其他有效→`PlayPage`；未知/未验证平台即使 URL 是 bilibili 也绝不产出 `Embedded`（无假内嵌）。
- **R22/R23/R24 外链打开**：`DefaultExternalContentNavigator.open(target)`——HTTP（HttpLink/OriginalPage/PlayPage）优先 Custom Tabs（探 CustomTabsService 包）→ 回落系统网页 → 皆不可用 `Failed(EXTERNAL_APP_MISSING)`；CustomScheme→`Cancelled` 且不静默启动（确认 UI §8.5）；NoVerifiedAction→`Unsupported`；全程不写 Bookmark/位置。
- **R20 失败保留上下文**：navigator 无副作用仅返回结果，调用方不因打开失败清正文/位置；`ReaderRoute` 打开原文改走 `navigator.open(OriginalPage(保存链接))`，失败 `noteOpenOriginalFailed` 提示。
- **DI**：AppContainer 装配 `DefaultExternalContentNavigator(AndroidExternalLauncher)`，暴露 `externalNavigator`；`FeatureDependencies.externalNavigator` 可空（纯 UI 测试 null 时回退 ACTION_VIEW）。

## 契约影响（有意为之）
- 封闭错误码新增 **`AppErrorCode.EXTERNAL_APP_MISSING`**（"未找到可打开该链接的应用。"，ERROR 分级），并同步更新冻结契约测试 `ContractBaselineTest.appErrorCodeClosedSetIsFrozen` 期望集合（不删除/跳过测试）。
- `AndroidManifest.xml` 增 CustomTabsService `<queries>` 可见性（`QueryPermissionsNeeded` 已合规处理）。

## 门禁真实结果
| 命令 | 结果 |
|---|---|
| `:app:testDebugUnitTest` | **626 tests / 0 failures / 0 errors / 0 skipped**（+15：VideoOpenPolicyTest 8、DefaultExternalContentNavigatorTest 7） |
| `:app:lintDebug` | **0 errors / 18 warnings**（与基线一致） |
| `:app:assembleDebug` / `:app:assembleAndroidTest` | **BUILD SUCCESSFUL** |
| 禁用词 grep | 空 |

## 已知限制 / 遗留
- 视频卡/正文链接可点接线、CustomScheme 确认 UI 与真实交付属 **§8.5**；Embedded 仅表示策略允许，播放载体（MediaSessionController）属 **§8.3**。
- 外链打开的浏览器行为（Custom Tabs/系统网页）由成员B 在 **§8.6 媒体集成验收** 统一设备确认。
- 8.2 单独验收为 Lead 复核 + JVM 全覆盖；成员B 两轴评审与 R12–R27 媒体矩阵整体签字并入 §8.6。