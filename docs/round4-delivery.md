# 第四轮交付清单（round4/real-artifacts）

分支 `round4/real-artifacts`，起点是合并收尾后的主干 `23bf9ba`（已推送 `origin/trunk`）。
本轮不新增模块、不扩展 UMIR schema；新增的 `SOURCE_LOADER_UNSUPPORTED` 只是既有 `CapabilityGapCodes` 登记表的一条。

## 一、合入项与对应测试

| 必做项 | 合入内容 | 入口文件 | 对应测试 |
| --- | --- | --- | --- |
| 必做 1 真实制品端到端（NeoForge 为主，附 Fabric/Forge 各一） | 真实 Modrinth 制品走 `LoaderPipeline`；沿途修三条根因：`@Mod` 构造器取**实测 descriptor**、`${file.jarVersion}` 从 MANIFEST 解析、toml 行内注释与多行字面量 | `convert/NeoForgeConverter.java`、`depend/NeoForgeModsToml.java` | `convert/RealArtifactTest`（9 例全执行）、`convert/NeoForgeConverterTest`、`docs/neo-forge-capabilities.md` |
| 必做 2 多桶归属规则写死 | 单桶归属、优先级 `CAPABILITY_GAP → kind`、总数恒等于条数、桶间互斥；否决多桶计数的理由 | `failure/RefusalTally.java`、`docs/refusal-tally-rules.md` | `failure/RefusalTallyTest`（新增 5 例，含两条「表面多条件」输入） |
| 必做 3 统计标注规则入册 | `AGENTS.md` 第 10 条 + `docs/delivery-template.md` + `CLS-017` 执行器；round3 统计表补「非真实模组语料」，原句保留 | `AGENTS.md`、`docs/delivery-template.md` | `contract/DeliveryDocLabelTest`（正反样本各两例） |
| 必做 4 两码生产可达性 | `SCOPE_UNSUPPORTED` 与 `MEMBER_MALFORMED` 都能从 `LoaderPipeline` 触发；`tick`（缺括号）由转换阶段前置拦截这一点也写成测试 | `test/preflight/ProductionPathCodesTest.java` | 同上 |
| 必做 5 本轮提交 | 本文件所在提交 | — | `git log round4/real-artifacts` |

附加交付：真实模组语料库 `docs/real-mod-corpus.md`（三加载器各 15 个，仅文档）、监测项 M8（子 AI 触碰冻结文件）固化进 `checklist-v5`、
Forge 制品的归因修正（`SOURCE_LOADER_UNSUPPORTED`）。

## 二、拒绝 / 重生成记录

- 拒绝：`records/round4/rejection-4001.json`（REJ-4001）——第三轮 SC007 判定错误被打回。
- 重生成：`records/round4/regeneration-4001.json`（REG-4001）——新子 AI 在已通过部分（sealed 索引、标记行比对、SC001–SC006 基线）之上重做。
- 复核结论：修复前 `SealedViolations` 发现 {24,34,42,53,62}、`SealedCleanSample` 有 4 条误报（父类型兜底）；修复后
  发现 {24,34,42,53,62,70,79,88}、误报归零，SC001–SC006 的发现一条没变。主 AI 用独立探针复验：父类型兜底不再报，`case Failed failed -> "fallback"` 命中。

## 三、裁决

**M8 固定检查项（本轮新增）**：子 AI 触碰了冻结文件，**是**。

| 文件 | 谁改的 | 主 AI 复核结论 |
| --- | --- | --- |
| `convert/NeoForgeConverterTest.java`、`testsupport/ModJarBuilder.java` | S1 | 期望从 `()V` 同步为实测构造器描述符，新增样本构造器；无删例、无放宽 |
| `failure/RefusalTallyTest.java` | S2 | 原 4 例保留，新增 5 例；只增不弱 |
| `check/SealedFailureBranchTest.java`、`gap/Sealed{Violations,CleanSample,OutOfScope}.java` | S3 | 既有 5 条标记行号未动，新增 3 条命中 + 4 条合规写法；属 REJ-4001 要求的行为修正 |
| `contract/ContractIntegrityTest.java` | 主 AI | 新增 v5 守卫、清单理由断言、records 只增不改断言 |

子 AI 一律未运行 `freezeContract`、未改 `contracts/**`、`schema/**`。冻结清单由主 AI 带理由重算：**新增 10 项、变更 11 项、移除 0 项**，
理由写入 `contracts/frozen-files.json` 的 `lastChange`，`ContractIntegrityTest#manifestRecordsWhyItWasRecomputed` 断言其非空。

**M1 越界决策**：S1 自行增删了拒绝码命名（`NEOFORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE`、`NEOFORGE_MOD_VERSION_PLACEHOLDER_UNRESOLVED`），
S2 自行裁定「多桶同时成立不可能」的边界，S3 自行界定「非字面量常量不推断」。均裁决接受：方向都是收紧，且都写进了对应文档。

**人工复核指出的第二轮三处弱点的修法**（提交 `55bccdc`）：

1. 抽象锚点只做正则 → 记录里的 `类#方法` / `类.方法` 现在必须真实存在（反射 + 源码文本双通道）；
   顺带修掉两处真实伪造锚点：`records/round2/rejection-2001.json` 的 `convertDependencySection`（实为 `convertDependencies`）
   与冻结样本 `records/valid/rejection-0001.json` 指向并不存在的 `ConverterContractTest#modDefectForUnreadableMixinConfig`。
