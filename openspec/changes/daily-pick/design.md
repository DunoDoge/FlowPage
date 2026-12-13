# daily-pick 设计

## Context

- 现状选笺在 `entry/src/main/ets/repository/FlowRepository.ets` 的 `writeCardSnapshot`（:292-316）：`listForCard(10)` 取**最新** 10 条 → `date % 10` 选中 → 随 `notify()` 每次常规 UI 写刷新。吃灰的旧收藏永远进不了池；同日收一条新书签即漂移。
- 卡片双进程：`entry/src/main/ets/formability/TodayCardAbility.ets` 的 `onUpdateForm` 只回放 preferences 旧快照；`entry/src/main/ets/widget/pages/TodayCard.ets` 优先渲染 `today_candidates`，「换一笺」本地循环 `index`，无候选回落 `today_title` 空态。卡片进程读库无先例，`CardSnapshot.open()` 已处理跨进程缓存（`removePreferencesFromCacheSync`）。
- 卡片更新调度：`form_config.json` `updateDuration` 30 + `scheduledUpdateTime` 08:00，系统不保证整点触发。
- 无通知基建；用户已确认形态：**仅卡片轮换**，不做系统通知/提醒、不加新权限。

## Goals / Non-Goals

- Goals：今日笺真正「每天翻出一笺旧收藏」——灰池候选、同日稳定、跨日轮换、应用不运行时卡片自轮换。
- Non-Goals：通知/提醒、后台常驻任务、智能推荐与个性化排序、跨设备选笺一致（选笺是本机行为）。

## Decisions

### D1. 候选池 = 最老未读未归档（灰池），上限 50

`BookmarkDao.listDustPool(50)`：`unread=1 AND archived=0 AND deleted=0` 按 `created_at` 升序取前 50。这是「吃灰」的操作化定义：收下很久、一直没读。池空（全部已读）回落 `listForCard(10)` 现行为，保证卡片始终有用；两池皆空保持「纸还空着」空态。

**备选与否决**：维持最新 10 条（现状——与反吃灰目标相反，被挑战）；加权随机（随机不可测、同日稳定性要额外持久化，收益低）；仅星标（语义过窄，星标另有视图）。

### D2. 选笺收敛为双进程共用纯函数 `common/DailyPick.ets`

接口（纯函数，无状态、无 IO）：

- `dateKeyOf(now: number): string` — 本地时区 `YYYY-MM-DD`（卡片「今日」语义 = 用户的一天）。
- `resolvePick(poolIds: string[], lastPickId: string, lastPickDate: string, now: number): string` — `lastPickDate === dateKeyOf(now)` 且 `lastPickId` 仍在池中 → 保持；否则按日期序数取 `poolIds[dayOrdinal % poolSize]`。

跨日必然换笺：`n ≥ 2` 时 `(d+1) % n ≠ d % n`。同日稳定性由 `lastPickId/lastPickDate` 保持逻辑承担，与池的小幅变动解耦。

**备选与否决**：应用进程独管选笺、卡片只读（应用不运行即不换笺——正是被挑战的现状）；`hash(dateKey, pool)` 散列选笺（更散但 mod 顺序轮换可测且符合「按顺序翻旧笺」直觉）；`date % poolSize`（跨日同余冲突：31 % 10 与 1 % 10 同值，月内轮换断裂）。

### D3. `pick_id` / `pick_date` 持久化进 `flowpage_card` preferences

与既有卡片快照同文件同写时机（`CardSnapshot.save`）。卡片进程凭这两键 + 持久化候选池即可独立重算，无需打开数据库。

**备选与否决**：只存池内下标（池顺序变化即错位，破坏双进程一致）；独立 preferences 文件（多一份缓存管理，无收益）。

### D4. 卡片进程重算入口收敛为 `CardSnapshot.recomputePick(context)`

静态方法：读池 → `DailyPick.resolvePick` → 有变更则写回 `pick_id/pick_date` 并返回需要刷新。`TodayCardAbility.onUpdateForm` 只调用它，变更时 `updateForm`。不开数据库、不拉起应用进程。可测性：recomputePick 是普通静态方法，设备端用例可直接构造 preferences 后调用，绕开 FormExtensionAbility 不可测的限制。

**备选与否决**：重算逻辑内联进 `TodayCardAbility.onUpdateForm`（FormExtensionAbility 无法直接驱动测试，收敛成静态方法才有设备端用例）；卡片进程开 RDB 读池重算（卡片进程读库无先例，FormExtension 生命周期下开连接的内存与泄漏风险无必要——候选池已随快照进 preferences）。

### D5. 卡片默认定位到今日笺：新 binding 键 `today_pick_id`

`CardSnapshot.toBindingData` 增传 `today_pick_id`；`TodayCard` 新增 `@LocalStorageProp today_pick_id`，候选变化时 `index = candidates.indexOf(pickId)`，未命中回落 0。「换一笺」仍为本地 `index` 循环，不写 preferences——「循环换笺不落库」由此保持。

**备选与否决**：传池内下标而非 id（池顺序漂移即错位，与 D3「只存下标」否决同因）；卡片端按日期序数自行重算默认位（与「换一笺」本地循环形成两套默认位口径，`today_pick_id` 单源 + `indexOf` 保持一致）。

### D6. 键空间按进程分离以防双进程写竞态

应用进程写全部键（含重算后的 pick 两键）；卡片进程**只写** `pick_id/pick_date` 两键。`CardSnapshot.open()` 读前 `removePreferencesFromCacheSync` 已有，交叉丢失窗口极小且下次 `notify()` 自愈。不引入文件锁。

**备选与否决**：两进程对称可写全部键（候选池等大键由应用进程单点生产，放开卡片进程写面只会放大旧值回写竞态）；跨进程文件锁（无现成基建，自愈路径已把窗口压到极小，成本收益倒挂）。

### D7. `recent_lines` 与「最近」2×4 卡片不变

`writeCardSnapshot` 继续用 `listForCard(10)` 产 `recent_lines`，仅候选池与选笺换源。改动面收敛在今日笺。

**备选与否决**：「最近」2×4 卡片同步换灰池源（「最近」的语义即最新列表，换源改变既有卡片契约，超出反吃灰目标边界）。

## Risks / Trade-offs

- 应用长期不打开 → 灰池内容陈旧，但 pick 仍逐日轮换池内——接受，比现状（不换笺）严格更优。
- 系统调度不保证 08:00 准点 → 轮换可能滞后数小时——接受，`updateDuration` 兜底每日至少触发。
- 跨时区旅行的「今日」判定按本地时区——与卡片「今日」语义一致。
- 灰池上限 50 使 preferences 膨胀约 8KB——可接受；上限在 `listDustPool` 参数化，后续可调。

## Migration Plan

无 schema 迁移。preferences 新键缺省即回落现行为；旧版本卡片读新键无影响（多余键忽略）。首次升级后第一次 `notify()` 或卡片调度即写入灰池。

## Open Questions

（无）
