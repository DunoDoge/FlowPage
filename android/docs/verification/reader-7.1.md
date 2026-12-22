# 验证记录：reader 7.1 — 版本化结构化快照解析器（SnapshotParser）

> 平台范围：仅 Android 独立应用。开发分支 `android/a/reader-parser`（自 `android/foundation-integration` HEAD `ba7525a` 切出），已 FF 合并入 `android/foundation-integration`（合并后 HEAD `95b0a29`，领先 main 148 提交，`main=0fc7042` 未动）。矩阵：**R01、R03、R17**。无 schema 变更、无 UI。

## 提交
- `deaefb8` feat(reader): 新增有界版本化快照解析器（hash/主版本/块/码点链接/媒体排除）
- `d5eada0` test(reader): 补 7.1 解析器 B-05 fixtures 与文字语义白名单单测
- `2b68fd4` fix(reader): 统一快照 wire 权威说明、links 重叠策略与严格类型/字符簇边界（评审 M1/M2）
- `1594569` docs(fixtures): 注明 FLOWPAGE-SNAPSHOT wire 权威与 7.2 前置，修正 links 措辞并冻结上限
- `95b0a29` test(reader): 补字符簇（ZWJ/VS16/区域指示符）、严格类型与 manifest 冻结用例

## 实现要点
- 新增 `core/reader/SnapshotParser.kt`：`SnapshotLimits`（maxBytes 8MiB / maxBlocks 5000 / maxBlockChars 200000 / maxLinksPerBlock 2000）、`FileSnapshotParser`（先判 length 再限读，不 OOM）、internal `SnapshotCodec`（纯解析，供 JVM 测试）。
- **有界/完整性/版本**：SHA-256（剥 `sha256:` 归一化）+ byteCount 校验；必需头 `format=FLOWPAGE-SNAPSHOT` + `schemaVersion`（>CURRENT→UNSUPPORTED_SCHEMA，<=0/缺/非整/非法 JSON/截断/bookmarkId 不一致/重复 blockKey→SNAPSHOT_CORRUPT）；**任一失败整篇不可用，绝不返回前缀冒充全文**。
- **sealed 块**：Heading/Paragraph/List/Quote/Image/Video/Unknown 保序、blockKey 稳定；未知块仅可验证 fallbackText 降级否则丢弃且不重排；**媒体字段不入 ArticleText**（of=null / isMedia）。
- **码点/字符簇链接边界**：代理对、组合标记、ZWJ、VS16、区域指示符序列均不切断；越界/空/切簇区间丢弃、文本保留。
- **严格类型**：结构字段仅接受 JSON 原生类型，数字/布尔/null 不静默转字符串（对齐 3.5 wrong_type 口径）。

## 契约一致性（评审 M1 处置）
- 以 SnapshotParser 的 `FLOWPAGE-SNAPSHOT` JSON 为**唯一 wire 权威**（KDoc + manifest `snapshotWire` 显式声明）。
- `snapshot_v1.json`（3.5 golden）**additive** 加 `format` 头并注明角色（块语义 golden），`snapshot_parse_*_v1` 为 parser I/O cases；既有 `GoldenFixturesTest`/`ReaderContractsTest` 全绿无破坏。
- 明确记录：`DefaultCaptureUseCase` 当前写 raw plainText（无 blocks），**结构化快照写入改造是 7.2 前置**（本任务未改生产 capture）。

## 门禁真实结果
| 命令 | 结果 |
|---|---|
| `:app:testDebugUnitTest` | **533 tests / 0 failures / 0 errors / 0 skipped**（SnapshotParserTest 14/0） |
| `:app:lintDebug` | **0 errors / 18 warnings** |
| `:app:assembleDebug` / `:app:assembleAndroidTest` | **BUILD SUCCESSFUL** |

## 评审记录
成员B 两轴评审首轮 NEEDS_CHANGES（0 Blocker / 2 Major / 11 Minor）：M1 线格式三方不一致（Parser 强制 JSON vs snapshot_v1 无 format vs 生产写 plainText）、M2 links 重叠证据失真；已在 `2b68fd4/1594569/95b0a29` 修复（wire 权威化、M2 明确重叠策略、严格类型、字符簇边界、manifest 冻结上限）。关键 Minor 已处理；可选媒体字段严格性、DI 装配记遗留。

## 遗留
- 可选媒体/元数据字段（width/height/alt/title/playPageUrl/coverUrl/platform/duration/description/fallbackText）错型按「缺失→null」回退，未强制 CORRUPT（结构字段已严格）。
- `FileSnapshotParser` 未接 DI（留待集成任务）。
- **7.2 前置**：`DefaultCaptureUseCase` 结构化快照写入改造（当前 plainText 会被 parser 判 CORRUPT）。