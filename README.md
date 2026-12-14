# 流笺 FlowPage

把散落在浏览器、聊天和剪贴板里的链接收进一册可离线、可搜索、可同步的「笺」。

FlowPage 是一款本地优先的 HarmonyOS 链接收笺应用：数据先落在本机 RDB，WebDAV 只负责在设备之间增量同步；
没有账号体系，也不依赖云端即可使用。支持手机、平板与 2in1。

## 功能

- **收笺**：手动输入、粘贴板识别、系统分享扩展、浏览器 HTML 书签导入。
- **整理**：标签、未读/星标/归档/回收站、全文搜索（标题、域名、描述、摘录、备注、标签）。
- **阅读**：抓取标题/摘要/站点/图标，保存含链接区间的结构化正文快照；正文、摘录、备注三态阅读与编辑，
  字号/行距/段距可调；专注阅读支持搜索/目录/进度/摘录，正文链接可在阅读模式中逐层打开。
- **浏览**：单标签应用内浏览器，可编辑地址、前进/后退/刷新，并可在「网页 / 阅读」间切换；链接页默认临时阅读，
  可手动收笺。
- **同步**：标准 WebDAV（坚果云、群晖、Alist 等），按 ETag 增量、LWW 合并、墓碑删除，凭据经 HUKS 加密后落盘；
  正文快照不上传。
- **系统能力**：`flowpage://bookmark/{id}` 深链、应用接续、系统分享面板、2×2「今日笺」与 2×4「最近」服务卡片。
- **一多**：手机单栏、平板两栏、2in1 三栏；米白纸感黑白主题，支持跟随系统/浅色/深色。

## 技术架构

- **状态**：ArkTS + ArkUI 状态管理 V2（`@ObservedV2` / `@Trace` / `@ComponentV2`），单 HAP、无第三方运行时依赖。
- **数据**：RDB `flowpage.db`（8 表 + 10 索引）是唯一事实源；`FlowRepository` 单例是 UI 的唯一写入口，写入后统一刷新界面与桌面卡片。
- **同步**：标准 WebDAV，按 ETag 增量、LWW 合并、墓碑防复活；凭据经 HUKS 加密落盘，正文快照默认不上传。
- **阅读**：服务端只取 HTML，正文抽取与搜索在 taskpool 执行；快照是带链接区间的结构化文本，支持图片与视频块。
- **一多**：基于 700 / 1000vp 断点切换单栏、两栏、三栏，同一套组件在手机、平板、2in1 上复用。

## 构建与运行

环境要求：HarmonyOS SDK API 26、hvigor ≥ 7.26.8（DevEco Studio 自带）。

```bash
ohpm install
cp build-profile.template.json5 build-profile.json5
# 在 DevEco Studio 中打开工程，File > Project Structure > Signing Configs 配置签名
hvigorw assembleHap
```

产物位于 `entry/build/default/outputs/default/entry-default-signed.hap`。`build-profile.json5`
含本机签名材料，已被 `.gitignore` 排除，请勿提交。完整构建与设备端测试步骤见
[docs/wiki/05-build-and-run.md](docs/wiki/05-build-and-run.md)。

## 测试

设备端用例位于 `entry/src/ohosTest`（hypium，26 个套件 / 368 个用例），覆盖数据层、同步、
平台链接识别、动效规划与断点布局等核心逻辑；运行命令见
[docs/wiki/05-build-and-run.md](docs/wiki/05-build-and-run.md)。

## 文档

- [docs/wiki/](docs/wiki/README.md)：分层 Code Wiki（架构、UI、数据、同步、构建运行）
- [docs/README.md](docs/README.md)：产品与设计文档索引
- [AGENTS.md](AGENTS.md)：工程约定与构建注意事项

## 开源协议

本项目基于 [Apache License 2.0](LICENSE) 开源。
