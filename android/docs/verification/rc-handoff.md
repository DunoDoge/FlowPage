# RC 合并 / 发布记录与归档前复核（§13.4）

> 单一 RC 标识即下方构建哈希；所有证据索引至 `verification/`。**本文件不执行 `openspec archive`**——真实归档移动由发布责任人在 §13.2 真机补测后执行（见 §5）。

## 1. RC 标识（同一 RC 产物，唯一权威）

| 产物 | 大小 | sha256 |
|---|---|---|
| 签名 APK `app-release.apk` | **14,641,000 B** | `931bd165a38eae9c7731cc8539153721e71eb62156cdec23ce9a9cadbe468425` |
| AAB `app-release.aab` | **18,831,209 B** | `72601f32f70c3ac122078c67e5ddd01063c85c7559edbc0e4155e3e6aaedf8d6` |

> 与 [ai-companion-handoff.md](../ai-companion-handoff.md)、[release.md §6](../release.md) 一致（`6dcf7b30…` 为更早历史构建，非本 RC）。

## 2. Verification 门禁索引（真实结果）

| 门禁 | 结果 | 证据 |
|---|---|---|
| Debug 单测 | **785 / 0 fail / 0 err / 0 skip** | [integration.md](integration.md) §1 |
| Debug lint | **0 errors, 18 warnings** | integration.md §1 |
| Release 单测 | **785 / 0 / 0 / 0** | integration.md §2 |
| Release lint | **0 errors, 18 warnings** | integration.md §2 |
| verifyReleaseCompliance（licenses 185 / signing 非 Debug / no-sensitive / no-debug / feature-gating） | **PASSED** | integration.md §3 |
| 核心设备套件 | **21/21 通过** | integration.md §4 |
| 106 项 RC 追踪矩阵 | **106（I18/L31/R27/T30，无漏重）** | [rc-matrix-106.md](rc-matrix-106.md) |
| 性能 / 系统 / 派发冒烟 / 同步 | M/N 如实 | performance.md / system-compatibility.md / release-smoke.md / sync-acceptance.md |

## 3. 回滚责任

- **只前向修复**（forward-fix）：缺陷以新 RC 前向修复，不回退 schema、不删远端记录、不清用户库。
- 回滚问题组仅**隐藏入口**（`RELEASED_FEATURE_GROUPS` 移除 token），保留 schema(v1–v5) 与用户/远端数据（[release.md §14](../release.md)、`verifyReleaseFeatureGating`）。
- 责任：发布责任人（Lead）决定回滚/前向；成员A 实施；成员B 复核；数据不可逆操作需 Owner 签核。

## 4. 归档前复核（android-collection-reader）

- **OpenSpec strict**：`openspec validate android-collection-reader --strict` → `Change 'android-collection-reader' is valid`（exit 0）。
- **全量 Markdown 内链（归档范围：change 规格/设计/任务/specs + `verification/` 全部证据）**：46 文件 / 63 链 / **0 断链**。
  - 备注：仓库另有 3 条历史断链位于**归档范围外**的 `docs/reviews/contract-baseline-review.md`（指向已迁至 test 的 `Fake*` 路径），与本 change 归档无关，本次不改动（避免越界）。

### 4.1 归档就绪项
- 四份规格（intake/library/reader/transfer）结构齐、Scenario 完整、OpenSpec strict 通过。
- design 2.2–2.5 106 项与 [rc-matrix-106.md](rc-matrix-106.md) 一一对应，无漏号重号。
- B-00~B-08 关闭（见 rc-matrix-106.md §4）；Debug/Release/compliance/核心设备套件全绿。
- 归档范围内链 0 断。

### 4.2 归档/发布**未就绪项**（需真机补测后才能归档/发布）
1. **§13.2 真实双端同步**：双向编辑/删除恢复/冲突 LWW/快照 opt-in/B-03 字段/位置隔离 —— emulator 出网 OFFLINE，**待真机联网补测**（sync-acceptance.md）。
2. **滚动冻结 ≤500ms（L30、R26）**：软件 GPU 未达标，**待真机硬件复测**（performance.md §10.4/§11.4）。
3. **§12.7 签名产物完整端到端 UI** + 真实 chooser/SAF/WebDAV/读屏/视频音频：**待真机**（release-smoke.md §8、system-compatibility.md）。

## 5. 归档执行声明

- **本次不执行 `openspec archive` 移动**。真实归档由**发布责任人**在 §4.2 三项真机补测完成、复核归档就绪后执行；本文件仅作为“归档就绪复核报告”。

## 6. 交接签字栏

| 角色 | 责任 | 签字 | 日期 |
|---|---|---|---|
| 成员A（主实现） | 交付实现/证据/交接冻结 | ____________ | ____ |
| 成员B（质量与验收） | 评审/门禁/归档复核 | ____________ | ____ |
| Lead（架构与发布） | RC 放行/回滚/归档执行决定 | ____________ | ____ |