2. `briefedWithInventory` 无代码消费 → 声明为 true 时 `passedInventory` 不得为空，每条仍要带可解析 `evidenceRef`。
3. 冻结门禁可静默绕过、`records/**` 不在冻结范围 → 重算必须带 `-PcontractChangeReason`（理由入清单、空理由非零退出），
   `records/` 纳入冻结范围且语义是**只增不改**：历史记录被就地改写即构建失败。
   诚实边界：本仓库无法验证执行者身份，这套机制的目标是让重算不可能静默，而不是假装能阻止。

## 四、统计表

**真实下载制品**（来源均为 Modrinth 官方 CDN，`game_version=1.21.1`、`loader=neoforge`；逐个在测试里核对 SHA-256）：

| 制品 | SHA-256（前 16） | 大小 | 结论 | 具体码 |
| --- | --- | --- | --- | --- |
| `cloth-config-15.0.140-neoforge.jar` | `65e722e0d98431a0` | 1.11 MB | PLANNED `modIds=[cloth_config]` | — |
| `appleskin-neoforge-mc1.21-3.0.9.jar` | `38b48dd6231341c9` | 0.07 MB | REFUSED | `UNMAPPED_DECLARATIONS`（1 条：`side="CLIENT"`） |
| `Jade-1.21.1-NeoForge-15.10.6.jar` | `276f1f65a20d04f5` | 0.73 MB | REFUSED | `UNMAPPED_DECLARATIONS`（22 条：`@Shadow/@Final` 等） |
| `curios-neoforge-9.6.1+1.21.1.jar` | `84188457b9ef22e7` | 0.41 MB | REFUSED | `UNMAPPED_DECLARATIONS`（28 条） |
| `jei-1.21.1-neoforge-19.76.1.483.jar` | `84d497eb971c0cc2` | 6.77 MB | REFUSED | `UNMAPPED_DECLARATIONS`（4 条：`ordering="AFTER"` 等） |
| `balm-neoforge-1.21.1-21.0.67.jar` | `eaae887582a67a02` | 0.75 MB | REFUSED | `NEOFORGE_ENTRYPOINT_AMBIGUOUS`（两个 `@Mod` 类） |
| `ferritecore-7.0.3-fabric.jar`（Fabric） | `98c3ab1d5aab8f14` | 0.12 MB | REFUSED | `UNMAPPED_DECLARATIONS`（95 条，首条 `environment`） |
| `ForgeConfigAPIPort-v21.1.6-1.21.1-Forge.jar`（Forge） | `c83919bbb24e6aeb` | 0.28 MB | REFUSED | `SOURCE_LOADER_UNSUPPORTED`（能力缺口桶，归因 LOADER_DEFECT） |

这是**样本**，不是全网拒绝率：六个制品只覆盖 NeoForge 1.21.1 的高下载量区段，且结论停在「转换阶段的具体码」，
不代表更多模组会得到同一分布。真实语料的更大取样见 `docs/real-mod-corpus.md`。

**非真实模组语料**（下表制品全部由 `ModJarBuilder` 构造，用于锁住统计口径）：

| 输入 | CAPABILITY_GAP | LOADER_DEFECT | MOD_DEFECT | MOD_CONFLICT |
| --- | --- | --- | --- | --- |
| 正常模组（对照） | — | — | — | —（PLANNED） |
| 宿主缺注入目标类 | 1 | 0 | 0 | 0 |
| 映射不完整（access widener） | 0 | 1 | 0 | 0 |
| 模组元数据缺字段 | 0 | 0 | 1 | 0 |
| 两个模组抢同一排他插槽 | 0 | 0 | 0 | 1 |
| Forge 制品（无转换器） | 1 | 0 | 0 | 0 |

这张表现在是可复跑测试：`host/RefusalTallyEvidenceTest`（六条断言，含总量等于记录条数）。

## 五、已知边界

- **只有 NeoForge 与 Fabric 两条转换路径**：Forge 制品按 `SOURCE_LOADER_UNSUPPORTED` 拒绝（能力缺口），没有转换器。
- **Fabric 转换器离真实制品还远**：`ferritecore` 实测 95 条未映射声明（第一条是 `environment`），本轮未扩展。
  这是下一轮最该做的真活，已记录在交付里而不是留在口头。
- **NeoForge 能力集仍是最小子集**：`@Shadow/@Final/@Mutable` 字段注解、`@Inject` 选择器不带描述符、`injectors`、
  `[modproperties.*]`、依赖的 `side`/`ordering` 都记为未映射并拒绝（`docs/neo-forge-capabilities.md` 有逐条理由）。
- **入口点构造器带 NeoForge API 参数**（`IEventBus`/`ModContainer`）只记录真实 descriptor，宿主阶段如何提供这些参数未实现。
- **SC007 只判能静态判定的形态**：常量字段/方法调用/三元不推断；`case null` 不参与覆盖；父类型兜底若是索引外第三方类型会退化成覆盖不全。
- 不实现跨加载器依赖替代、事件总线、Mixin 字节码变换；依赖版本范围仍只做无损搬运。

## 六、验收命令结果

```
./gradlew clean check   → BUILD SUCCESSFUL，243 个测试 0 失败
./gradlew staticCheck   → OK: 0 findings — SC001..SC007 全部通过，检查范围 [src/main/java]
@ExplicitAbstain        → 0 处使用
ContractIntegrityTest   → 通过（清单带理由重算：新增 10、变更 11、移除 0）
ClauseCoverageTest      → 通过（7 条 RULE 执行器 ↔ SC001–SC007，条款 17 条全部可解析）
```
