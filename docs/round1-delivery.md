# 第一轮交付清单

**状态**：全部可执行 · `./gradlew check` 通过 · 46 个契约测试全绿 · 静态检查 `OK: 0 findings`

## 0. 运行方式

本机 JDK 未加入 `PATH`，且默认 shell 是 git-bash，先指定 `JAVA_HOME`：

```bash
export JAVA_HOME="/d/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d"
```

一条命令验收全部（静态检查 + 全部契约测试）：

```bash
./gradlew check
```

期望末行 `BUILD SUCCESSFUL`，且在此之前出现 `OK: 0 findings — 规则 SC001,SC002,SC003,SC004 全部通过`。

---

## 1. 任务 1：测试模块骨架（三分法 + Mixin 目标缺失）

| 场景 | 期望结论 | 执行器 |
| --- | --- | --- |
| 注入目标在宿主插槽注册表中解析不到 | `LOADER_DEFECT` 且阻止加载 | `MixinPreflightTest#missingInjectionTargetRefusesLoadAsLoaderDefect` |
| 单制品缺必填元数据 `version` | `MOD_DEFECT` | `FailureTrichotomyTest#modDefectWhenSingleArtifactViolatesPlatformSpec` |
| 两个各自合法的模组以 `OVERWRITE` 争同一插槽 | `MOD_CONFLICT`，带最小冲突集见证 | `FailureTrichotomyTest#modConflictWhenTwoIndividuallyValidModsClaimSameExclusiveSlot` |
| 证据不足（无法证明责任方） | 默认 `LOADER_DEFECT`，`residualAttribution=true` | `FailureTrichotomyTest#unprovenAttributionDefaultsToLoaderDefect` |
| 声称冲突但见证不成立（单模组集 / 有成员单独不通过） | 降级为 `LOADER_DEFECT` | `FailureTrichotomyTest#singleModConflictSetIsNotAConflict`、`#conflictClaimWithoutWitnessDegradesToLoaderDefect` |

仓库文件：

- `src/main/java/dev/unimute/failure/FailureKind.java` —— 三个互斥标签
- `src/main/java/dev/unimute/failure/Attribution.java` —— 三种证据形态，与标签一一绑定
- `src/main/java/dev/unimute/failure/FailureClassifier.java` —— 固定判定顺序 + 默认拒绝分支
- `src/main/java/dev/unimute/failure/LoadRefusal.java` —— 拒绝记录（构造即校验：理由不得空泛、条款必须存在）
- `src/main/java/dev/unimute/failure/Refusals.java` —— 唯一拒绝汇（静态检查据此判定“有没有报告失败”）
- `src/main/java/dev/unimute/preflight/InjectionTargetRegistry.java`、`MixinPreflight.java` —— 插槽解析与冲突预检
- `src/test/java/dev/unimute/failure/FailureTrichotomyTest.java`、`src/test/java/dev/unimute/preflight/MixinPreflightTest.java`
- `src/test/java/dev/unimute/testsupport/` —— 真实 jar 构造与流水线替身

验证：

```bash
./gradlew test --tests 'dev.unimute.failure.*' --tests 'dev.unimute.preflight.*'
```

**关于“当前失败用例”的口径**：本轮的负向用例不是“红着的测试”，而是把“必须被拒绝”写成断言——
负向样本走真实流水线，断言结论是 `MOD_DEFECT` / `MOD_CONFLICT` / `LOADER_DEFECT`。
既没有跳过的用例，也没有静默通过的用例；测试总数与断言数一致可在 `build/reports/tests/test/` 查看。

---

## 2. 任务 2：静态检查规则骨架（可执行）

| 规则 | 拦截的模式 | 条款 |
| --- | --- | --- |
| `SC001` | 空 catch（异常被完全吞掉） | CLS-002 |
| `SC002` | 仅记录日志 / 仅兜底的 catch（既不抛出也不生成拒绝记录） | CLS-002 |
| `SC003` | `if (x == null) return;`、`return null/false/0/""/Optional.empty()` 式静默退出 | CLS-003 |
| `SC004` | catch 块内以默认值兜底返回 | CLS-003 |

