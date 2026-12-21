# 7.7 离线竖切设备验收（foundation M1 出口）

> 状态：成员B 设备验收记录（对应 [tasks.md 第 7.7 项](../../openspec/changes/android-app-foundation/tasks.md)；M1 出口）。
> 平台范围：仅 Android 独立应用（Kotlin / Jetpack Compose / Room / DataStore / OkHttp / Gradle / JUnit4）。
> 配套：[build.md](build.md)、[testing.md](testing.md)、[lifecycle.md](lifecycle.md)、[local-data-write.md](local-data-write.md)、[dependency-baseline.md](dependency-baseline.md)。证据目录：[`android/build/verify/`](../build/verify/)。
> 结论先行：**PASS（离线竖切在真实模拟器通过）**。设备集成 29/29 在 API 36 模拟器全绿；Pixel_10（API 37）真实 Room/DB 用例 20/20 通过且 adb 端到端离线主链路通过；同时记录一项需成员A 处理的**环境/工具**阻塞（Pixel_10 API 37 与当前 Espresso 不兼容，见 §7 DEF-1），非产品缺陷。

---

## 1. 环境

| 项 | 值 |
|---|---|
| 构建 JDK | Android Studio JBR 21.0.10（`JAVA_HOME` 指向 JBR；`kotlin.jvmToolchain(21)`） |
| Android SDK | `ANDROID_HOME=C:\Users\pinow\AppData\Local\Android\Sdk` |
| 模拟器 | Android emulator 36.6.11，WHPX 硬件加速可用 |
| AVD | `Pixel_10`（`system-images;android-37.2;google_apis_playstore_ps16k`，API 37，1080x2424）；`Pixel_Tablet`（`system-images;android-36;..._tablet`，API 36，2560x1600 / 手机窗口 1080x2340） |
| 无头运行 | `emulator -avd <name> -no-window -no-snapshot -no-audio -no-boot-anim -gpu swiftshader_indirect` |

> 说明：本会话每条命令结束时工作进程树会被回收，故模拟器与后续 gradle/adb 操作必须在**同一条命令内**编排（启动→等待 `sys.boot_completed=1`→执行→`adb emu kill`）。脚本化命令见 §2。

---

## 2. 可复现步骤

### 2.1 启动模拟器并等待就绪

```bash
SDK="$ANDROID_HOME"
"$SDK/emulator/emulator.exe" -avd Pixel_10 -no-window -no-snapshot -no-audio -no-boot-anim -gpu swiftshader_indirect &
until [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; do sleep 4; done
adb devices        # 期望：emulator-5554  device
```

### 2.2 Dependency verification（先尝试，未需更新）

先构建 instrumented 测试 APK（校验开启状态下）：

```bash
export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"; export PATH="$JAVA_HOME/bin:$PATH"
./gradlew :app:assembleDebugAndroidTest --console=plain
```

结果：**BUILD SUCCESSFUL（EXIT=0）**——`gradle/verification-metadata.xml` 已覆盖 test 运行时制品，**无需** `--write-verification-metadata sha256`，也未关闭校验。日志：[assemble_androidtest.log](../build/verify/assemble_androidtest.log)。

### 2.3 设备集成测试

```bash
./gradlew :app:connectedDebugAndroidTest --console=plain
```

- 在 **Pixel_10（API 37）**：29 用例，**20 通过 / 9 失败**，失败全部为经 Espresso 的 Compose UI 用例，根因为 `NoSuchMethodException: android.hardware.input.InputManager.getInstance []`（API 37 已移除该方法）——见 §7 DEF-1。日志：[connected_androidtest.log](../build/verify/connected_androidtest.log)。
- 在 **Pixel_Tablet（API 36）**：29 用例，**29 / 29 通过（BUILD SUCCESSFUL）**。结果 XML `tests=29 failures=0`：[RESULT_Pixel_Tablet_API36_29of29.xml](../build/verify/RESULT_Pixel_Tablet_API36_29of29.xml)；日志：[connected_tablet_final.log](../build/verify/connected_tablet_final.log)。

