# Tasks

## 1. 收笺面板与分享页占位

- [x] 1.1 修改 `entry/src/main/ets/components/InboxSheet.ets` 的 672 行与 712 行两处标题输入框占位（原「标题（可留空，稍后自动补全）」，改为「标题（可选）」），并验证 `grep -n "稍后自动补全" entry/src/main/ets/components/InboxSheet.ets` 无输出
- [x] 1.2 修改 `entry/src/main/ets/pages/SharePage.ets` 的标题占位（原「标题（可留空）」，改为「标题（可选）」），并验证全仓库 `grep -n "标题（可留空" entry/src/main/ets` 无输出
- [x] 1.3 本组收尾：`check_ets_files` 与 `hvigorw assembleHap` 均通过

## 2. 详情页与阅读层的空态、占位

- [x] 2.1 修改 `entry/src/main/ets/components/DetailContent.ets`：编辑态去掉摘录框「留下一句。」与备注框「为什么收下它？」占位（字段标签已承担），摘录空态改为「还没有摘录。点「编辑」添加。」，并验证 `grep -n "留下一句\|为什么收下它\|让你停下来" entry/src/main/ets` 无输出
- [x] 2.2 修改 `entry/src/main/ets/components/DetailContent.ets` `EmptyDetail`：删除「左边收着的链接，会在这里展开。」节点，保留「选一笺」，并验证该串全仓库无残留
- [x] 2.3 修改 `entry/src/main/ets/components/ReaderView.ets` `EmptyBody`：删除「可以试试在浏览器里看。」与 `${平台}需要在浏览器里打开后提取正文。」两句引导，删除随之无引用的私有方法 `webExtractPlatformName()`，并清理失去引用的 import（以 `check_ets_files` 无未使用/缺失报错为准）
- [x] 2.4 本组收尾：`check_ets_files` 与 `hvigorw assembleHap` 均通过

## 3. 主页空态与搜索占位

- [x] 3.1 修改 `entry/src/main/ets/components/StreamHome.ets`：`emptyHint()` 默认分支返回空串、搜索分支改为「换个词试试。」（回收站分支「删掉的笺会在这里留 30 天。」原样保留），`EmptyView` 对 `emptyHint().length > 0` 条件渲染提示句；验证空库 / 搜索无结果 / 回收站三态文案符合 `openspec/changes/ui-copy-trim/specs/ui-copy/spec.md`
- [x] 3.2 修改 `entry/src/main/ets/components/StreamHome.ets` 搜索框占位为「搜索标题、域名或正文」，并验证全仓库无「搜索标题、域名或摘录」残留
- [x] 3.3 本组收尾：`check_ets_files` 与 `hvigorw assembleHap` 均通过

## 4. 设置页、同步页与标签页文案

- [x] 4.1 修改 `entry/src/main/ets/pages/SettingsPage.ets`：「阅读时加载图片」说明改为「正文图片只存本机，可离线查看。」，「首次分享时自动创建平台文件夹」说明改为「B站/知乎/公众号/小红书/抖音的链接会放进对应文件夹。」
- [x] 4.2 修改 `entry/src/main/ets/pages/SyncPage.ets` 四句：删「本地数据库是唯一事实源。」；正文快照说明改为「正文快照会上传远端、占远端存储，换设备可取回；阅读位置只在本机。」；凭据说明改为「账号密码只留在本机；正式使用请走 HTTPS。」；冲突说明改为「两端都改过同一笺时采用远端版本；被覆盖的本地版本留在这里可恢复。」
- [x] 4.3 修改 `entry/src/main/ets/pages/TagsPage.ets` 标签空态副句为「收笺时填写标签即可。」，并验证「标签只来自你的手」全仓库无残留
- [x] 4.4 红线复核：`SettingsPage.ets` 的「云端保留，下次同步会恢复」与清空弹窗正文、`SettingsPage.ets` 的不读取其他浏览器书签数据库声明、`SyncPage.ets` 的「数据只在这台设备上。」与「支持坚果云、群晖、Alist 等。建议使用应用密码。」、`SyncPage.ets` 的冲突记录、`StreamHome.ets` 的回收站保留期「删掉的笺会在这里留 30 天。」、`ReaderView.ets` 的「关闭后不会保存到书笺」仍存在（grep 命中）
- [x] 4.5 本组收尾：`check_ets_files` 与 `hvigorw assembleHap` 均通过

## 5. 门禁与验收

- [x] 5.1 `codelinter -c code-linter.json5` 已跑：无新增 error（本机 baseline 为 87 个既有 `@typescript-eslint/await-thenable` + 2 warn + 1 suggestion，与本次改动行 0 重叠）
- [x] 5.2 真机验证：用 `flowpage-debug.p7b` + `deveco-debug` 证书在 `build-profile.json5`（gitignore）配置签名后 `hvigorw assembleHap` 产出 `entry-default-signed.hap`，`hdc install -r` 成功并启动；真机确认标签空态「还没有标签 / 收笺时填写标签即可。」与设置页新文案「正文图片只存本机，可离线查看。」「B站/知乎/公众号/小红书/抖音的链接会放进对应文件夹。」
- [x] 5.3 `openspec validate ui-copy-trim` 通过（Change 'ui-copy-trim' is valid）

## Workflow follow-up

- 归档前按项目评审要求自查；归档后把影响速查事实的结论吸收进 `AGENTS.md`（如有）。