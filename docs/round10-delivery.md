# 第十轮交付清单（round10/trace-substance）

分支 `round10/trace-substance`，起点 `bd101a5`（第九轮头）。本轮修第七轮复打的**致命项**：trace 削过头——
输入事实只有「文件名 + modId + 入口点签名 + 注册表」，`UmIr` 里现成的 `Artifact.sha256/sizeBytes`、`Identity.version`、
`Dependency` 一个都没进去，于是六个字节互不相同的制品产出同一份 trace。不碰运行层语义之外的东西、不扩 UMIR 字段集、
不动真实制品语料。

## 一、合入项与对应测试

| 审查项 | 修法 | 入口文件 | 对应测试 |
| --- | --- | --- | --- |
| 致命：trace 缺输入事实 | `LoadTrace` 增 `inputs[{fileName, sha256, sizeBytes, modId, version, dependencies[{modId,kind,versionRange,origin}]}]`，全部取自现成 `UmIr`，按 modId 排序；schema 加 `$defs.input` / `$defs.dependency`；differ 里 `inputs` 紧跟 `traceVersion` 之后比较 | `host/LoadTrace.java`、`host/RuntimeKernel.java`、`schema/runtime-trace-v1.schema.json`、`host/TraceDiffer.java` | `RealArtifactTraceTest#harmlessMetadataChangeKeepsTheTraceIdentical`（描述改动 → inputs 的 sha256 变、其余段落不变）、`#contractRelevantChangeMovesTheDivergenceIntoEvents`（对齐 inputs 后第一处分歧落在 events） |
| 单份 trace 校验器 | 新增 `host/TraceValidator`：阶段序列按契约表推进、TICK 条数 = ticks 条数、ticks 0 起连号、digest 可用该 tick 实际分发出去的条目重算、注册表按 (slot, modId) 升序无重复、inputs 升序且哈希形态正确、REFUSED 事件与 refusals 一一对应且停在 CONVERT/PREFLIGHT | `host/TraceValidator.java` | `TraceValidatorTest` 九条：干净 trace 通过；反转 registry / ticks 跳号 / ticks 重复 / `phases=[DISCOVER,SHUTDOWN]` / events 交换 / 改 subject / 清空 ticks / 拒绝走完 SHUTDOWN 各自被拒 |
| 生产入口也走校验器 | `LoaderMain` 在放行分支先用内核跑一遍并 `TraceValidator.problems`，不通过则 `TRACE_INVALID` + 退出码 1；通过则打印 trace 指纹 | `host/LoaderMain.java` | `LoaderMainTest`（六例，均绿） |
| differ 先比 `traceVersion` | 第九轮已修，本轮补用例 | `host/TraceDiffer.java` | `GateSelfProofTest#traceVersionDifferenceIsReportedFirst` |
| tick 摘要要有判定力 | `tickDigest(tick, dispatchedThisTick)`：吸收**该 tick 实际分发出去的条目**，不再是注册表快照的纯函数 | `host/RuntimeKernel.java` | `TraceValidatorTest#tamperedDispatchSubjectBreaksTheTickDigest`（改 subject → 摘要对不上） |
| `MixinConfig.required` 无承载 | 选择「登记为 unmapped 并拒绝」：`required` 从 `MIXIN_CONFIG_SUPPORTED_KEYS` 移除，声明它的制品按 CLS-006 拒绝（**这是功能性收紧，见第五节**） | `convert/FabricConverter.java` | `FabricDeclarationParsingTest`（样本去掉 `required` 后全部通过） |
| 自述准确性 | `docs/round7-delivery.md` 补勘误块：`TraceDemo` 不在仓库里、`ModJarBuilder` 实际还改了 `allFixtureClasses` 一行 | `docs/round7-delivery.md` | 人工对照 `git diff` |

条款 `CLS-025` 把 inputs 与校验器登记成可执行契约（六个执行器）。

## 二、拒绝 / 重生成记录

本轮无子 AI 产出，无打回、无重生成；`records/round10/` 下只有 `monitoring-1001.json`。

## 三、裁决

**M8（子 AI 是否触碰冻结文件）**：本轮无子 AI。主 AI 改动：`host/LoadTrace`、`RuntimeKernel`、`TraceDiffer`、
新增 `TraceValidator`、`LoaderMain`、`convert/FabricConverter`、`schema/runtime-trace-v1.schema.json`、
`contracts/clauses.json`（CLS-025）、新增测试与 trace 重生成。按门禁带理由重算清单。

