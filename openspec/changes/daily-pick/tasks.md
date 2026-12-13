# Tasks

## 1. 选笺纯函数与灰池查询

- [ ] 1.1 在 `entry/src/main/ets/core/db/BookmarkDao.ets` 新增 `listDustPool(limit: number)`：`unread=1 AND archived=0 AND deleted=0` 按 `created_at` 升序 `LIMIT ?`；验证：设备端 DAO 用例覆盖最老优先、已读/已归档/软删除排除、上限截断、空结果。
- [ ] 1.2 新建 `entry/src/main/ets/common/DailyPick.ets`：`dateKeyOf`（本地时区 `YYYY-MM-DD`）、`dayOrdinalOf`、`resolvePick(poolIds, lastPickId, lastPickDate, now)`（同日且 `lastPickId` 在池中保持；否则 `poolIds[dayOrdinal % poolSize]`；空池返回空串）；验证：设备端用例覆盖同日多次同果、跨日必换（池 ≥2）、池变化时保持/重选、空池与单元素池。
- [ ] 1.3 组内收尾门禁：对 1.1–1.2 涉及的 `.ets` 跑 `check_ets_files` 与 `hvigorw assembleHap`；验证：两条命令零 error。

## 2. 快照写入与卡片进程轮换

- [ ] 2.1 在 `entry/src/main/ets/core/service/CardSnapshot.ets` 新增键 `today_pick_id` / `pick_date`（导出常量、`readValues`、`toBindingData` 传 `today_pick_id`），并新增静态入口 `recomputePick(context)`：读候选池与 pick 两键 → `DailyPick.resolvePick` → 有变更写回并返回刷新需求；验证：设备端用例覆盖「日期键非今日触发重算写回」「同日不写」「池缺失/损坏返回不刷新且不抛错」。
- [ ] 2.2 在 `entry/src/main/ets/repository/FlowRepository.ets` 的 `writeCardSnapshot` 改写：候选池优先 `listDustPool(50)`、空回落 `listForCard(10)`；`DailyPick.resolvePick` 决定今日笺并写 `today_pick_id` / `pick_date`；`recent_lines` 保持 `listForCard(10)` 来源不变；验证：设备端 Repository 用例覆盖未读池选最老、空池回落、同日保持（多次写同一条）。
- [ ] 2.3 在 `entry/src/main/ets/formability/TodayCardAbility.ets` 的 `onUpdateForm` 接入 `CardSnapshot.recomputePick`，有变更时 `updateForm` 刷新；验证：`check_ets_files` + `hvigorw assembleHap` 通过，代码走查确认未引入数据库访问与应用进程拉起。
- [ ] 2.4 在 `entry/src/main/ets/widget/pages/TodayCard.ets` 新增 `@LocalStorageProp today_pick_id`，候选变化时 `index = candidates.indexOf(pickId)` 未命中回落 0，「换一笺」循环保持本地 `index` 不写 preferences；验证：`check_ets_files` + `hvigorw assembleHap` 通过，走查确认池不足两条不显示「换一笺」。
- [ ] 2.5 组内收尾门禁：对第 2 组涉及的 `.ets` 跑 `check_ets_files` 与 `hvigorw assembleHap`；验证：两条命令零 error。

## 3. 集成验证与文档

- [ ] 3.1 全量门禁：`check_ets_files`（本变更全部改动 `.ets`）+ `hvigorw assembleHap` + `codelinter -c code-linter.json5`；验证：error 为 0。
- [ ] 3.2 设备端套件回归：构建 ohosTest HAP 后真机/模拟器跑 `aa test -m entry_test`，新增用例与既有套件全绿；验证：测试运行结果全部通过。
- [ ] 3.3 真机卡片验收：添加 2×2 今日笺卡片，收几条未读后隔日（或改设备日期）观察自动轮换与「换一笺」循环；验证：跨日卡片内容变化且应用进程未运行。
- [ ] 3.4 文档收口：`TODO.md` 勾选高优先级第 3 条并注明日期，`docs/wiki/04-sync-and-services.md` 服务卡片一节更新灰池/选笺事实；验证：全量内链 grep 校对（纯文档任务）。

## Workflow follow-up

- 项目评审满足后归档该变更并校验归档结果；归档时把「灰池 50/日期种子选笺/pick 两键/卡片进程重算入口」速查事实吸收进 AGENTS.md。
