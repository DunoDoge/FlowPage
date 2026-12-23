# 验证记录：reader 8.3+8.5 —— 媒体播放/安全外链 UI + 单实例生命周期

> 平台范围：Android 独立应用。批次（§8.3+§8.5）在短分支 `android/a/media-external-ui`（base `integration` HEAD `9ff6bb7`）实现并 FF 合并。矩阵：**R18、R19、R20、R21、R22、R23、R24、R25、R27**。

## Git
`02e8f40` MediaSession/SchemeLauncher / `46033ee` 外部内容临时层+接线 / `c4cdff4` 测试 —— FF 合入 integration。

## 实现要点（矩阵证据）
- **R18/R19/R27 视频**：VideoBlock 按 `VideoOpenPolicy`——`NoVerifiedAction` 不渲染任何播放动作；`Embedded`（已验证平台+本域）应用内 WebView 播放；`PlayPage` 交 navigator 外链；未知来源无内嵌播放器。
- **R20 失败保留上下文**：外链/网页失败仅 message-only 覆盖层（不遮挡正文），Reader/阅读锚点/Bookmark 不变，不伪装播放中。
- **R21 单实例生命周期**：`MediaSessionController` attach 先停/放旧面再接管（无双重声音）、stop 幂等、release 先停后放；`ExternalContentRoute` 在 ON_STOP 与离开组合 closeLayer→release，关闭层/切 Bookmark/退后台均停并释放 WebView。
- **R22 正文链接临时层**：文本注解命中→内置 WebView 临时页，绝不写 Bookmark/位置（链接路径不触 navigator，单测断言 0 调用）。
- **R23/R24 scheme 与原文**：非 http 先弹确认、取消不交付、无处理器如实提示；原文/链接失败给真实错误 + 「用浏览器打开」HTTPS 回落，保留正文。
- **R25 可访问**：关闭/用浏览器打开/播放/确认按钮 ≥48dp、contentDescription、按钮角色。

## 门禁真实结果
| 命令 | 结果 |
|---|---|
| `:app:testDebugUnitTest` | **647 tests / 0 failures / 0 errors / 0 skipped**（+14：MediaSessionControllerTest 5、ExternalContentViewModelTest 9） |
| `:app:lintDebug` | **0 errors / 18 warnings**（与基线一致） |
| `:app:assembleDebug` / `:app:assembleAndroidTest` | **BUILD SUCCESSFUL** |
| 定向 `connectedDebugAndroidTest`（ExternalContent 5 + ImageViewer 4 回归 + ReaderScreenTest 16 回归，Pixel_Tablet API36） | **25 tests / 0 failures / 0 errors** |
| 禁用词 grep | 空 |

## 挂载方式
`ReaderRoute` 内覆盖层兄弟节点（等价 content cover）挂载 `ExternalContentRoute`；Reader 不重建、关闭恢复原阅读锚点。

## 遗留（并入 §8.6 媒体集成验收统一确认）
- 内嵌播放用已验证平台页 + 桌面 UA WebView（Bilibili 直链页）；各平台播放器细节、自动播放策略与真实后台/双实例硬件行为在 §8.6 设备验收确认。
- 正文链接命中与长按选择交互、非 http 文本链接确认对话框的真实设备行为一并由 §8.6 复核。