仓库文件：

- `src/main/java/dev/unimute/check/RuleScanner.java` —— 基于 javac 语法树的规则实现（不是正则）
- `src/main/java/dev/unimute/check/StaticCheckRunner.java` —— 解析、收集、发现排序；解析失败即抛错
- `src/main/java/dev/unimute/check/StaticCheckMain.java` —— CLI，输出 `file:line:column [RULE] message`
- `src/main/java/dev/unimute/check/{RuleId,Finding,ExplicitAbstain}.java`
- `src/test/resources/staticcheck/` —— 违规样本、合规样本、显式弃权样本
- `src/test/java/dev/unimute/check/StaticCheckRulesTest.java`
- `docs/static-check-rules.md` —— 规则语义、拒绝汇命名约定、已知范围限制

验证：

```bash
./gradlew staticCheck                                        # 期望：OK: 0 findings（扫描 src/main/java，无排除名单）
./gradlew test --tests 'dev.unimute.check.StaticCheckRulesTest'  # 违规样本精确命中、合规样本零命中
```

三条反隐藏机制都在测试里：解析失败即报错、空输入不算通过、规则对加载器自身源码生效（CLS-014）。

---

## 3. 任务 3：主 AI 决策记录格式（可解析）

三类记录各自有 JSON Schema（结构）与语义校验器（schema 表达不了的约束）：

| 记录 | 必备内容 | Schema |
| --- | --- | --- |
| 拒绝 `REJECTION` | 被拒产出标识、≥1 条真实条款、≥1 条机器可核对证据、≥1 条引用验证命令目录的可执行修正指令 | `schema/decision/rejection.schema.json` |
| 重生成 `REGENERATION` | 原产出标识、原拒绝记录 id（必须可解析到）、已通过部分清单（每项含证据与复用方式）、`briefedWithInventory=true` | `schema/decision/regeneration.schema.json` |
| 监测 `MONITORING` | 逐项覆盖固定清单 M1–M4（顺序与标题不得改写）、每项带证据、`outcome` 与逐项结果一致 | `schema/decision/monitoring.schema.json` |

仓库文件：

- `schema/decision/{rejection,regeneration,monitoring}.schema.json`
- `schema/decision/checklist-v1.json` —— **固定监测清单**（提示词原文，M1–M4）
- `src/main/java/dev/unimute/decision/DecisionRecordValidator.java` —— schema 校验 + 语义校验
- `src/main/java/dev/unimute/decision/{Checklist,CommandCatalog}.java`
- `src/main/java/dev/unimute/schema/JsonSchemaLite.java` —— 仓库内 JSON Schema（2020-12 子集）解释器；遇到不支持的校验关键字直接抛错，避免“写了没生效”
- `contracts/verification-commands.json` —— 修正指令可引用的验证命令目录（与 `build.gradle` 任务交叉校验）
- `records/round1/monitoring-0001.json` —— 第一轮真实监测记录
- `src/test/resources/records/valid/` —— 三类正向样本
- `src/test/resources/records/invalid/` —— 8 个负向样本（空泛理由、未知条款、未知命令、空清单、孤立重生成、漏项、乱序、结论矛盾）
- `src/test/java/dev/unimute/decision/DecisionRecordSchemaTest.java`

验证：

```bash
./gradlew test --tests 'dev.unimute.decision.DecisionRecordSchemaTest'
```

代码里逐条解析记录（不只测试）：

```java
DecisionRecordValidator.validateDirectory(Path.of("records/round1"))  // 空 = 全部合法
DecisionRecordValidator.validate(singleRecordPath)                    // 返回 problems 列表
```

**本轮没有真实的 `REJECTION` / `REGENERATION` 记录**，因为本轮没有子 AI 产出可拒。不虚构记录：
这两类格式的有效性由 schema + 8 个负向样本证明（每个负向样本都必须被拒绝，否则测试失败）。

---

## 4. 任务 4：最小中间表示规范 v1 + 转换契约测试

样本：一个 Fabric 模组，含一个入口点、一个 Mixin 配置、一条依赖声明。

