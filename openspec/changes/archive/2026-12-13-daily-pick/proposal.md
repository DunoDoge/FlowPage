# Proposal

## Why

「今日笺」服务卡片是唯一的重读提醒面，但选笺逻辑与「反吃灰」目标相反：候选池取最新 10 条（`created_at DESC`），吃灰的旧收藏永远进不了池；`date % 10` 使每收一条新书签今日笺即漂移、当日不稳定；卡片进程只回放旧快照，应用几天不打开、卡片就几天不换笺——卡片显示名「每天翻出一笺旧收藏」至今没有真正成立（TODO.md 高优先级第 3 条）。

## What Changes

- 候选池重定义为「灰池」：最老 N 条未读、未归档、未删的书签（吃灰的定义）；灰池为空时回落「最近收下」（现行为），库为空保持空态。
- 选笺改为日期种子的确定性纯函数：同一自然日内稳定（跨刷新、跨进程一致），跨日轮换；上次选中条目仍在池中时当日保持。
- 新增持久化 `pick_date` / `pick_id`；卡片进程在系统调度更新时检测日期变更、从持久化灰池重算今日笺——不依赖应用进程存活，应用多日不打开卡片照样逐日换笺。
- 「换一笺」在灰池内循环（交互不变，池换为灰池）。
- 仅卡片轮换，无系统通知、无新权限、无后台常驻任务。

## Capabilities

### New Capabilities
- `daily-pick`: 每日笺的灰池候选定义、日期确定性选笺（同日稳定/跨日轮换/双进程一致）与卡片进程自轮换的持久行为契约。

### Modified Capabilities

（无——服务卡片此前不在任何规格覆盖内，本变更为该域首个能力规格。）

## Impact

- 数据访问：`entry/src/main/ets/core/db/BookmarkDao.ets` 新增灰池查询（最老未读未归档，上限截断）。
- 纯函数：新增 `entry/src/main/ets/common/DailyPick.ets`（日期键、确定性选笺、同日保持判定），应用进程与卡片进程共用。
- 卡片快照：`entry/src/main/ets/core/service/CardSnapshot.ets` 新增 `today_pick_id` / `pick_date` 键与重算入口；`entry/src/main/ets/repository/FlowRepository.ets` 的 `writeCardSnapshot` 改用灰池 + 纯函数选笺。
- 卡片进程：`entry/src/main/ets/formability/TodayCardAbility.ets` 的 `onUpdateForm` 接入日期重算（只读写 preferences，不开数据库）；`entry/src/main/ets/widget/pages/TodayCard.ets` 默认定位到今日笺。
- 「最近」2×4 卡片（`recent_lines`）与点击路由行为不变。
- 无新权限、无第三方依赖；测试以纯函数与 Repository 设备端用例覆盖，双进程轮换需真机验收。
