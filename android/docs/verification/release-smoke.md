# §12.7 签名 APK/AAB 冒烟与哈希记录

> 设备：`Pixel Tablet`（AVD，emulator-5554，本轮以 `-gpu swiftshader_indirect` 重启以保证 UI 交互可用）/
> Android **16** / API **36** / 签名 **release** 构建（本地 `keystore.properties`，gitignored）。平台：仅 Android。
> 口径：真实 adb intent + UIAutomator 驱动；**每步如实记 PASS/FAIL**，交互受限/未到达的步骤标 FAIL/待真机，不伪装。
> 截图（adb pull 持久化，`build/` 不入库）：`android/build/verify/release-smoke/fp-smoke/`。

## 1. 产物与哈希（本次权威产物，唯一口径）

| 产物 | 路径 | 大小 | sha256 |
|---|---|---|---|
| 签名 APK | `app/build/outputs/apk/release/app-release.apk` | **14,641,000 B** | `931bd165a38eae9c7731cc8539153721e71eb62156cdec23ce9a9cadbe468425` |
| AAB | `app/build/outputs/bundle/release/app-release.aab` | **18,831,209 B** | `72601f32f70c3ac122078c67e5ddd01063c85c7559edbc0e4155e3e6aaedf8d6` |

> **跨产物口径修正**：以上 `931bd165…/14,641,000B` 为 §12.7 本次冒烟所用**唯一产物**。`release.md §5.1` 中的
> `6dcf7b30…/1,688,520B`（AAB `c62b8d1d…`）是**更早的构建**，与本产物**不是同一 APK**，不能作为本次冒烟的证据；
> 本次一切结论仅基于 `931bd165…`。`release.md §6` 已更新为当前产物哈希/大小并注明该区分。

## 2. 安装 / 启动（真实，签名 APK `931bd165…`）

| 步骤 | 结果 |
|---|---|
| `adb uninstall com.dunodoge.flowpage` 后 `adb install -r app-release.apk` | **Success** |
| 冷启动 `am start -W -n com.dunodoge.flowpage/.app.MainActivity` | **Status ok / TotalTime 1889ms** |
| 收笺 `am start -a SEND -t text/plain --es …TEXT 'https://example.com/smoke-1' -n …MainActivity` | **Status ok / TotalTime 1253ms** |
| 崩溃 `logcat -b crash` | 无 `com.dunodoge` FATAL |

## 3. 逐步骤冒烟（PASS/FAIL + 截图/dump）

| # | 步骤 | 结果 | 证据 |
|---|---|---|---|
| 1 | 冷启动→主页 | **PASS** | `01_home.png` / `01_home.xml`：`流笺 / 0 条 / 收笺 / 搜索 / 排序：最新 / 还没有收藏 … / 笺流 / 标签 / 同步` |
| 2 | 收笺预览（确认前零写入） | **PASS** | `02_intake.png` / `02_intake.xml`：`识别 1 个链接 · 有效 1 · 无效 0 / 预填 https://example.com/smoke-1 / 确认后才会保存到本地库；取消不会写入任何内容 / 确认收下` |
| 3 | **收笺完整确认→落库** | **PASS** | `03_after_confirm.png` / `03_after_confirm.xml`：点「确认收下」后 `收下完成 / 新增 1 · 已存在 0 · 无效 0 · 失败 0（共 1）/ 已保存条目 / example.com / https://example.com/smoke-1` → **落库计数=1** |
| 4 | 设置页（迁移/排序/阅读/同步 宿主） | **PASS** | `05_settings.png` / `05_settings.xml`：`设置 / 深色主题 / 导入书签文件（HTML/JSON）/ 导出书签（HTML/JSON）/ 排序(最新/最早/标题A–Z/域名) / 阅读·字体大小 / 笺流 / 标签 / 同步` |
| 5 | 前台同步页（未配置 WebDAV） | **PASS** | `09_sync.png` / `09_sync.xml`：`连接：未连接 / 最近同步：尚未同步 / 最近结果：无 / 未配置同步 / 立即同步 / 同步配置（坚果云 WebDAV）/ 服务地址 / 账号 / 应用密码 / 验证并保存 / 传输经 HTTPS…` |
| 6 | 阅读（打开该书签→详情/正文） | **FAIL（未到达）** | 脚本在收笺完成浮层点 `example.com` 命中浮层内条目，未进入详情/阅读层（截图与收笺页一致）；既有 `ReaderScreenTest`/`ReaderAccessibilityPerfTest` 覆盖，真实阅读入口待真机交互复核 |
| 7 | 整理（已读/星标/移动/删除） | **FAIL（未到达）** | 依赖详情页，未进入；既有 `DetailWriteInstrumentedTest`/`TagManagementInstrumentedTest`/`DeletionGroup*InstrumentedTest` 覆盖 |
| 8 | 迁移（导出 HTML/JSON 预览） | **FAIL（入口可见，预览未打开）** | 设置页「导出书签（HTML/JSON）」入口可见（#4）；实际导出预览未打开；既有 `ExportShareInstrumentedTest`（写成功/RangeChanged 失败）覆盖；真实 SAF 保存目标**待真机** |
| 9 | 诊断页 | **FAIL（仅静态门禁级，页面未采集）** | `verifyNoSensitiveDiagnostics` PASS + 既有 `DiagnosticsCanaryTest`（静态/门禁级，**非页面冒烟**）；本轮未到达诊断页 |
| 10 | 清理 / 数据控制页 | **FAIL（页面未采集）** | 既有 `LocalDataWiperInstrumentedTest`（数量/不可恢复/断同步/WipeJournal）覆盖；本轮未到达该页 |

