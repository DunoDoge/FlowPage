# 验证记录：collection 6.2 文件夹树

> 平台范围：仅 Android 独立应用。分支 `android/a/folder-tree` → 快进合并入 `android/foundation-integration`（`main` 保持 `0fc7042`）。

## 提交
- `0b9d20b` refactor: 抽取文件夹层级规则并复用单一写路径
- `cf4cd65` feat: 文件夹树携带整子树书签计数
- `909d0de` test: 覆盖树计数/重名/循环/直属过滤

## 实现要点
- **层级**：`buildFolderTree` 深序展开带 depth；缺失父按根保活、visited 防环。
- **含后代计数（L16）**：`FolderNode.subtreeBookmarkCount`（自身+全部后代）；纯函数 `FolderTreeRules.subtreeBookmarkCounts` 自底向上聚合；规格例「父直属3+子5=8」精确断言。
- **直属过滤（L17）**：`LibraryQueryEngine` 按 folderId 精确匹配（不含后代）。
- **新建/改名/移动**：`FolderTreeRules.planCreate/planRename/planMove` 纯函数判定——同父唯一（NameKey 折叠大小写/空白，含软删名槽保留）、递归防环（移入自身/后代→FOLDER_CYCLE）、目标父重名→FOLDER_NAME_CONFLICT；Reject 不落库（零树/成员变化）；合法变更经 Room Flow 即时刷新。
- 契约 additive：`FolderNode.subtreeBookmarkCount=0` 默认；`FolderDao.allFolders()` 查询。无 schema 变更。

## 门禁真实结果
| 命令 | 结果 |
|---|---|
| `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleAndroidTest` | **BUILD SUCCESSFUL**；**474 tests / 0 failures / 0 errors**（新增 15）；lint 0 error / 18 warning |
| 设备 `LibraryRepositoryInstrumentedTest`（Pixel_Tablet API36） | **Starting 15 tests → BUILD SUCCESSFUL（15/15）**：多级计数、重名拒绝、循环拒绝、非法移动零变化、合法移动即时刷新、直属过滤不泄漏后代 |

## 能力矩阵
| ID | 证据 |
|---|---|
| L16 层级/含后代计数/直属过滤 | 设备 15/15 + FolderTreeRulesTest |
| L17 同父唯一/递归防环/成员保持 | 设备（invalid/legal move）+ 纯函数测试 |

## 延后
- 删除组子树（D11）归 6.3（先修订 OpenSpec）；文件夹展开/收起为 6.7 UI 状态；标签 6.4、详情 6.5、批量/选择 UI 6.6。