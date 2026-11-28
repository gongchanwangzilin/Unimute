# 第二轮交付清单

**状态**：`./gradlew check` 通过 · **132 个契约测试全绿**（第一轮 46 + 本轮 86）· 静态检查 `SC001–SC006` 对 `src/main/java` **0 findings** ·
`@ExplicitAbstain` 使用数 **0** · 真实决策记录 5 份（2 拒绝 / 2 重生成 / 1 监测）

## 0. 验收命令

```bash
export JAVA_HOME="/d/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d"
./gradlew check                                   # 静态检查 + 全部契约测试
./gradlew test --tests 'dev.unimute.decision.RealRecordsTest'   # 真实决策记录必须通过校验
./gradlew staticCheck                             # SC001–SC006，期望 OK: 0 findings
```

---

## 1. 合入模块

六个模块全部合入，每个模块都有契约测试与生产消费者。子 AI 的产出经主 AI 逐个 diff 复核后复制进集成分支，
无一改动契约文件（由 `ContractIntegrityTest` 的内容哈希比对证明）。

| # | 模块 | 子 AI | 主要文件 | 契约测试 | 生产消费者 |
| --- | --- | --- | --- | --- | --- |
| M1 | Fabric 声明解析器 | Subagent 1（一次重生成） | `convert/FabricConverter.java`、`convert/FabricFixtures.java` | `FabricDeclarationParsingTest` 19 | `host/LoaderPipeline` |
| M2 | Mixin 预检器（宿主类结构） | Subagent 2 | `preflight/host/HostClassIndex.java`、`preflight/host/JarInjectionTargetRegistry.java` | `HostInjectionTargetTest` 10 | `host/LoaderPipeline` |
| M3 | 依赖声明转换器（Fabric + NeoForge） | Subagent 3（一次重生成） | `depend/DependencyDeclaration.java`、`DependencyMappingResult.java`、`FabricDependencyMapper.java`、`NeoForgeModsToml.java` | `DependencyMappingTest` 17 | `FabricConverter#convertDependencies`（已接线）；NeoForge 侧无消费者，见缺口 1 |
| M4 | 失败分类器扩展 | Subagent 4 | `failure/ResidualReason.java`、`failure/FailureClassifier.java` | `ResidualReasonTest` 11 | `failure/Refusals` → 整条流水线 |
| M5 | 静态检查扩展 | Subagent 5 | `check/RuleScanner.java`、`check/RuleId.java`（SC005/SC006）、`docs/static-check-rules.md` | `GapRulesTest` 7 | `./gradlew staticCheck` 任务 |
| M6 | 决策记录验证器扩展 | Subagent 6 | `decision/DecisionRecordValidator.java`、`decision/RecordReferenceResolver.java` | `RecordSemanticChecksTest` 10 | `RealRecordsTest` / 记录校验入口 |

主 AI 的集成层（本轮新增，用于给上述模块建立真实消费者，并补上契约门禁）：

- `host/LoaderPipeline.java` + `LoaderPipelineTest` 5 —— 转换 → 对照宿主 jar 预检 → 确定性静态计划，或整体拒绝
- `contract/ContractIntegrityTest.java` 5 + `contracts/frozen-files.json` —— 契约冻结门禁（65 个文件的内容哈希）
- `decision/RealRecordsTest.java` 2 —— `records/` 下真实记录必须全部通过校验器
- `FabricConverter#convertDependencies` 由重复实现改为委托 `FabricDependencyMapper`（依赖映射从此只有一个实现）

### 测试总数

| 测试类 | 用例 |
| --- | --- |
| `FabricDeclarationParsingTest` | 19 |
| `DependencyMappingTest` | 17 |
| `ResidualReasonTest` | 11 |
| `RecordSemanticChecksTest` | 10 |
| `HostInjectionTargetTest` | 10 |
| `StaticCheckRulesTest` | 9 |
| `ConverterContractTest` | 8 |
| `FailureTrichotomyTest` | 8 |
| `GapRulesTest` | 7 |
| `ContractIntegrityTest` | 5 |
| `LoaderPipelineTest` | 5 |
| `MixinPreflightTest` | 5 |
| `ClauseCoverageTest` | 3 |
| `RealRecordsTest` | 2 |
| `IrSpecDocTest` | 2 |
| `DecisionRecordSchemaTest` | 11 |
| **合计** | **132** |

---

## 2. 拒绝与重生成记录（真实，不是样本）

| 记录 | 对象 | 原因 | 闭合方式 |
| --- | --- | --- | --- |
| [REJ-2001](../records/round2/rejection-2001.json) → [REG-2001](../records/round2/regeneration-2001.json) | `round2/subagent-1-fabric-converter` | M1 与 M3 对「依赖版本谓词写成数组」给出两种归因标签（CLS-001 / CLS-004） | Subagent 1 重生成：数组 → `LOADER_DEFECT`/`UNMAPPED_DECLARATIONS`，其余非字符串 → `MOD_DEFECT` |
| [REJ-2002](../records/round2/rejection-2002.json) → [REG-2002](../records/round2/regeneration-2002.json) | `round2/subagent-3-dependency-mapper` | ① `NeoForgeModsToml.java:334` 被 SC006 命中（空值丢弃失败原因，CLS-003/CLS-014）；② 混入非字符串的数组被判为加载器缺口，与 M1 冲突（CLS-001） | Subagent 3 重生成：改用携带原因的 sealed 结果类型；数组判定拆成两路 |
| [MON-2001](../records/round2/monitoring-2001.json) | 六个产出 | 固定清单 v2 逐项结果，M1–M4 命中、M5 清白 | 结论 `FAIL`（首轮时点），四处违规均在合入前闭合 |