> 结论：本轮以真实 adb/UIAutomator 驱动，**冷启动 / 收笺预览 / 收笺完整确认落库 / 设置页 / 前台同步页 PASS**；
> 阅读、整理、迁移导出预览、诊断页、清理页在本轮 UI 驱动中**未到达或未打开**，如实记 FAIL（不伪装）。
> 逐项功能正确性由既有设备套件覆盖，真实设备交互（详情/阅读/SAF/分享目标）**待真机**。

## 4. 签名后一致性 / 无回归

- 冷启动、收笺、设置页、同步页文案与已验收 Debug 行为一致；release 无 fake/后门/占位入口（`verifyReleaseNoDebugArtifacts` + `verifyReleaseFeatureGating` PASS）。
- Release 组装/许可/签名/敏感诊断/无 fake/四组门控六门禁全 PASS（§6），本产物 `931bd165…` 与构建一致，无签名后回归。

## 5. 远端默认删除 = 0、阅读位置同步 = 0

- 阅读位置存本机 `flowpage_reader`（本机专属，不同步）→ release 无相关远端写。
- 前台同步页显示 `连接：未连接 / 未配置同步`（本轮未配置 WebDAV）→ 同步引擎无请求 → **无远端写/删除**。
- 口径：架构默认（快照同步默认关、阅读位置本机、同步需用户显式配置连接）+ 本轮“未连接/未配置”实测页面；
  非对真实 WebDAV 服务抓包（无服务端），如实说明。

## 6. Release 门禁真实数字（复跑）

- `:app:lintRelease` → **0 errors, 18 warnings**。
- `:app:testReleaseUnitTest` → **785 tests / 0 failures / 0 errors / 0 skipped**。
- `:app:assembleRelease` / `:app:bundleRelease` → **BUILD SUCCESSFUL**。
- `verifyReleaseCompliance` → **PASSED**（`verifyDependencyLicenses` 185 / `verifyReleaseSigning` apksigner 0 且非 Debug / `verifyNoSensitiveDiagnostics` / `verifyReleaseNoDebugArtifacts` / `verifyReleaseFeatureGating` release=[INTAKE,LIBRARY,READER,TRANSFER]）。

## 7. 截图证据表（adb pull 持久目录 `android/build/verify/release-smoke/fp-smoke/`，`build/` 不入库）

| 文件 | 字节 | PNG 有效 | 用途 |
|---|---|---|---|
| `01_home.png` | 103,768 | ✅ `89 50 4E 47` | 冷启动→主页 |
| `02_intake.png` | 94,086 | ✅ | 收笺预览（确认前零写入） |
| `03_after_confirm.png` | 108,132 | ✅（重截修复，原 0 字节已替换） | 收笺确认→落库完成页 |
| `05_settings.png` | 174,733 | ✅（重截修复，原 0 字节已替换） | 设置页（迁移/同步/诊断宿主） |
| `09_sync.png` | 147,166 | ✅ | 前台同步页（未连接/未配置） |

