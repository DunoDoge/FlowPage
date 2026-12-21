# 生命周期与状态恢复（Android 独立应用）

> 状态：草案（对应 [tasks.md 第 5.7 项](../../openspec/changes/android-app-foundation/tasks.md)，设计 [D04](../../openspec/changes/android-app-foundation/design.md)、[D24](../../openspec/changes/android-app-foundation/design.md)）。
> 平台范围：仅 Android 独立应用（Jetpack Compose / Navigation Compose / SavedStateHandle / Room）。

## 1. 目标

旋转、切后台、系统回收进程后恢复时：还原当前**目的地**、**编辑中的未提交草稿**与**未完成的 operationId**；已提交的操作通过 `OperationReceipt` 重放**返回首次结果**而不重复写；根页面不注册吞事件的返回处理器，遵循系统退出。

## 2. 目的地恢复

- 单 Activity + Navigation Compose；`rememberNavController()` 由 `rememberSaveable` 持有，`NavHost` 将返回栈写入实例状态。
- 旋转/进程回收后，`NavController` 从保存状态恢复返回栈，恢复到用户离开时的目的地（收藏 / 同步 / 设置 / 分享确认），无需页面自行记忆。
- `MainActivity` 仅在**全新启动**（`savedInstanceState == null`）时读取 `ACTION_SEND` 文本；恢复场景不重新触发分享入口，避免重复打开确认页。

## 3. 草稿与查询状态（SavedStateHandle）

`CollectionViewModel` 以 `SavedStateHandle` 持有并可恢复：

| 键 | 含义 |
|---|---|
| `collection_search` / `collection_trash` / `collection_sort` | 筛选与排序 |
| `collection_draft_url` / `collection_draft_title` | 收笺草稿（未提交输入） |
| `collection_draft_op_id` | 当前草稿操作的 operationId |
| `collection_selected_id` | 详情选中书签 |

`ShareIntakeViewModel` 以 `share_intake_url` / `share_intake_title` / `share_intake_op_id` 保存分享确认草稿与 operationId。列表滚动由 `rememberLazyListState`（可保存）承担。

## 4. operationId 与 OperationReceipt 重放

- 每次本地写在事务内提交领域记录 + `OperationReceipt`（operationId 主键）；同 operationId 重放返回首次结果，不重复写、不再次递增版本（D24）。
- 草稿保存的 operationId 持久化在 `SavedStateHandle`：进程在“已提交但 UI 未确认”之间被回收后，用户再次确认会用同一 operationId 命中收据，返回首次 `Created/Existing` 结果而非新增记录；成功后清空草稿与 operationId。编辑草稿内容会重置 operationId（新操作）。
- 编辑标题 / 移动 / 加标签 / 删除恢复每次点击生成新的 operationId，并有进行中态互斥，避免并发重复提交。

## 5. 根页返回

`FlowPageApp` 根层不注册 `BackHandler(enabled=true)`；弹层（详情/排序底部弹层、对话框）在可见时消费返回。系统返回顺序：弹层 → 导航历史 → 系统退出，一级根页面不吞返回。

## 6. 详情腾空（与 7.5 协同）

`CollectionViewModel` 以 `selectedId` 的 `flatMapLatest` 观察详情；对当前选中 id 的观察若返回空（书签被彻底删除/消失）则清空选中，`selectedId` 与观察结果成对携带，旧观察被取消后不会误清空更新的选中。删除（软删）经详情操作成功后主动清空选中。

## 7. 测试

- Compose 设备测试 `feature/CollectionRoomIntegrationTest.kt`：真实 Room 驱动「新增→列表→详情→编辑→删除→恢复」，验证 Flow 自动刷新、详情观察与腾空、恢复后重现，无手动刷新。
- 导航设备测试 `feature/FlowPageAppNavigationTest.kt`：目的地切换与系统返回回到起始页。
- 生命周期人工/设备检查：旋转与切后台后目的地、草稿、选中恢复；进程回收后再次确认返回首次结果。

## 8. 验证

`./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug :app:assembleAndroidTest`。