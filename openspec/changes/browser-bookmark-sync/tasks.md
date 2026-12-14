# Tasks

## 1. 共享身份契约

- [x] 1.1 新增 `contracts/url-key-vectors.json`：覆盖 `normalizeUrl`（补 scheme / host 小写 / 去 fragment / tracking 参数 / query 排序）、六平台 `canonicalize` 与 `platformKeyOf`、以及短链展开后的期望值；验证：App 与扩展两侧测试都只从该文件取向量，用例数一致
- [x] 1.2 新增 `entry/src/ohosTest/ets/test/UrlKeyVectors.test.ets`，读取上述向量断言 `normalizeUrl` / `canonicalize` / `platformKeyOf`，并注册进 `entry/src/ohosTest/ets/test/List.test.ets`；验证：`check_ets_files` + `hvigorw assembleHap` 通过，设备端该套件全绿

## 2. App 侧收敛与字段投影

- [x] 2.1 改 `entry/src/main/ets/repository/FlowRepository.ets` 的 `upsertFromRemote`：下载记录 `url_key` 与本地不同 `id` 记录相同时，按 `updatedAt` LWW 保留胜者、败者写墓碑并落冲突记录，不再因唯一索引使整轮同步失败；验证：新增 `entry/src/ohosTest/ets/test/UrlKeyCollision.test.ets` 断言收敛后仅剩一条、败者墓碑存在、同步报告不误计失败，`check_ets_files` + `hvigorw assembleHap` 通过
- [x] 2.2 在 `upsertFromRemote` 识别 `deviceId` 前缀 `ext:` 的扩展来源记录，对既有条目保留 `readState / starred / archived / tags / note / excerpt / snapshot*`（沿用 `carryLocalFields` 思路扩展）；验证：`entry/src/ohosTest/ets/test/UrlKeyCollision.test.ets` 增补用例断言上行合并后本地阅读态与标签不变，`check_ets_files` + `hvigorw assembleHap` 通过
- [x] 2.3 在 `entry/src/main/ets/core/sync/` 为扩展对端补充必要的纯逻辑（如收敛判定）并把决策写进注释；验证：相关函数被 2.1/2.2 的测试覆盖，`codelinter -c code-linter.json5` 无新增告警

## 3. 扩展工程骨架与传输层

- [x] 3.1 新建 `extension/` MV3 工程（`manifest.json`、后台 service worker、options 页、`npm test`/`npm run build` 脚本），不参与 hvigor 构建；验证：`npm run build` 产出可被 Chrome「加载已解压扩展程序」的 `extension/dist/`
- [x] 3.2 实现 `extension/src/core/webdav` 传输封装：PROPFIND / GET / PUT / DELETE / MKCOL、Basic Auth、`If-Match` 条件写、429/502/503/504 与网络错误退避（最多 3 次）、`Retry-After > 5s` 快速失败；验证：单测覆盖 412 留待下轮、限流重试、`Retry-After` 上限
- [x] 3.3 移植 `normalizeUrl` 与 `PlatformLink`（`detectPlatform` / `canonicalize` / `platformKeyOf` / 短链展开）到 `extension/src/core/`；验证：扩展测试读取 `contracts/url-key-vectors.json` 全绿
- [x] 3.4 实现 `extension/src/core/ledger.js` / `idb.js` 的 IndexedDB 台账（书签映射、文件夹映射、`deviceId`、`remoteEtag`、备份、同步进度）与读写层；验证：单测覆盖增删查改与按 ETag/更新时间查找

## 4. 双向同步循环

- [x] 4.1 实现同步循环：文件夹先于书签、ETag 条件写、墓碑对账、`updatedAt` LWW、失败 412 留待下轮；验证：用内存传输桩单测新建/改名/移动/删除双向传导与 412 分支
- [x] 4.2 实现字段投影与 `ext:<uuid>` 设备身份：上行只写 `url / title / folderId / createdAt / updatedAt / rev / deviceId`；验证：单测断言上行记录字段集与 `deviceId` 前缀
- [x] 4.3 实现浏览器书签事件（`chrome.bookmarks.onCreated/onChanged/onMoved/onRemoved`）只置脏 + `alarms` 周期触发同步；验证：单测断言事件不直接跑全同步、增量脏集合被下轮吸收

## 5. 镜像根接管 / 全量 / 回退

