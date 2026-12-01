# Tasks

## 1. 提取意图与状态简化

- [x] 1.1 在 `entry/src/main/ets/common/AppState.ets` 用「打开并提取」意图替换隐藏实例状态机：以目标书签 id 标记 `extractPendingBookmarkId` 表达请求，提供 `requestOpenAndExtract(id)` / `isExtractPending(id)` / `finishExtract()`，移除 `headlessRunning`、`headlessGeneration`、`headlessBookmarkId`、`finishHeadlessExtract`、`isHeadlessRunning`；验证方式：`grep -rn "headlessGeneration\|headlessRunning\|headlessBookmarkId\|finishHeadlessExtract" entry/src` 无残留引用，`hvigorw assembleHap` 通过（旧引用未清理会编译失败）。
- [x] 1.2 保留「自动快照关闭不启动」判定：`requestOpenAndExtract` 的调用方在 `snapshotStatus=OFF` 时直接如实提示、不写意图；验证方式：代码审阅确认入口处早退，`hvigorw assembleHap` 通过
- [x] 1.3 收尾本组：`check_ets_files` 与 `hvigorw assembleHap` 通过

## 2. 阅读层「打开并提取」

- [x] 2.1 在 `entry/src/main/ets/components/ReadingShell.ets` 增加「打开并提取」入口：以 BROWSER 模式加载目标书签 URL 并进入阅读层；若当前已在同一 URL 的 BROWSER 态则复用不再重载；验证方式：代码审阅确认复用分支存在，`hvigorw assembleHap` 通过
- [x] 2.2 就绪后自动提取：复用 `entry/src/main/ets/common/WebExtractPlanner.ets` 的轮询/阈值/超时与 `verdictOnExtract`，就绪后在**同一 Web 实例**内提取正文并复用 `writeOutcome`——平台身份一致回填快照并原地阅读，身份不符压入临时阅读页；失败留在 BROWSER 并如实提示；验证方式：代码审阅确认提取走同一 `webController` 与 `writeOutcome`，`hvigorw assembleHap` 通过
- [x] 2.3 提取完成后清除待提取意图标记（`finishExtract`），避免退回详情页再次自动触发；验证方式：代码审阅确认标记在成功/失败两路径均清理，`hvigorw assembleHap` 通过
- [x] 2.4 微博/知乎分流保持不变：微博走 `WeiboDom` 主帖文本 + 平台身份门控，知乎走 HTML 抽取；两者均优先 `applyWebExtract` 回填、身份不符才临时页；`snapshotStatus=OFF` 不启动；验证方式：代码审阅确认一键提取与手动「阅读」同走 `writeOutcome`，`hvigorw assembleHap` 通过；微博文本清洗加固（`cleanWeiboPostText` 去包裹引号、`\n` 字面量转真换行、段落保留、纯引号/标点判空），`LocalUnit.test` 已覆盖。
- [x] 2.5 收尾本组：`check_ets_files` 与 `hvigorw assembleHap` 通过

## 3. 详情页入口接线

- [x] 3.1 在 `entry/src/main/ets/components/DetailContent.ets` 将`startHeadlessExtract` 改为写「打开并提取」意图并打开阅读层；「提取正文」空态 CTA 与操作行两入口仍统一走该路径；验证方式：代码审阅确认两入口同源，`hvigorw assembleHap` 通过
- [x] 3.2 进行中反馈改为读取新的意图标记：`isExtractPending` 驱动「正在翻出正文…」态；验证方式：代码审阅确认 label 仍内联 `Text`、无带参 `@Builder` 残留，`hvigorw assembleHap` 通过
- [x] 3.3 收尾本组：`check_ets_files` 与 `hvigorw assembleHap` 通过

## 4. 移除隐藏实例

- [x] 4.1 从 `entry/src/main/ets/pages/Index.ets` 移除 `HeadlessExtractor` 的条件挂载与 import；验证方式：`grep -n "HeadlessExtractor" entry/src/main/ets/pages/Index.ets` 无命中，`hvigorw assembleHap` 通过
- [x] 4.2 删除 `entry/src/main/ets/components/HeadlessExtractor.ets`；验证方式：`grep -rn "HeadlessExtractor" entry/src` 无残留引用，`hvigorw assembleHap` 通过
- [x] 4.3 更新 `entry/src/main/ets/common/WebExtractPlanner.ets` 头注释为「阅读层可见 Web 的就绪/超时判定」，保留纯函数与既有 `entry/src/test` 覆盖；验证方式：`hvigorw assembleHap` 通过，`entry/src/ohosTest` 相关套件编译通过。
- [x] 4.4 收尾本组：`check_ets_files` 与 `hvigorw assembleHap` 通过

## 5. 文档

- [x] 5.1 更新 `AGENTS.md` 平台链接收笺条的知乎/微博正文补全事实：由「隐藏无头 Web」改为「阅读层可见 Web 会话提取」，说明失败留浏览器、成功后进入阅读态、隐藏实例已移除；验证方式：`grep -n "无头\|HeadlessExtractor\|可见 Web" AGENTS.md` 命中且与 `openspec/changes/headless-extract-visible-session/specs/platform-link/spec.md` 表述一致。
- [x] 5.2 全量内链校对：`grep -rn "HeadlessExtractor" docs/ AGENTS.md openspec/` 无指向已删除组件的活链接（历史 records/adr 记录可保留但需标注为历史）；验证方式：人工核对命中项均为历史快照或外部引用。

## 6. 集成验证（设备端）

- [ ] 6.1 知乎与微博各一条空态书签点「提取正文」：确认进入阅读层加载后自动提取并最终呈现带正文的阅读态，重开书签直接进阅读；验证方式：真机逐项记录，异常采集 hilog（`flowpage` TAG）。
- [ ] 6.2 失败路径：构造访客墙/质询未过或地址漂移，确认留在浏览器态并提示、既有快照不变、手动「阅读」「打开原文」仍可用；验证方式：真机记录界面与 hilog。
- [ ] 6.3 自动快照关闭边界：`snapshotStatus=OFF` 的书签点「提取正文」应即时提示关闭、不打开阅读层提取；验证方式：真机验证并记录。
- [ ] 6.4 全量回归：`hvigorw --mode module -p module=entry@ohosTest -p product=default -p buildMode=debug assembleHap` 构建成功，安装后 `hdc shell aa test -b com.dunodoge.flowpage -m entry_test -s unittest OpenHarmonyTestRunner -s timeout 90000` 全部通过并记录用例总数。

## Workflow follow-up

- 归档后在 `openspec/specs/platform-link/spec.md` 同步「平台正文一键提取」需求文本，并复核 `AGENTS.md` 的易变事实。