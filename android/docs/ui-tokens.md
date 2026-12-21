# 设计 Tokens 与通用组件（Android 独立应用）

> 状态：草案（对应 [tasks.md 第 5.1 项](../../openspec/changes/android-app-foundation/tasks.md)，设计 [D03](../../openspec/changes/android-app-foundation/design.md)）。
> 平台范围：仅 Android 独立应用（Kotlin / Jetpack Compose / Material3）。

## 1. 目标

颜色、文字、间距、圆角与反馈语义由**统一语义 tokens** 约束；收藏、同步、设置三个目的地对同一语义（成功/警告/错误/主操作）呈现一致，页面不散落硬编码色值，明暗主题共用同一语义集合。

## 2. 代码位置

| 类型 | 位置 |
|---|---|
| 语义 tokens 定义与 `CompositionLocal` | `core/ui/theme/AppTokens.kt` |
| 主题装配（明暗切换、提供 tokens） | `core/ui/theme/FlowPageTheme.kt` |
| 通用按钮 | `core/ui/component/AppButtons.kt` |
| 反馈条 / 加载态 | `core/ui/component/AppFeedback.kt` |
| 状态容器（空/筛选空/离线/错误） | `core/ui/component/AppStates.kt` |
| 弹层（对话框/底部弹层） | `core/ui/component/AppOverlays.kt` |
| 无障碍辅助（最小热区） | `core/ui/semantics/AppSemantics.kt` |

## 3. Token 分类

| Token | 语义 | 示例字段 |
|---|---|---|
| `AppColorTokens` | 表面与内容、主操作、状态色 | `surface`、`surfaceAlt`、`contentPrimary`、`contentSecondary`、`actionPrimary`、`statusSuccess/Warning/Error/Info`、`overlayScrim` |
| `AppTypographyTokens` | 文字层级 | `titleLarge`、`titleMedium`、`bodyLarge`、`bodyMedium`、`labelLarge`、`labelSmall` |
| `AppSpacingTokens` | 间距档位（严格递增） | `xxs 2 → xs 4 → sm 8 → md 12 → lg 16 → xl 24 → xxl 32`（dp） |
| `AppShapeTokens` | 圆角 | `small 8`、`medium 12`、`large 16`、`pill` |
| `AppFeedbackTokens` | 反馈容器/内容色 | `success/warning/error/info` 各自 `Container` 与 `on…Container` |

访问方式：组件内用 `AppTheme.colors / typography / spacing / shapes / feedback`（等价于对应 `LocalApp*`）；页面**不得**直接写 `Color(0x…)` 或魔法数字间距。

## 4. 反馈语义映射

`feedbackKindFor(AppErrorCode)`（纯函数，可在 JVM 单测）把封闭错误码映射到四档反馈 tone：

| Tone | 错误码 |
|---|---|
| `WARNING` | `OFFLINE`、`NETWORK_INTERRUPTED`、`TIMEOUT`、`RATE_LIMITED`、`SERVICE_UNAVAILABLE`、`REMOTE_PROTOCOL_ERROR`、`UNSUPPORTED_SCHEMA`、`SNAPSHOT_MISSING`、`SNAPSHOT_CORRUPT` |
| `ERROR` | `AUTHENTICATION_FAILED`、`PERMISSION_DENIED`、`CREDENTIAL_UNAVAILABLE`、`FOLDER_NAME_CONFLICT`、`FOLDER_CYCLE`、`LOCAL_WRITE_FAILED`、`OPERATION_ID_CONFLICT` |
| `INFO` | `CONDITION_CONFLICT`、`CANCELLED` |
| `SUCCESS` | 无错误时用于操作成功提示 |

`primary` 语义由 `actionPrimary / onActionPrimary` 承载（主按钮），不与状态色混用。

## 5. 通用组件

- `AppPrimaryButton / AppSecondaryButton / AppTextButton`：最小高度 48dp，使用 `labelLarge` 文字层级，Material3 自带 `Role.Button` 语义。
- `FeedbackBanner(kind, message, actionLabel?, onAction?)`：非阻塞反馈，设置 `liveRegion = Polite` 供读屏朗读，不遮挡本地内容。
- `EmptyState / FilteredEmptyState / OfflineState / OfflineBanner / ErrorState / LoadingState`：状态容器，三个页面复用同一套文案与语义。
- `AppAlertDialog / AppBottomSheet`：弹层载体；系统返回先关闭最上层弹层（下一层由导航历史处理，见 [navigation.md](navigation.md)）。

## 6. 明暗主题

`FlowPageTheme` 依据 `isSystemInDarkTheme()`（可显式传参）在 `LightAppColors/DarkAppColors` 与对应反馈集之间选择，并把语义集注入 `MaterialTheme` 的 `ColorScheme`（`primary=actionPrimary`、`background=surface`、`surfaceVariant=surfaceAlt`、`error=statusError` 等）。两个主题共享同一语义字段名，页面无需感知日/夜。

## 7. 验证

- JVM 单测 `core/ui/AppTokensTest.kt`：反馈映射全覆盖、间距严格递增、明暗色集相异且语义字段齐全。
- 标准 Debug 门禁：`./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug`。