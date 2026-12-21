# 权限网关（Android 独立应用）

> 状态：草案（对应 [tasks.md 第 5.5 项](../../openspec/changes/android-app-foundation/tasks.md)，设计 [D05](../../openspec/changes/android-app-foundation/design.md)）。
> 平台范围：仅 Android 独立应用（Android 运行时权限模型）。

## 1. 目标

采用「**操作 → 权限 → 拒绝降级**」模型：
- 仅在用户发起需要权限的**具体操作**时请求对应运行时权限，**首次启动不集中索取**无关权限。
- 首版核心流程**不声明非必要运行时权限**；拒绝或撤销后，**只停用直接受影响的能力**，本地收藏、浏览与不依赖该权限的同步保持可用。

## 2. 代码位置

`feature/permission/PermissionGateway.kt`：

| 类型 | 说明 |
|---|---|
| `AppPermission(value)` | 强类型权限（以平台权限串命名） |
| `AppAction` | 可能受权限约束的操作（`RECEIVE_SHARE / SHARE_OUT / SYNC_MANUAL`） |
| `PermissionDecision` | `Allowed` 或 `Degraded(action, denied)` |
| `PermissionGateway` | `requiredFor(action)` 与 `evaluate(action, isGranted)` |
| `PermissionDegradedBanner` | 仅对直接被拒操作显示的非阻塞降级提示 + 重新授权入口 |

## 3. 首版策略

`PermissionGateway.foundation()` 的所有 `AppAction` 需求为空集合：
- `requiredFor(action)` 恒为空；`evaluate(action){ false }` 恒为 `Allowed`。
- 因此首版**没有任何运行时权限**被声明或请求，启动、浏览、收笺、分享（系统面板本身不需应用侧权限）均不受阻。

## 4. 拒绝降级语义

当未来为某操作注册权限（通过构造参数注入需求表）时：
- `evaluate(action, isGranted)` 计算被拒权限集合：为空 → `Allowed`；非空 → `Degraded(action, denied)`。
- 调用方**只**对 `Degraded.action` 隐藏/说明对应功能并给出再次授权路径；其它 `AppAction` 返回 `Allowed`，不受影响。
- 需求表可注入，使降级路径可在 JVM 单测中验证，无需真机。

`AndroidManifest.xml` 当前不声明任何运行时权限（无 `uses-permission`）；后续确实需要的权限须先评审并连同本网关的 `AppAction` 一起登记。

## 5. 测试

JVM `feature/permission/PermissionGatewayTest.kt`：
- `foundation()` 对所有 action 无需求且 `evaluate{false}` 为 `Allowed`。
- 注入单个权限需求后，拒绝仅使该 action `Degraded`，另一 action 仍 `Allowed`。
- 授权时 `Allowed`。

## 6. 验证

Manifest 权限审查（无多余 `uses-permission`）+ `./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug`；可用设备追加拒绝/撤销/再次授权场景。