- [x] 5.1 实现镜像根选择与接管前备份：导出所选子树（含文件夹结构与顺序）到 IndexedDB、不上行；验证：单测断言备份完整且 WebDAV 无备份写入
- [x] 5.2 实现镜像根语义映射：书签栏→`kind='toolbar'`、其他书签→`kind='unfiled'`、普通文件夹→`kind=''`，同名兄弟合并、`index→position`、`dateAdded→createdAt`；验证：单测覆盖三类根与重名兄弟合并
- [x] 5.3 实现首次全量镜像（下行全量 + 上行既有书签）、分批与退避进度；验证：1000 条模拟库单轮完成、次轮零改动零重复、无唯一约束冲突；每实体即时写台账，MV3 被杀后下轮可续跑
- [x] 5.4 实现回退：暂停同步 → 恢复备份树 → 清空台账并重认领；验证：单测断言回退过程不对远端发任何 DELETE/墓碑
- [x] 5.5 实现 options 设置页：WebDAV 地址/账号/密码、镜像根选择、回退按钮、同步状态；验证：扩展测试通过（本机无 Chrome 环境，手动加载走查待有浏览器时执行；HTTP 明文连接在状态区提示风险）

## 6. 集成验证与文档收口

- [ ] 6.1 端到端联调（本机无 HarmonyOS 设备/模拟器、无可用 WebDAV 服务，未执行；扩展侧同步循环已由内存传输/内存书签树集成测试覆盖）：扩展 + HAP 连同一 WebDAV，验证书签/文件夹新建、改名、移动、删除双向传导，短链与他人平台链接正确收敛，阅读态/标签/摘录不被浏览器覆盖；验证：记录设备日志与截图
- [x] 6.2 全量门禁：`hvigorw assembleHap`（主 HAP + ohosTest HAP，代替本会话不可用的 `check_ets_files`）+ `codelinter -c code-linter.json5` 全绿；`extension/` 的 `npm test` 与 `npm run build` 全绿
- [x] 6.3 文档收口：更新 `docs/product/01-prd.md` §7.4 扩展非目标、`TODO.md`「无浏览器扩展」条目、`AGENTS.md` 相关事实；`openspec/specs/browser-bookmark-sync/` 的归档合入按下方 Workflow follow-up 在评审后执行（当前尚无该目录）；验证：全量内链 grep 校对

## 验证环境说明

- 本机无 HarmonyOS 设备/模拟器：设备端 `ohosTest` 未执行；App 侧门禁为 `hvigorw assembleHap`（主 HAP + ohosTest HAP）与 `codelinter`（0 error）。
- 会话内 `check_ets_files`（deveco MCP）项目初始化连续失败，改用 hvigor 构建作为 ArkTS 编译门禁。
- 扩展侧 `npm test`（94 用例）与 `npm run build` 已在 Node 24 本机通过；华为浏览器 6.11.2.300 实机复测待用户执行。

## Workflow follow-up

- 评审通过后归档本变更，并把 delta 合入 `openspec/specs/browser-bookmark-sync/spec.md`。
- 归档后复核 `AGENTS.md` 的同步/文档地图事实是否需要同步修订。

## 7. 浏览器兼容与设置页修复（华为浏览器 6.11.2.300 实测）

- [x] 7.1 新增书签树根发现纯逻辑：优先 `'1'/'2'` 或成对默认标题识别书签栏/其他书签；浏览器不暴露默认文件夹时（华为浏览器）把合成根作为「书签栏（全部书签）」候选，用户顶层文件夹不得误标为默认根；`kind` 与设置页列表不再依赖固定 id；验证：单测覆盖 GUID id、华为式用户顶层文件夹、单根/多顶层树形
- [x] 7.2 保存/接管前校验镜像根（存在、id 一致、非书签）；失效根阻止接管并返回中文错误；验证：`beginTakeover` 单测与 options 错误路径
- [x] 7.3 同步创建/移动遇到失效父文件夹时回落到镜像根并继续，状态记录恢复数量；插入位置越界（`Index out of bounds`）省略 index 重试；镜像根失效中断；验证：内存树桩单测（严格 index）
- [x] 7.4 选项页重构为「连接 / 镜像根 / 同步与备份」三段，默认根置顶、连接测试、中文化错误、书签树诊断复制；同步/接管/回退改后台任务 + 状态轮询，避免 MV3 消息通道关闭；连接测试显示原始错误码与站点权限提示，成功后清除陈旧的网络错误；验证：扩展测试 + 构建产物检查
- [x] 7.5 由 `AppScope/resources/base/media/foreground.png` 派生 16/32/48/128 扩展图标并写入 manifest `icons`/`action.default_icon`，构建复制 `icons/`；验证：测试断言文件存在且 manifest 引用完整
- [x] 7.7 下载侧同名兄弟文件夹合并：遗留重复流笺文件夹共享已映射浏览器文件夹（alias），子项经 alias 解析父节点；验证：单测断言不再新增重复浏览器文件夹
- [ ] 7.6 全量门禁复跑（`npm test`、`npm run build`、`hvigorw assembleHap`、`codelinter`）后重新归档并提交（门禁已通过，待华为浏览器复测确认后再归档/提交）
