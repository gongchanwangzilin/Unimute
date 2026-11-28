# 第二轮交付清单

**状态**：`./gradlew check` 通过 · **143 个契约测试全绿**（第一轮 46 + 本轮 97）· 静态检查 `SC001–SC006` 对 `src/main/java` **0 findings** ·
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
| `ContractIntegrityTest` | 7 |
| `LoaderPipelineTest` | 5 |
| `MixinPreflightTest` | 5 |
| `RealRecordsTest` | 5 |
| `ChecklistVersionTest` | 6 |
| `ClauseCoverageTest` | 3 |
| `IrSpecDocTest` | 2 |
| `DecisionRecordSchemaTest` | 11 |
| **合计** | **143** |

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

## 3. 契约变更：已批准，四条附加条件均已落地

四处变更由主 AI 在合入时提出，人工已裁决**全部批准**，各带一条附加条件。落地情况如下。

### ① `contracts/clauses.json` 1.0.0 → 1.1.0（批准）

**只增不删的机械证明**（对 `ba79de9` 的条款登记表逐条比对执行器集合）：

```
版本:        1.0.0 -> 1.1.0
删除的条款:   无
被弱化的条款: 无（没有任何执行器被移除）
新增执行器:   11 条（SC005/SC006 → CLS-003；GapRulesTest / ResidualReasonTest /
              HostInjectionTargetTest / DependencyMappingTest / RecordSemanticChecksTest 的用例挂到
              CLS-002/004/005/006/010/011/012/014）
```

**附加条件落地**：本节即为变更理由记录。规则已写入 `AGENTS.md`：版本号只允许因「新增挂接」递增；
任何**删除或弱化**既有条款必须单独走人工裁决，不得靠版本号递增掩盖。

### ② 监测清单 v1|v2（批准）

**附加条件落地**——行为已固定并由 `ChecklistVersionTest`（6 个用例）钉住：

| 情形 | 行为 | 用例 |
| --- | --- | --- |
| v1 记录（`records/round1/monitoring-0001.json`）交给支持 v2 的校验器 | 通过，按记录声明的版本加载 `checklist-v1.json` | `v1RecordsKeepWorkingUnderTheV2CapableValidator` |
| v2 记录谎报 `checklistVersion: "v1"` | **拒绝**（清单条目数对不上，报「监测项未逐项覆盖」） | `v2RecordClaimingV1ChecklistIsRejected` |
| v2 记录缺第 5 项 M5 | **拒绝**（M5 是强制的，不是可选） | `v2RecordWithoutTheNewItemIsRejected` |
| 未知版本 `v99` | 抛异常而不是降级 | `unknownChecklistVersionFailsLoudly` |

v1 的 M1–M4 编号、标题、顺序被 `ContractIntegrityTest#checklistV2ExtendsV1WithoutRewriting` 锁死。

### ③ 契约冻结门禁（批准）

**附加条件落地**：
- **失败信息含旧哈希与新哈希**：`契约冻结门禁失败: 冻结文件被修改: <path>（旧哈希 …, 新哈希 …）`，
  由 `ContractIntegrityTest#changedFileReportsOldAndNewHash` 断言（构造一个哈希故意写错的清单）。
- **清单自身纳入保护**：清单无法登记自己，因此引入 `contracts/frozen-files.anchor.json` 记录清单哈希，
  由 `ContractIntegrityTest#manifestItselfIsAnchored` 校验；`#droppingAManifestEntryIsCaughtByTheAnchor`
  模拟「删掉一条登记项」并断言被锚抓住。**边界写明**：篡改清单必须同时改锚文件，这两处改动都会出现在 diff 里，
  所以本机制要求人工复核这一对改动——它不是不可绕过的，而是不可静默的。
- 冻结清单从此由 `./gradlew freezeContract` 生成（工具会打印增删改与新旧哈希），不再手改 JSON。

### ④ 真实记录门禁（批准）

**附加条件落地**：`RealRecordsTest` 与 `DecisionRecordValidator` 是**同一个入口**（`validateDirectory`），
格式与语义两层同时生效。为证明不是「格式合法就放行」，加了三条变异用例（以真实记录为底本做单点修改）：

| 变异 | 拒绝理由 | 用例 |
| --- | --- | --- |
| 修正指令清空 `corrections: []` | schema：元素数不得少于 1 | `realRecordWithEmptyCorrectionsIsRejected` |
| 继承上下文清空 `carryOver.decisions: []` | 语义：`carryOver.decisions 为空`（本轮为此新增的检查） | `realRecordWithEmptyInheritanceContextIsRejected` |
| 修正指令改成「修一下那个地方」 | 语义：target 缺少具体锚点 | `realRecordWithVagueCorrectionTargetIsRejected` |

### 修正指令的可执行性抽查（人工要求）

抽查 `REJ-2001` / `REJ-2002` 的 `corrections`：每条都有 `commandId`（指向 `gradle.test.method` /
`gradle.staticCheck`）、`target`（`文件#符号` 形式，例如 `FabricConverter.convertDependencySection`、
`depend/NeoForgeModsToml.java#decodeEscapes`）、`expectation`（可判定的验收结果）。
可执行性的最强证据是执行结果：Subagent 1 与 Subagent 3 拿到指令后**一次改到位**，
各自报告中的新用例名（`stringArrayDependencyRangeIsALoaderGap`、
`illegalEscapeIsRefusedWithTheCharacterAndItsPosition`）与指令要求的断言一一对应，没有再向主 AI 追问。
顺带一提：`REJ-2002` 的初版 `target` 被 M6 的「修正指令必须带具体锚点」检查判为不合格，
主 AI 自己按同一标准改写了这三条指令——门禁对自己的记录同样生效。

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