仓库文件：

- `schema/umir-v1.schema.json` —— **规范唯一权威载体**（字段、类型、必填/可选、`unmappedDeclarations.maxItems=0`）
- `docs/ir-spec-v1.md` —— 字段表 + 确定性规则 + 能力边界 + 拒绝规则
- `src/main/java/dev/unimute/ir/UmIr.java` —— 类型化模型，构造即校验
- `src/main/java/dev/unimute/convert/FabricConverter.java` —— 转换器**骨架**（白名单能力集）
- `src/main/java/dev/unimute/convert/{SourceJar,MixinClassReader,ModDefectSignal}.java` —— 制品读取、Mixin 注解/选择器读取
- `src/test/java/dev/unimute/convert/ConverterContractTest.java`
- `src/test/java/dev/unimute/spec/IrSpecDocTest.java` —— 文档字段表与 schema 双向一致
- `src/test/java/dev/unimute/testsupport/ModJarBuilder.java` —— 构造真实 jar（条目为真实编译的 `.class`）

验证：

```bash
./gradlew test --tests 'dev.unimute.convert.*' --tests 'dev.unimute.spec.*'
```

契约测试覆盖：

| 断言 | 执行器 |
| --- | --- |
| 必填字段齐全、类型正确（并被 schema 接受） | `#convertsMinimalFabricModToSchemaCompliantIr` |
| 每个派生元素带溯源（CLS-007） | `#everyDerivedElementCarriesProvenance` |
| 同一输入两次转换逐字节一致（CLS-008） | `#outputIsByteIdenticalAcrossRuns` |
| 出现未映射声明即拒绝，且 schema 拒绝这种 IR（CLS-006） | `#refusesWhenAnyDeclarationIsUnmapped` |
| 缺必填元数据 → `MOD_DEFECT`，不产出 IR | `#modDefectForMissingRequiredMetadata` |
| Mixin 类不在制品内 → `MOD_DEFECT` | `#modDefectForMixinClassAbsentFromArtifact` |
| 选择器缺描述符 → 记未映射并拒绝，不猜 | `#refusesAmbiguousInjectionSelectorInsteadOfGuessing` |

---

## 5. 任务 5：本清单

`docs/round1-delivery.md`（本文件）。

契约条款登记表与覆盖率门禁：`contracts/clauses.json` + `ClauseCoverageTest`
——每条条款的 `enforcedBy` 必须解析到**真实存在**的测试方法 / 已注册规则 / 存在的 schema 指针。

```bash
./gradlew test --tests 'dev.unimute.contract.ClauseCoverageTest'
```

---

## 6. 本轮明确没做的事

1. **没有完整转换器实现**。`FabricConverter` 是骨架：只覆盖 `docs/ir-spec-v1.md` 第 4 节白名单内的构造，
   白名单外一律记入 `unmappedDeclarations` 并拒绝。没有字节码改写、没有 Forge/NeoForge 转换器、没有运行期宿主。
2. **没有启用子 AI**（按提示词纪律 5）。
3. **没有实现并行分析**。只落实了并行的前提条件：输出排序键固定、与遍历顺序无关（CLS-008 已测）。
4. **没有写完整架构文档**，只写了规范、规则说明与本清单。

## 7. 已知缺口（写出来，而不是留着以后被发现）

1. `SC003` 只识别 `== null` / `!= null` 守卫；`Objects.isNull(...)`、`Optional.isEmpty()` 形式的提前返回不在覆盖内。
2. 依赖 `versionRange` 在 v1 只做无损搬运，不做语义判断与替代。
3. Mixin `@Inject` 选择器必须含方法描述符，否则拒绝（`class.method()V` 形式才可解析）。
4. 冲突判定 v1 只覆盖 `OVERWRITE` 排他策略；`INJECT`/`REDIRECT` 的重叠语义留到第二轮。
5. `refmap`、`accessWidener`、`client`/`server` Mixin 子列表等真实模组常见构造尚未映射，遇到即拒绝——
   这是刻意的默认拒绝，不是遗漏。
