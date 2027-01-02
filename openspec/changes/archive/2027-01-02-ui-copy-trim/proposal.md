# Proposal

## Why

界面上还有一批「按钮/字段名旁再补一句」的重复说明与带开发术语的长句（如输入框占位「标题（可留空，稍后自动补全）」、同步页「本地数据库是唯一事实源」「凭据保存在应用沙箱内」），与 `ui-ux-10-rules.md` 第 2 条（删掉重复按钮或字段名称的说明文字）、第 4 条（文案说人话）相悖，也拉低了列表与设置页的信息密度。

## What Changes

- 删减 10 处重复或无信息量的说明文字：占位符（收笺面板/分享页标题占位、详情编辑摘录与备注占位）、空态副句（主页空库/搜索无结果、详情空态、标签空态）、阅读空态里的两句重复引导。
- 把 8 处长句或开发术语改写为面向用户的白话：同步页四句（事实源、正文快照说明、凭据说明、冲突说明）、设置页图片说明与平台文件夹说明、详情摘录空态、搜索占位补上「正文」。
- 保留 `ui-copy` 既定红线的功能性告知：同步上传范围、清空本机数据的云端语义、不读取其他浏览器书签数据库声明、回收站 30 天保留期、临时阅读页不保存、阅读位置只在本机；错误提示、确认弹窗、无障碍文案不动。
- 不涉及数据、接口、交互行为变化，改动仅为字符串字面量。

## Capabilities

### New Capabilities

（无）

### Modified Capabilities

- `ui-copy`：新增「说明文字不重复操作与字段名称」「界面文案不使用实现术语」两条要求；为「功能性告知文案保留」补回收站保留期与临时阅读页的守护场景，为「不展示产品定位式短语」补标签空态场景。既有四句红线不放松。

## Impact

- 受影响代码（仅改字符串字面量）：`entry/src/main/ets/components/InboxSheet.ets`、`DetailContent.ets`、`StreamHome.ets`、`ReaderView.ets`；`entry/src/main/ets/pages/SettingsPage.ets`、`SyncPage.ets`、`TagsPage.ets`、`SharePage.ets`。
- 无新增依赖、无 API 变化、无数据迁移；已确认 `entry/src/ohosTest` 与 `entry/src/test` 无针对这些文案的断言。
- 验收：`check_ets_files` + `hvigorw assembleHap` + `codelinter -c code-linter.json5`，设备可用时安装并截图人工确认。