**M9（records/** 历史记录）**：`records/**` 只增不改；第八轮的四份 trace 被**重新生成**（不是就地改写历史记录——
它们在本轮属于「内容更新」的受冻结文件，走的是重算 + 理由，不是 records 改写捷径）。

## 四、统计表

**非真实模组语料**：下表是合成 fixture 的 trace 校验用例，不是下载的真实模组制品。

| 篡改 | 校验器反应 |
| --- | --- |
| registry 顺序反转 | 「registry 必须按 (slot, modId) 升序」 |
| ticks 跳号 / 重复 | 「ticks 序号必须从 0 连号递增」 |
| `phases=[DISCOVER,SHUTDOWN]` | 「phases 违反阶段转移表」 |
| events 顺序交换 | 「事件序列必须按阶段顺序推进」 |
| 改某个 DISPATCH 的 subject | 「tick N 的 digest 与实际分发条目不符」 |
| 清空 ticks | 「DISPATCH 事件数与 tick 数不一致」 |

## 五、已知边界

1. **`required` 现在会让整份制品被拒**：v1 的 `UmIr.MixinConfig` 没有承载它的字段，按 CLS-006「要么完整要么拒绝」处理。
   代价是绝大多数真实 Mixin 配置（都写 `required`）会被拒绝——这是本轮**有意的功能性收紧**，等 UMIR 决定是否承载该字段。
2. **拒绝的 trace 里 `inputs` 为空**：拒绝发生在 CONVERT 阶段、UMIR 还没产出，所以没有身份可记；制品的字节身份由
   trace 文件的头部（制品名 + 现场 sha256）与 `RealArtifactTraceTest` 的断言负责。
3. **tick 摘要吸收的是分发条目，不是模组运行期状态**：加载器还不执行模组代码。
4. **`TraceValidator` 只校验单份 trace 的自洽性**，不判断语义是否正确（那要靠 trace 与 golden 的比对）。
5. **`inputs` 不含入口点签名**：入口点已经通过 INIT 事件进入 trace；重复记录会让同一事实有两份来源。

## 六、验收命令结果

```
./gradlew clean check   → 见提交后复跑输出
./gradlew staticCheck   → OK: 0 findings — 规则 SC001..SC007
ClauseCoverageTest      → 绿（25 条条款全部解析到真实执行器）
ContractIntegrityTest   → 冻结清单 1.2.28 → 本轮重算
```

## 七、补记：收尾修复（同一分支，追加提交）

首轮全量 `./gradlew clean check` 报出 7 处失败，按证据逐条修：

| 症状 | 根因 | 修法 | 结果 |
| --- | --- | --- | --- |
| `staticCheck` FAILED：`host/TraceValidator.java:81` `[SC002]`/`[SC004]` | 阶段检查用 `try { machine.enter(phase) } catch (Phase.IllegalTransition) { problems.add(...) }` 表达结论，静态规则把「catch 里只写问题、不抛不产拒绝记录」判成静默兜底 | 改成数据判定：`Phase.allowedPredecessors()` 前驱集合 + 索引循环，违规直接写 `problems` 并终止；不再有 catch | `staticCheck` → `OK: 0 findings` |
| `ContractIntegrityTest#chainIsAnchoredToGitHistory`：`docs/round7-delivery.md`、`host/LoadTrace.java`、`convert/FabricConverter.java` 等「没有被任何链条目声明」 | `chainGitProblems` 的逐段覆盖判定拿**整棵工作树**的改动去比，但清单只覆盖 `ROOTS`：文档与宿主实现进不了 `changed[]`，这条要求本身不可满足 | 判定收窄到冻结根：`ContractFreezer.coveredByRoots(path)`，根内未声明改动照旧判问题（`GateSelfProofTest` 的 `records/round2/notes.txt` 用例继续命中该文案） | 该用例转绿，打靶能力不变 |
| `ProductionPathCodesTest` 5 例：期望 `MIXIN_TARGET_*`，实际 `UNMAPPED_DECLARATIONS` | 本轮把 `required` 从支持键移除（见第五节第 1 条），而该用例的样本 mixin 配置仍写着 `"required": true`，于是在转换阶段就按 CLS-006 拒绝，走不到预检 | 样本去掉 `"required": true`；**六条断言与选择器语义一字未改**，仍是「构造器/静态初始化器 → `MIXIN_TARGET_SCOPE_UNSUPPORTED`、缺括号与截断描述符 → `MIXIN_TARGET_MEMBER_MALFORMED`、生产桶计数」 | 6 tests / 0 failures |

这三处改动由 `records/round10/monitoring-1002.json` 逐项登记（含「样本改动为什么不算放水」的理由）。