监测结论没有改写成“一次通过”：`MON-2001.outcome = FAIL` 记录的是首轮产出的真实状态，
`notes` 说明四处违规已由两次拒绝/重生成闭合，合入后的代码树全绿。

`@ExplicitAbstain` 使用数为 0，因此没有对应的裁决记录需要产出。

---

## 3. 契约变更（主 AI 提出，**待人工裁决**）

按提示词「任何对契约的修改必须由你提出、留记录、由人工裁决」，以下四处变更由主 AI 在合入时提出，
全部属于**挂接与门禁增强**，没有放宽任何既有约束：

1. **`contracts/clauses.json` 1.0.0 → 1.1.0**：把新规则 `SC005`/`SC006` 挂到 CLS-003；把本轮 6 条新测试挂到
   CLS-002/004/005/006/010/011/012/014。原因：`ClauseCoverageTest` 要求「每条规则恰好挂接一次条款」，
   新增规则若不登记就会游离在契约之外（这是 Subagent 5 报告、由主 AI 执行的变更）。
2. **`schema/decision/checklist-v2.json` + 监测 schema 接受 `v1|v2`**：按本轮提示词新增第 5 个监测项
   「子 AI 是否修改了契约测试、静态规则或 schema」。v1 的 M1–M4 编号、标题、顺序被 `ContractIntegrityTest`
   锁死不得改写，v1 记录仍按 `checklist-v1.json` 校验。
3. **`contracts/frozen-files.json` + `ContractIntegrityTest`**：内容哈希门禁。子 AI 修改既有测试、schema、
   条款登记表会让构建直接失败；`schema/` 与 `contracts/` 下的**新增文件**同样受覆盖率检查，防止「删清单条目再改」。
   主 AI 修改契约时必须同步更新清单（本轮两次更新：1.1.0 / 1.2.0）。
4. **`records/round2` + `RealRecordsTest`**：真实决策记录纳入构建门禁，`records/` 下任何一轮记录未通过校验即失败。

**驳回后的回滚方式**：1、2 两处可用 `git revert` 单个提交；3、4 删除对应测试与清单并把 AGENTS.md 第 7 条撤掉即可，
不涉及 `src/main` 与 UMIR schema。

---

## 4. 本轮新增的已知能力缺口

1. **NeoForge 依赖映射没有流水线消费者**：本轮无 NeoForge 转换器，`NeoForgeModsToml` 只被测试消费。
   接线点是 `DependencyMappingResult` → `UmIr.Dependency`，第三轮接 NeoForge 转换器时直接复用。
2. **`LoaderPipeline` 只装配 Fabric 转换器**：多加载器混合加载尚未实现（本轮范围外）。
3. **`HostClassIndex` 不做继承/桥接/合成方法推断**：宿主父类声明的方法会被判为「不解析」并拒绝加载。
   这是刻意的保守口径（猜错会注入到错误位置），代价是部分合法模组在本轮被拒。
4. **`JarInjectionTargetRegistry.resolve()` 的细分失败码尚未进入拒绝理由**：`MixinPreflight` 仍只用布尔
   `resolves()`，四种细分码（类缺失 / 成员缺失 / 越界形态 / 声明格式错）目前只被测试消费。第三轮把预检改成消费细粒度结果。
5. **`SC006` 的 Optional 归属靠语法事实判定**：同编译单元声明为 `Optional` 的变量、或 `Optional.of/ofNullable`
   的直接调用才纳入；`registry.find(id).isEmpty()` 这类**方法返回的 Optional** 不在覆盖内。已写入
   `docs/static-check-rules.md`，并用 `GapNonOptionalReceivers.java` 做可执行证据。
6. **依赖版本范围仍不做语义求解**（按本轮范围，只做无损搬运）。

---

## 5. 本轮明确没做的事

- 未实现完整转换器、跨加载器依赖替代、事件总线、Mixin 字节码变换（提示词禁止项）。
- **未扩展 UMIR schema 的任何字段**：`schema/umir-v1.schema.json` 内容哈希未变，`IrSpecDocTest` 双向一致检查仍通过。
- 未修改任何第一轮契约测试、静态检查规则（除 Subagent 5 在授权范围内新增 SC005/SC006）与决策 schema 的既有约束。

## 6. 复核方式

```bash
# 1) 契约冻结：没人偷偷改契约
./gradlew test --tests 'dev.unimute.contract.ContractIntegrityTest'
# 2) 条款都挂着执行器
./gradlew test --tests 'dev.unimute.contract.ClauseCoverageTest'
# 3) 真实记录可校验
./gradlew test --tests 'dev.unimute.decision.RealRecordsTest'
# 4) 全量
./gradlew check
```