### 2.4 端到端演练（adb 驱动真实 app-debug.apk，飞行模式离线）

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell cmd connectivity airplane-mode enable   # 离线（等价飞行模式）
adb shell svc wifi disable; adb shell svc data disable
adb shell pm clear com.dunodoge.flowpage
adb shell am start -n com.dunodoge.flowpage/.app.MainActivity
# 之后按 §6 证据索引逐屏截图 / uiautomator dump / logcat
```

驱动脚本：[e2e.py](../build/verify/e2e.py)（通过 Python 直接调用 adb 以避免 Git Bash 对 `/sdcard/...` 的路径转换；`input tap/text` 按 uiautomator 节点 bounds 驱动）。

---

## 3. 数据写入与恢复说明

依据 [local-data-write.md](local-data-write.md) 与 [lifecycle.md](lifecycle.md)：

- **唯一事实源**：Room 为实体/关系/同步状态唯一事实源；本地写入经 `LibraryWriteCoordinator` 的**单事务**提交领域记录 + 关系 + 版本戳 + `OperationReceipt`（幂等收据）。页面只依赖 `LibraryRepository`，Flow 失效刷新（无手动刷新）。
- **新增/去重**：`saveBookmark` 经 `LinkNormalizer` 归一后按 `url` 唯一索引查重，重复返回 `Existing(folderId, folderPath)` 不新增；`operationId` 重放返回首次结果、不重复写。
- **离线即时生效**：无网络时新增/编辑/移动/标签/删除立即写本地并反馈真实结果（§4 截图为飞行模式下完成）。
- **删除/恢复**：软删置 `deletedAt` + `purgeAfter(now+30d)`，保留关联；删文件夹成员书签上移根级不级联；恢复清删除标记、无效归属落根级；彻底删除写独立 Tombstone + PurgeJournal（防复活）。
- **进程重启持久化**：数据落 Room（应用私有 DB 文件）；`am force-stop` 后冷启动仍可读回（§4 STEP08 验证：编辑后的标题与 URL 重启后仍在）。

---

## 4. 端到端证据索引

> 截图位于 [`android/build/verify/`](../build/verify/)；下表“结果”取自对应 `e2e_run*.log` 与 uiautomator XML。

| 步骤 | 操作 | 证据（截图 / dump / 日志） | 结果 |
|---|---|---|---|
| 01 离线冷启动（空态） | 飞行模式下 `am start` MainActivity | [e2e_01_home_empty.xml](../build/verify/e2e_01_home_empty.xml)（UI 层级：`笺流`、`0 条 · 回收站 0`、`还没有收藏`、`收下第一条链接后，它会显示在这里。`、页签 `收藏/同步/设置`） | 通过：无网络直接进入本地空界面，无强制登录/无限加载 |
| 02 新增→列表 | 草稿 `链接`+`标题`→`收下` | [e2e_02_list_created.png](../build/verify/e2e_02_list_created.png)、[e2e_02_list_created.xml](../build/verify/e2e_02_list_created.xml)、[e2e_run4.log](../build/verify/e2e_run4.log)（`list has title? True`；banner「已收下这条链接。」） | 通过：新增后立即出现在列表，状态栏为飞行模式（离线） |
| 03 打开详情 | 点击列表行 | [e2e_03_detail.png](../build/verify/e2e_03_detail.png)、[e2e_03_detail.xml](../build/verify/e2e_03_detail.xml)（详情含标题、URL、`标题`/`保存标题`、`标签（逗号分隔）`/`保存标签`、`移动到`/`根目录`） | 通过：详情由 Room 观察打开 |
| 04 整理-改标题 | 编辑详情标题并 `保存标题` | [e2e_04_title_edited.png](../build/verify/e2e_04_title_edited.png)、[e2e_run4.log](../build/verify/e2e_run4.log)（`edited? True`；反馈「标题已更新」） | 通过：标题变为 `E2E-Offline-edit` 并在列表刷新 |
| 05 整理-移动/加标签 | 详情内 `根目录`（无自建文件夹，仅有根级）/ `标签` | 说明见 LIM-1；标签保存反馈「标签已更新」曾出现（[e2e_run3.log](../build/verify/e2e_run3.log) `tags? True`） | 部分：无自建文件夹故移动仅根级；标签受无头底栏重排影响未稳定复现（见 LIM-1），能力由设备集成用例覆盖 |
| 06 删除→回收站 | 详情内 `移入回收站` | 见 LIM-1（adb 无头驱动 bottom-sheet 未稳定命中） | 已由 `CollectionRoomIntegrationTest`（真实 Room+Compose）覆盖并通过（29/29） |
| 07 恢复 | 回收站 → 详情 `恢复` | 见 LIM-1 | 已由 `CollectionRoomIntegrationTest` 覆盖并通过（29/29） |
| 08 进程重启持久化 | `am force-stop` → `am start` | [e2e_10_after_restart.png](../build/verify/e2e_10_after_restart.png)、[e2e_10_after_restart.xml](../build/verify/e2e_10_after_restart.xml)（重启后列表仍为 `E2E-Offline-edit` + `https://example.com/e2e-offline`） | 通过：杀进程冷启动后数据完整保留 |

> 端到端覆盖确认：离线冷启动、新增→列表、详情、编辑、跨进程重启持久化均在真实 app-debug.apk + 飞行模式（离线）下由 adb 驱动完成并留证；删除→回收站→恢复的真实 Room/SQLite 事务与 Compose UI 行为由设备集成测试 `CollectionRoomIntegrationTest.realRoomDrivesCreateSelectEditDeleteRestore` 在 API 36 模拟器上通过（见 §2.3 的 29/29 结果）。

---

## 5. 既有设备集成测试覆盖（与 7.7 对齐）

`connectedDebugAndroidTest`（API 36 全绿 29/29）覆盖真实 Room/SQLite 与 Compose UI：