> 对应 uiautomator dump 文本（`*.xml`）为该页“已到达”的文本证据。**修正记录**：`03_after_confirm.png` 与
> `05_settings.png` 早前捕获为 **0 字节**（screencap 失败、曾误记 PASS）；本轮已可靠重截（先确认页面在屏 → `screencap -p`
> → 校验字节 > 0 且 PNG 头 `89 50 4E 47 0D 0A 1A 0A`）替换为有效 **108,132 / 174,733** 字节 png。全部 5 张 png 均非 0 且为 PNG。

## 8. 已知限制 / 未验证项（如实）

- 本轮仅 emulator（`-gpu swiftshader_indirect`）；真实 KVM/GPU 硬件与正式渠道安装未覆盖。
- 阅读详情/正文、整理操作、导出预览的**端到端 UI 交互在本轮未到达**（点击命中收笺完成浮层），记 FAIL；由既有设备套件覆盖，**待真机**交互复核。
- **真实 chooser 分享目标、真实 SAF 文件选择器、真实 WebDAV 远端行为 = 待真机（N）**。
- 诊断页、清理（数据控制）页本轮未采集，分别以静态门禁 `verifyNoSensitiveDiagnostics` 与既有 `LocalDataWiperInstrumentedTest` 覆盖，标“门禁/套件级、非页面冒烟”。
- 签名用本地 `keystore.properties`（gitignored，`CN=FlowPage Local Release`）；正式发布须 Owner 正式密钥替换。- **待真机 §13.2 遗留（签名产物完整端到端冒烟）**：阅读(详情/正文) / 整理(已读·星标·移动·删除) / 迁移导出预览 / 诊断页 /
  清理(数据控制)页 / **真实 chooser 分享目标** / **真实 SAF 选择器** / **真实 WebDAV 同步** —— 本轮 emulator UI 自动化**未到达**，
  明确列为 **待真机 §13.2 遗留**，**不以既有 Debug 设备套件冒充签名产物冒烟**（既有套件仅证明 Debug 行为，不等价于签名产物端到端）。
---

## 9. 真机签名产物端到端 UI 冒烟（HUAWEI ART-AL00x / Android10 / API29，2026-12-26，B2）

> 本节为 **真机** 对**签名 release 产物**的完整端到端 UI 冒烟（§12.7 待真机遗留的落地），落地 §2–§3 中 emulator 未到达项。
> 设备：**HUAWEI ART-AL00x**（真实硬件 GPU）/ Android **10** / **API 29**；驱动：真实 `adb` intent + UIAutomator；
> 收笺走 SEND intent 预填（未用软键盘，规避中文输入法拦截）。截图全部 `adb pull` 到
> `android/build/verify/release-smoke/fp-smoke/` 并逐一校验**非 0 字节 + PNG 头 `89 50 4E 47`**（见 §9.5）；`build/` 不入库。

### 9.1 产物与哈希（本次真机冒烟口径，唯一）

| 产物 | 路径 | 大小 | sha256 |
|---|---|---|---|
| 签名 release APK | `app/build/outputs/apk/release/app-release.apk` | **14,641,000 B** | `77370a27fdbd4534fb4172bb0ae320d48de7eb5eecc19d8929576f4adc9cf96c` |

> 该产物为**分享缺陷修复后**重建（见 §9.4），签名 `CN=FlowPage Local Release`（`verifyReleaseSigning` 经 apksigner 验证非 Debug，
> 证书 SHA-256 digest `9bb8dabb…f145b`）。与 §1 的 `931bd165…` 为**不同构建**，不可混用。

### 9.2 安装 / 启动

- `adb uninstall com.dunodoge.flowpage.test` + `com.dunodoge.flowpage`（debug）→ `pm install -r app-release.apk`；
  华为 EMUI 多级安装确认页（「继续安装」/「安全提示 · 应用备案状态未知」）自动化点击后 `inst.log=Success`。
- release 无 `DEBUGGABLE` flag（`dumpsys package com.dunodoge.flowpage` 确认）。
- 冷启动 `am start -W -n com.dunodoge.flowpage/.app.MainActivity` → `Status ok / LaunchState COLD / TotalTime 771ms`。

### 9.3 逐步骤冒烟（真机 PASS/FAIL）

