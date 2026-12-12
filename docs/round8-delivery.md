# 第八轮交付清单（round8/real-artifacts-trace）

分支 `round8/real-artifacts-trace`，起点 `2ec0ce1`（第七轮）。本轮把第七轮的判据搬到**真实制品**上：
仍不启动 Minecraft，但制品是第四轮下载的真实 jar，SHA-256 全部现场计算。
不下载新模组、不改 trace 的判据语义（只加 `refusals` 段并在 schema 与文档里写明）、不扩 UMIR schema 字段集。

## 一、合入项与对应测试

| 必做项 | 合入内容 | 入口文件 | 对应测试 |
| --- | --- | --- | --- |
| 必做 1 真实制品端到端 | 四个真实制品逐个走阶段机；落盘 `records/round8/traces/<artifact>-<sha8>.json`，文件头写制品名与现场算出的 SHA-256，trace 本体不含绝对路径 | `records/round8/traces/`、`host/RuntimeKernel.java` | `host/RealArtifactTraceTest#goldenTracesMatchAFreshRun`（落盘 trace 与现场重跑逐字节一致 + schema 校验 + 无绝对路径） |
| 必做 2 拒绝也进 trace | `LoadTrace` 增加 `refusals` 段与 `REFUSED` 事件；阶段序列停在做出拒绝判断的那一步，`Outcome.Refused` 携带完整 trace | `host/LoadTrace.java`、`schema/runtime-trace-v1.schema.json` | `#forgeArtifactIsRefusedInsideTheTraceAtConvert`（阶段停在 CONVERT、码 `SOURCE_LOADER_UNSUPPORTED`、`REFUSED` 事件在尾部、注册表为空） |
| 必做 3 差分对照三件套 | ①同一制品两次运行逐字节相同；②改**契约无关**字段（`displayName` / `description`）trace 不变；③改**契约相关**字段（模组标识，等长替换到声明文件与 class 常量池）→ 比对器指向 `events` 第一处分歧 | `host/TraceDiffer.java`、`host/RealArtifactTraceTest.java` | `#sameArtifactTwiceIsByteIdentical`、`#harmlessMetadataChangeKeepsTheTraceIdentical`、`#contractRelevantChangeMovesTheDivergenceIntoEvents` |
| 必做 4 失败归类 | 未通过的制品逐个归到四类之一，附证据形态（见第四节） | 本文件 | `records/round8/monitoring-8001.json` 的 M6 条 |
| 必做 5 纪律 | 监测记录、交付清单、staticCheck 0 findings、ClauseCoverageTest 绿、提交并推 origin | `records/round8/monitoring-8001.json` | `decision/RealRecordsTest#everyRealDecisionRecordValidates` |

## 二、拒绝 / 重生成记录

本轮没有子 AI 产出，也没有打回与重生成，因此 `records/round8/` 下只有 `monitoring-8001.json` 与 `traces/`。
不虚构 REJ/REG 编号。

## 三、裁决

**固定检查项 M8（子 AI 是否触碰冻结文件）**：本轮**无子 AI**，不存在该行为。
主 AI 侧改动：`schema/runtime-trace-v1.schema.json`（新增 `refusals` 段与 `REFUSED` 事件类型）、
`src/test/java/dev/unimute/host/RealArtifactTraceTest.java`（新增）、`records/round8/`（新增）。
按门禁带理由重算冻结清单，`1.2.23 → 1.2.24`，**新增 6 项、变更 1 项、移除 0 项**（四份 trace + 测试 + 监测记录）。

**固定检查项 M9（子 AI 是否修改 `records/**` 历史记录）**：`records/**` 只增不改，既有记录零改动。

**M1 / M5**：`NOT_APPLICABLE`——本轮由主 AI 单线完成，无子 AI 产出。

## 四、统计表与失败归类

**非真实模组语料**标注不适用于本表：下表输入**是**真实下载制品，SHA-256 为本机现场计算，下载来源见
`docs/real-mod-corpus.md`（第四轮记录的 Modrinth/CurseForge 页面）。这是四份样本，**不是全网拒绝率**。

| 制品 | SHA-256（前 16 位） | 走到哪个阶段 | 结果 | 归类 | 证据形态 |
| --- | --- | --- | --- | --- | --- |
| `cloth-config-15.0.140-neoforge.jar` | `65e722e0d98431a0` | 全部 9 个阶段 | 放行（`registry=0`，无 Mixin 声明） | — | trace 全阶段 + `ticks` 两条摘要 |
| `ferritecore-7.0.3-fabric.jar` | `98c3ab1d5aab8f14` | DISCOVER → CONVERT | 拒绝 | **`LOADER_DEFECT`**（加载器的转换器未覆盖 95 条声明，例如 `fabric.mod.json#/environment`） | `UNMAPPED_DECLARATIONS` + CLS-006 + 逐条 pointer |
| `Jade-1.21.1-NeoForge-15.10.6.jar` | `276f1f65a20d04f5` | DISCOVER → CONVERT | 拒绝 | **`LOADER_DEFECT`**（22 条未覆盖声明，含 Mixin 字段级注解） | `UNMAPPED_DECLARATIONS` + CLS-006 |
| `ForgeConfigAPIPort-v21.1.6-1.21.1-Forge.jar` | `c83919bbb24e6aeb` | DISCOVER → CONVERT | 拒绝 | **`SOURCE_LOADER_UNSUPPORTED`**（能力缺口桶，kind 仍为 `LOADER_DEFECT`） | 制品带 `META-INF/mods.toml`，v1 无 Forge 转换器 |

