# 导航与系统返回（Android 独立应用）

> 状态：草案（对应 [tasks.md 第 5.2 项](../../openspec/changes/android-app-foundation/tasks.md)，设计 [D04](../../openspec/changes/android-app-foundation/design.md)）。
> 平台范围：仅 Android 独立应用（Kotlin / Jetpack Compose / Navigation Compose）。

## 1. 目标

单 Activity 承载三个一级目的地——**收藏 / 同步 / 设置**；任一时刻仅一个选中；切换后返回原目的地时恢复其筛选与滚动位置；系统返回遵循「弹层/详情 → 当前导航历史 → 系统退出」，一级根页面**不注册吞事件的返回处理器**。

## 2. 代码位置

| 职责 | 位置 |
|---|---|
| 导航壳 / 底部导航 / 路由常量 | `feature/shell/FlowPageApp.kt`（`Routes`、`AppBottomNavigationBar`） |
| 组合根依赖 | `feature/shell/FeatureDependencies.kt` |
| 各目的地 ViewModel（状态保存） | `feature/collection/CollectionViewModel.kt`、`feature/sync/SyncViewModel.kt`、`feature/settings/SettingsViewModel.kt` |
| 单 Activity 宿主 + ACTION_SEND 入口 | `app/MainActivity.kt` |

## 3. 目的地与路由

| route | 目的地 | 说明 |
|---|---|---|
| `collection` | 收藏 | 起始页 |
| `sync` | 同步 | 手动同步入口 |
| `settings` | 设置 | 显示/排序/阅读偏好 |

底部导航 `AppBottomNavigationBar` 用 `Row` + `Modifier.selectable(role = Role.Tab)` 渲染，读取当前 `NavBackStackEntry` 的 route 决定 `selected`，保证「仅一个选中」。

## 4. 状态保存与恢复

- 切换目的地使用 `navigate(route) { popUpTo(startDestination){ saveState = true }; launchSingleTop = true; restoreState = true }`。这样每个目的地的 `NavBackStackEntry` 与其 `ViewModelStore` 被保留，返回时状态与滚动位置恢复。
- 每个目的地状态由 ViewModel 持有，可恢复字段落在 `SavedStateHandle`：
  - 收藏：搜索词 `collection_search`、回收站筛选 `collection_trash`、排序 `collection_sort`、收笺草稿 `collection_draft_url/title`。
  - 同步 / 设置：`SavedStateHandle` 通过 `viewModel()` 注入（保存 transient 状态）。
- 列表滚动使用 `rememberLazyListState()`（本身可保存），配合 NavHost 的 `SaveableStateHolder` 在往返后恢复位置。

## 5. 系统返回顺序

1. **弹层/详情**：最上层覆盖物（如排序 `AppBottomSheet`、`AppAlertDialog`）先消费返回并关闭自身。
2. **导航历史**：Navigation Compose 按返回栈弹出（如 `sync` → `collection`）。
3. **系统退出**：在一级根页面且无可返回内容时，不拦截返回，交给系统默认退出。

`FlowPageApp` 的根层**不**调用 `BackHandler(enabled = true)`；仅弹层组件在可见时注册返回处理。分享入口（`share-intake`）为独立目的地，完成后 `popUpTo(share-intake, inclusive)` 回到收藏。

## 6. 测试

- 设备测试 `feature/FlowPageAppNavigationTest.kt`：断言 `收藏/Sync/设置` 切换、以及从 `sync` 按系统返回回到 `collection`（`onBackPressedDispatcher.onBackPressed()`），证明未在根页吞返回。
- 弹层返回由 Material3 `ModalBottomSheet/AlertDialog` 的 `onDismissRequest` 保证，对应 `collection` 排序弹层。

## 7. 验证

标准 Debug 与设备门禁：
`./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug`，可用设备追加 `./gradlew :app:connectedDebugAndroidTest`。