| # | 步骤 | 结果 | 截图 / dump 文本证据 |
|---|---|---|---|
| 1 | 冷启动→主页 | **PASS** | `01_home.png`（78,252B）：`流笺 / 0 条 / 收笺 / 搜索 / 排序：最新 / 还没有收藏 / 笺流·标签·同步·设置` |
| 2 | 收笺预览（确认前零写入） | **PASS** | `02_intake.png`（76,604B）：`识别 1 个链接·有效 1·无效 0 / 预填 https://example.com/smoke-release-1 / 确认收下` |
| 3 | 收笺完整确认→落库 | **PASS** | `03_after_confirm.png`（90,764B）：`收下完成 / 新增 1·已存在 0·无效 0·失败 0（共 1）/ 已保存条目` → 计数=1 |
| 3b | 同 URL 再收→去重 | **PASS** | `04_list.png`（84,696B）：`其中 1 个已在库中 / 已在库中·根目录`（去重命中，非重复写入） |
| 4 | 列表落库可见 | **PASS** | `05_list.png`（68,218B）：`1 条 / example.com / https://example.com/smoke-release-1` |
| 5 | 打开书签→详情 | **PASS** | `06_reader.png`（72,564B）：详情 sheet（阅读正文/分享/标题/文件夹/标签/标记已读/星标/归档/移入回收站） |
| 6 | 进入**阅读层**（正文） | **PASS** | `07_reader.png`（52,037B）：沉浸阅读层（返回/example.com/分享）；因 `example.com/smoke-release-1` 抓取失败显示「还没有本地正文 / 打开原文」——**阅读层入口可达**，正文抓取失败如实 |
| 7a | 整理·**标记已读** | **PASS** | `09_markread.png`（74,151B）：`已更新` + 按钮变「标记未读」；抽屉「未读」计数 1→0 |
| 7b | 整理·**新建文件夹 + 移动** | **PASS** | `10b_drawer.png`(64,759B) / `13b_folder_created.png`(66,213B) / `16_moved.png`(73,180B)：新建 `SmokeFolder` → 详情 `文件夹：SmokeFolder / ✓ SmokeFolder` + `已保存` |
| 7c | 整理·**删除（移入回收站）** | **PASS** | `32_trash_confirm.png`(84,978B)：`已移入回收站` + 列表 0 条；`33_recycle.png`(66,933B)：抽屉「回收站=1」 |
| 8 | 迁移·**导出预览** | **PASS** | `19_export.png`（92,861B）：`导出书签 / 格式 HTML/JSON / 书签 1·文件夹 1·标签 0 / 文件名 flowpage-bookmarks-20261226.html / 生成文件` |
| 9 | 迁移·**真实 SAF**（创建文件） | **PASS** | `20_saf.png`（47,332B）：系统 `com.android.documentsui.picker.PickActivity`「下载内容」选择器、预填文件名、保存按钮 |
| 9b | SAF **取消零写入** | **PASS** | `21_after_saf_cancel.png`（103,094B）：「已取消保存，未写入任何内容」；`/sdcard/Download/` 取消前后目录**完全一致**（无新 html） |
| 10 | 清理·**数据控制页** | **PASS** | `23_datactl.png`（118,314B）：`数据控制 / 清理缓存（可重建）/ 清空全部本机数据 / 查看将清空的内容` |
| 10b | 清理缓存执行 | **PASS** | `25_clearcache_done.png`（155,847B）：`已清理图片缓存 0 项、临时文件 0 项；收藏…均保留` |
| 10c | 清空预览（不执行） | **PASS** | `26b_wipe_preview.png`（179,342B）：`同步连接 0 / 同步凭据 0 / 收藏与关系数据 1 / 正文快照 0 / 图片缓存 0` |
| 11 | 诊断页 | **N（无用户可达入口）** | 真机设置页 / 资料库抽屉 / 数据控制页均无「诊断」入口；诊断能力以静态门禁 `verifyNoSensitiveDiagnostics` 覆盖（非页面冒烟），如实标 N |

> 结论：签名 release 产物在真机上**冷启动 / 收笺落库 / 阅读层入口 / 整理三动作（已读·移动·删除）/ 迁移导出预览 / 真实 SAF /
> 数据控制（清理缓存·清空预览）全部 PASS**；诊断页无用户可达页面入口，以静态门禁覆盖并标 N。

### 9.4 缺陷修复：真机分享启动失败（BLOCKER）