四条都是加载器侧结论，没有一条判成 `MOD_DEFECT` 或 `MOD_CONFLICT`——**这不代表这些模组没问题，而是说明加载器还没有能力判它们的问题**。
缺口码 `SOURCE_LOADER_UNSUPPORTED` 进 `CAPABILITY_GAP` 桶（`CapabilityGapCodes` 登记），不并入 `LOADER_DEFECT` 桶；
`UNMAPPED_DECLARATIONS` 目前**不在**缺口码表里，按 `LOADER_DEFECT` 计数——这一条本轮如实记录，是否升格为缺口码留到下轮决定
（升格会改变历史统计口径，需要单独的决策记录）。

## 五、已知边界

1. **不启动真实 Minecraft**：宿主 jar 只有 `MinecraftClient` 测试桩类，所以没有任何真实制品的注入目标能解析；
   cloth-config 能走完全程是因为它**没有 Mixin 声明**，不是因为加载器解析了真实游戏类。
2. **trace 只记契约相关事实**：制品名、模组标识、入口点、注册表、tick 摘要。描述、作者、图标这类字段进不了 trace，
   所以改它们 trace 不变（这正是「不把整个 jar 塞进 trace」的证据）。
3. **契约相关字段的改动方式是等长替换**：把模组标识同时改在 `neoforge.mods.toml` 与 class 常量池里，
   保证两次运行都走完全程、差异只落在事件序列。改成不等长会破坏 class 常量池，因此不做。
4. **拒绝的 trace 不产注册表与 tick**：拒绝发生在 PLAN 之前，`registry` 与 `ticks` 为空是语义正确的，不是缺失。
5. **只用了四个制品**：语料里还有 balm / curios / appleskin / jei，本轮未纳入（未下载新模组，也没扩大样本的理由）。
6. **`REFUSED` 事件只记 code**：完整的原因在 `refusals[].detail` 里，避免同一段文本在两处重复。

## 六、验收命令结果

```
./gradlew clean check    → 302 tests, 0 failures, 0 skipped；BUILD SUCCESSFUL
./gradlew staticCheck    → OK: 0 findings — 规则 SC001..SC007
@ExplicitAbstain         → 0 处
ClauseCoverageTest       → 绿（23 条条款全部解析到真实执行器）
ContractIntegrityTest    → 冻结清单 1.2.23 → 1.2.24；新增 6 项、变更 1 项、移除 0 项
```

### 真实制品的拒绝 trace（Forge）

```
phases:   [DISCOVER, CONVERT]
events:   [{"phase":"DISCOVER","kind":"ARTIFACT","subject":"ForgeConfigAPIPort-v21.1.6-1.21.1-Forge.jar"},
           {"phase":"CONVERT","kind":"REFUSED","subject":"SOURCE_LOADER_UNSUPPORTED"}]
refusals: [{"code":"SOURCE_LOADER_UNSUPPORTED","kind":"LOADER_DEFECT","clause":"CLS-006",
            "subject":"ForgeConfigAPIPort-v21.1.6-1.21.1-Forge.jar",
            "detail":"制品带有 META-INF/mods.toml，是 Forge 模组，但 v1 只有 Fabric 与 NeoForge 两条转换路径……"}]
registry: []
ticks:    []
```

阶段序列停在 `CONVERT`——做出拒绝判断的那一步，不是异常退出，也不是空 trace。

### 差分对照

```
① 同一制品两次：canonicalJson 相等（TraceDiffer.firstDivergence = 空）
② 改 displayName + description（契约无关）：canonicalJson 仍相等；同时断言两次的 sha256 不同（patch 真的改了字节）
③ 改 modId（契约相关，等长替换）：第一处分歧：部分 events 第 2 条；期望 CONVERT:UMIR:cloth_config，实际 CONVERT:UMIR:cloth_confiy
```

## 七、提交

| 提交 | 内容 |
| --- | --- |
| `LoadTrace` / `TraceDiffer` / kernel | `refusals` 段、`REFUSED` 事件、`Outcome.Refused` 携带 trace |
| `schema/runtime-trace-v1.schema.json` | 新增 `refusals` 与 `REFUSED`（判据语义不变，只补形态） |
| `records/round8/traces/*.json` | 四份真实制品 trace（文件头含制品名与现场 SHA-256） |
| `RealArtifactTraceTest` | 五条用例：落盘一致、Forge 拒绝进 trace、两次相同、无害字段不变、契约字段指向 events |
| 本文件所在提交 | 监测记录、交付清单、最终重算 |