- `LibraryRepositoryInstrumentedTest`：新增→查重 `Existing`→幂等重放→同 ID 异命令冲突→失败零收据/零半成品→编辑/移动/标签→文件夹树/防环→删文件夹成员上移→恢复（有效保留/无效落根）→回收站筛选→彻底删除（Tombstone+Journal）→30 天到期清理→outbox 仅授权本地写且远端无回声。
- `FlowPageDatabaseInstrumentedTest` / `DatabaseMigrationTest`：唯一约束（URL/nameKey/同父名含软删）、双向关联级联、根级 parentKey 映射、v1 schema 重建。
- `CollectionRoomIntegrationTest`：真实 Room 驱动 新增→列表→详情→改标题→`移入回收站`→恢复，验证 Flow 自动刷新与详情腾空。
- `CollectionScreenStateTest` / `FlowPageAppNavigationTest` / `ExampleComposeUiTest`：Compose 语义状态与目的地导航/系统返回。

---

## 6. 复跑命令汇总

```bash
# 设备集成（推荐在受支持 API 的模拟器/真机执行，见 DEF-1）
./gradlew :app:connectedDebugAndroidTest
# 端到端（见 §2.4 与 build/verify/e2e.py）
```

---

## 7. 缺陷闭环记录

| ID | 类型 | 描述 | 处理 |
|---|---|---|---|
| DEF-1 | 环境/工具（交成员A） | `Pixel_10` AVD 系统镜像为 **android-37.2（API 37）**；当前 Espresso（经 `ui-test-junit4` 引入）在 `Espresso.onIdle` 反射调用 `android.hardware.input.InputManager.getInstance()`，该方法在 API 37 已被移除，导致 Pixel_10 上所有经 Espresso 的 Compose UI 用例（9 个）失败：`NoSuchMethodException: InputManager.getInstance []`。真实 Room/DB 用例不受影响（20/20 通过）。 | 建议：将标准 `Pixel_10` AVD 的 system image 固定到受支持 API（≤ API 36 的手机镜像），或将 Espresso/AndroidX Test 升级到支持 API 37 的版本；修复后重跑 `./gradlew :app:connectedDebugAndroidTest`（Pixel_10）。证据：[connected_androidtest.log](../build/verify/connected_androidtest.log)。 |
| OBS-1 | 测试健壮性（成员B 已修） | `CollectionRoomIntegrationTest` 假设同一 URL 仅一个可见节点；在平板双栏布局下 URL 同时出现在列表行与详情，`onNodeWithText(url)` 报「found 2 nodes」。 | 已改为 `onAllNodesWithText(url)[0].assertIsDisplayed()`（`androidTest` 属质量维护范围，非生产代码），兼容响应式双栏；修复前后对照 [connected_tablet.log](../build/verify/connected_tablet.log)（1 失败）→ [connected_tablet_final.log](../build/verify/connected_tablet_final.log)（0 失败）。 |
| LIM-1 | 自动化限制（非产品缺陷） | adb 无头驱动底部详情弹层（bottom-sheet）的 `移入回收站` / `恢复` 在下拉弹层 + Snackbar 重排下命中不稳，未能在 adb 层稳定复现删除/恢复全链。 | 该类行为已由真实 Room+Compose 的 `CollectionRoomIntegrationTest` 覆盖并在 API 36 通过（29/29）。后续可用 UI Automator 语义定位/滚动辅助，或为关键节点启用 `testTagsAsResourceId` 提升脚本稳定性。 |

---

## 8. 结论

**PASS（离线竖切，foundation M1）。**

- 设备集成测试在真实模拟器（API 36）**29/29 通过**，覆盖真实 Room/SQLite、事务、幂等、删除→恢复、迁移与 Compose UI/导航。
- 真实 `app-debug.apk` 在 **Pixel_10（API 37）飞行模式离线**下完成冷启动→新增→列表→详情→改标题→杀进程重启持久化，截图与 UI 层级留证。
- 唯一遗留为**环境/工具**阻塞 DEF-1（Pixel_10 API 37 与当前 Espresso 不兼容，阻塞在该 AVD 上跑 UI 自动化），已定位根因并给成员A 修复建议；不影响 M1 离线竖切的功能验收结论。OBS-1 已由成员B 修复。

---

## 9. 文档自检

- **全量 Markdown 内链检查**：本文件所有相对链接（`build.md`、`testing.md`、`lifecycle.md`、`local-data-write.md`、`dependency-baseline.md`、`../../openspec/.../tasks.md`，以及 `../build/verify/` 下的截图/XML/日志）逐一确认目标存在，无死链。
- **禁用词 grep**：对正文与命令执行平台术语扫描，仅描述 Android 独立应用（Kotlin / Jetpack Compose / Room / DataStore / OkHttp / Gradle / JUnit4 / Espresso / AndroidX Test），不出现其它移动平台的框架、构建工具、包格式或运行时组件名称；扫描零命中。