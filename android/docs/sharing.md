# 分享入 / 分享出（Android 独立应用）

> 状态：草案（对应 [tasks.md 第 5.4 项](../../openspec/changes/android-app-foundation/tasks.md)，设计 [D05](../../openspec/changes/android-app-foundation/design.md)）。
> 平台范围：仅 Android 独立应用（Android Sharesheet / `ACTION_SEND`）。

## 1. 目标

- **接收**：应用出现在系统文本/链接分享目标中，接收后进入**待确认草稿**；**用户确认前零落库**。
- **发出**：使用系统 Sharesheet，内容**仅含用户明确选择的链接/文字**，不夹带凭据、正文快照或诊断。

## 2. 接收（ACTION_SEND）

- `AndroidManifest.xml` 的 `MainActivity` 声明 `ACTION_SEND` + `mimeType="text/plain"` 意图过滤器，并 `launchMode="singleTop"`。
- `MainActivity` 冷启动与 `onNewIntent` 都从 `Intent.EXTRA_TEXT` 取共享文本，交给 `FlowPageApp(initialSharedText=…)`，导航到 `share-intake`。
- `ShareIntakeViewModel` 用 `parseSharedText()` 把文本拆为链接 + 标题，写入**内存/`SavedStateHandle` 草稿**（键 `share_intake_url/title`），不触碰数据库。

## 3. 确认草稿（确认前零落库）

- 确认页 `ShareIntakeScreen`：链接与标题输入框 + 「收下」/「收下并分享」/「取消」。
- 只有点击「收下 / 收下并分享」才调用 `LibraryRepository.saveBookmark(...)`；**取消或直接退出不产生任何写入**。
- 失败（如 `LOCAL_WRITE_FAILED`）时保留草稿与输入，显示 `userMessage` 供重试。
- 重复 URL 由仓库按规范化 URL 去重（返回 `Existing`），确认两次仍只写一行。

## 4. 发出（Sharesheet 内容白名单）

`SharePayloadFactory.forBookmark(url, title)` 仅生成：

```kotlin
data class SharePayload(val subject: String, val text: String)
```

`ShareOut.buildSendIntent()` 只把 `EXTRA_SUBJECT`（标题）与 `EXTRA_TEXT`（链接）放入 `ACTION_SEND`，再经 `Intent.createChooser` 拉起系统 Sharesheet。该构造过程**无权访问** `CredentialStore`、快照或诊断，从类型层面保证敏感内容不会进入分享。

## 5. 代码位置

| 职责 | 位置 |
|---|---|
| 文本解析 + 出站载荷 | `feature/share/SharePayload.kt` |
| 出站 Intent / 拉起 | `feature/share/ShareOut.kt` |
| 草稿确认 ViewModel | `feature/share/ShareIntakeViewModel.kt` |
| 确认页 | `feature/share/ShareIntakeScreen.kt` |
| 分享入口声明 / 宿主接收 | `app/src/main/AndroidManifest.xml`、`app/MainActivity.kt` |

## 6. 测试

- JVM `feature/share/SharePayloadTest.kt`：解析首个 URL、无 URL 保留文字、载荷仅含链接与标题。
- JVM `feature/share/ShareIntakeViewModelTest.kt`：确认前/取消零写入、确认恰一次、失败保留草稿、重复确认去重。
- 设备（可用时）：系统分享面板取消/确认与内容白名单走查。

## 7. 验证

`./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug`。