- **现象（修复前）**：真机点分享预览「分享」→ `share.error`「无法拉起系统分享：分享启动失败。」（`28b_realchooser.png`）。
- **根因**：`AndroidShareLauncher` 持 `applicationContext`（`AppContainer.kt` 的 `AndroidShareLauncher(applicationContext)`），
  调 `context.startActivity(chooser)` **缺 `FLAG_ACTIVITY_NEW_TASK`**，Android 抛「outside of an Activity context requires the
  FLAG_ACTIVITY_NEW_TASK flag」，被 `catch(Exception)` 归为启动失败。**非设备问题**：`shell am start -a SEND -t text/plain`
  可拉起系统 chooser（`HwResolverActivity`），证明分享目标存在。
- **修复**：`feature/transfer/ShareSheet.kt` 的 `AndroidShareLauncher.share` 给 chooser 加 `Intent.FLAG_ACTIVITY_NEW_TASK`（改动生产代码）。
- **修复后验证（PASS）**：`29_share_fixed_chooser.png`（81,247B）——应用内提示「已打开系统分享面板（由系统应用完成，未确认结果）」，
  下方真实系统「分享方式」面板列出真实目标：**Omni Notes、流笺 (FlowPage)、文件管理（保存至云空间）、备忘录**（focus=`android/com.android.internal.app.ChooserActivity`）。
- Release 门禁已随修复重建（`assembleRelease` 新产物 `77370a27…`）并全门禁 PASS（§9.6）。

### 9.5 截图证据表（`android/build/verify/release-smoke/fp-smoke/`，全部 adb pull + PNG 校验）

本次真机冒烟 png 全部有效（非 0 字节、头 `89 50 4E 47`），字节数：`01_home`=78,252 / `02_intake`=76,604 / `03_after_confirm`=90,764 /
`04_list`=84,696 / `05_list`=68,218 / `06_reader`=72,564 / `07_reader`=52,037 / `08_detail_back`=72,378 / `09_markread`=74,151 /
`10b_drawer`=64,759 / `11_newfolder`=71,308 / `12_newfolder_filled`=102,949 / `13b_folder_created`=66,213 / `14_list2`=67,823 /
`15_detail_folders`=74,107 / `16_moved`=73,180 / `17_after_detail`=68,392 / `18_settings`=132,173 / `19_export`=92,861 / `20_saf`=47,332 /
`21_after_saf_cancel`=103,094 / `22_settings_bottom`=113,667 / `23_datactl`=118,314 / `24_clearcache`=128,213 / `25_clearcache_done`=155,847 /
`26b_wipe_preview`=179,342 / `27_detail_ready`=75,589 / `28_chooser`=36,364（应用内预览）/ `28b_realchooser`=37,625（修复前失败）/
`29_share_fixed_chooser`=81,247（修复后真实 chooser）/ `30b_after_share`=75,601 / `31_detail_bottom`=75,225 / `32_trash_confirm`=84,978 / `33_recycle`=66,933。

### 9.6 Release 门禁真实数字（修复后复跑）

- `:app:assembleRelease` + `:app:testReleaseUnitTest` → **BUILD SUCCESSFUL**；release 单测 **792 tests / 0 failures / 0 errors / 1 skipped**（127 xml）。
- `:app:lintRelease` → **0 errors, 18 warnings**。
- `:app:verifyReleaseCompliance` → **PASSED**：`verifyDependencyLicenses`（185 依赖）/ `verifyNoSensitiveDiagnostics` / `verifyReleaseFeatureGating`
  release=[INTAKE,LIBRARY,READER,TRANSFER] / `verifyReleaseNoDebugArtifacts` / `verifyReleaseSigning`（apksigner 非 Debug、证书 `CN=FlowPage Local Release`）。
  > 注：`verifyReleaseSigning` 内部 spawn `apksigner.bat` 读 `JAVA_HOME`；git-bash 下用 Unix 风格 `JAVA_HOME` 运行会报 apksigner invalid directory，
  > 改用 Windows 风格 `JAVA_HOME=C:/Program Files/Android/Android Studio/jbr`（PowerShell 下 `gradlew.bat`）即 PASS——**环境问题，非产品缺陷**。

### 9.7 未验证 / 环境限制（如实）

- **诊断页**：无用户可达 UI 入口（静态门禁覆盖，标 N）。
- **真实 WebDAV 同步端到端**：本任务不涉及（无需坚果云凭据），另见 [sync-acceptance.md](sync-acceptance.md)。
- **视频播放 / 音频退后台**：本次验收库未创建视频书签或卡片（仅 example.com），未自动化，标 N（见 [system-compatibility.md](system-compatibility.md)）。
- 安装在华为 EMUI 多级确认页下自动化点击完成，非静默安装。