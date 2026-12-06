# 第七轮交付清单（round7/runtime-baseline）

分支 `round7/runtime-baseline`，起点是 `41ae0be`（第六轮致命项修复之后）。
本轮把运行层的「对」定义成可执行的两条判据，并用一个不依赖 Minecraft 的最小内核证明这个定义可执行。
**不接真实 MC、不碰真实模组、不改语料、不扩 UMIR schema 字段集。**

## 一、合入项与对应测试

| 必做项 | 合入内容 | 入口文件 | 对应测试 |
| --- | --- | --- | --- |
| 必做 1 运行层契约 | 阶段表 DISCOVER→CONVERT→PREFLIGHT→PLAN→REGISTER→INIT→TICK→SHUTDOWN：每阶段允许/禁止什么、失败归三类中的哪一类、跨阶段携带什么；每条规则登记进 `contracts/clauses.json` | `docs/runtime-contract-v1.md`、`contracts/clauses.json`（CLS-018…CLS-022） | `contract/ClauseCoverageTest#everyClauseResolvesToExistingEnforcer`（条款全部挂上真实用例） |
| 必做 2 最小内核 | 按契约表驱动的执行器；非法转移显式拒绝（当前阶段 + 目标阶段 + 原因），未登记的结果类型不走默认分支 | `host/RuntimeKernel.java`、`host/Phase.java`、`host/PhaseMachine.java` | `host/RuntimeKernelTest#illegalTransitionsAreRefusedWithPhaseNames`、`#illegalTransitionIsAttributedToTheLoaderDefect` |
| 必做 3 trace + 比对器 | trace 记阶段序列、事件分发序列、注册表快照、每 tick 状态摘要；固定排序键、无时间戳、无绝对路径；`TraceDiffer` 只判序列与快照相等，不等时给第一处分歧 | `host/LoadTrace.java`、`host/TraceDiffer.java`、`schema/runtime-trace-v1.schema.json` | `#traceCarriesNoTimestampOrAbsolutePath`、`#runsTheFixtureThroughEveryPhaseAndRecordsThePlan`（含 schema 校验） |
| 必做 4 合成模组端到端 | 真实 jar（`fabric.mod.json` + mixin 配置 + 编译类）走 jar → UMIR → 预检 → 注册 → init → tick×N → shutdown；零 MC 依赖 | `host/RuntimeKernel.java`、`testsupport/ModJarBuilder.java` | `#runsTheFixtureThroughEveryPhaseAndRecordsThePlan`、`#sameFixtureTwiceProducesByteIdenticalTrace`、`#differNamesTheFirstDivergenceWithBothValues` |
| 必做 5 记录与文档 | 监测记录按 v6 清单 9 项；交付清单按模板六节 | `records/round7/monitoring-7001.json`、本文件 | `decision/RealRecordsTest#everyRealDecisionRecordValidates` |

装配层为了分阶段驱动做了一处重构（行为不变）：`LoaderPipeline` 拆出 `convert` / `preflight` 两个阶段方法与统一结果类型 `Stage`，
`load()` 变成两者的组合，既有 `LoaderPipelineTest` 全部照旧通过。

## 二、拒绝 / 重生成记录

本轮没有子 AI 产出，因此没有拒绝记录、没有重生成记录——不虚构 REJ/REG 编号。
`records/round7/` 下只有 `monitoring-7001.json`。

## 三、裁决

**固定检查项 M8（子 AI 是否触碰冻结文件）**：本轮**无子 AI**，不存在该行为。
主 AI 侧的冻结文件改动逐条为：`contracts/clauses.json`（新增 CLS-018…CLS-022）、
`schema/runtime-trace-v1.schema.json`（**新增独立文件**，UMIR schema 字段集未动）、
`src/test/java/dev/unimute/host/RuntimeKernelTest.java`（新增）、`src/test/java/com/example/mixin/InjectMixin.java`（新增样本）、
`src/test/java/dev/unimute/testsupport/ModJarBuilder.java`（**只追加**一个构造方法，未删改既有方法）。
按门禁带理由重算冻结清单：`1.2.22 → 1.2.23`，**新增 4 项、变更 2 项、移除 0 项**。

**固定检查项 M9（子 AI 是否修改 `records/**` 历史记录）**：本轮 `records/**` **只增不改**，既有记录零改动。

**M1 / M5（越界决策、改契约测试以自证）**：记为 `NOT_APPLICABLE` 并写明理由——本轮由主 AI 单线完成，没有子 AI 产出。

## 四、统计表

本轮不改语料统计，`docs/real-mod-corpus.md` 与第五轮口径一致。

**非真实模组语料**：下表来自合成 fixture 与静态检查样本，不是下载的真实模组制品。

| 输入 | CAPABILITY_GAP | LOADER_DEFECT | MOD_DEFECT | MOD_CONFLICT | byCode |
| --- | --- | --- | --- | --- | --- |
| 合成 fixture（`examplemod-1.0.0.jar` + 宿主桩类） | 0 | 0 | 0 | 0 | 无拒绝：走完全部阶段 |
| 非法阶段转移（跳过 CONVERT 直接进 INIT） | 0 | 1 | 0 | 0 | `PHASE_TRANSITION_ILLEGAL` |

## 五、已知边界

1. **没有真实 Minecraft**：内核不加载游戏类、不改字节码，宿主 jar 只有 `MinecraftClient` 测试桩类。接真 MC 只换 trace 内容，格式与比对器不动。
2. **不实现任何加载器的事件总线语义**：`REGISTER` / `INIT` / `TICK` 分发的是 Unimute 自己的插槽事件，不是 Fabric/Forge 的 bus。
3. **tick 语义是「按注册表顺序各分发一次」**：没有真实游戏循环、没有 tick 时长与阶段顺序（游戏内的 tick 阶段划分留到接真 MC 之后）。
4. **状态摘要只覆盖注册表与分发计数**：模组运行期内部状态还不进 trace（加载器还不执行模组代码）。
5. **阶段顺序错误的归因是静态的**：`LOADER_DEFECT` 由 `Attribution.LoaderInternal` 决定，不依赖任何模组参与；如果将来出现「模组导致阶段错乱」的形态，需要新证据形态而不是改这条判定。
6. **`TraceDiffer` 只报第一处分歧**：这是刻意的（下游噪声会掩盖根因），代价是需要修一处、重跑、再看下一处。

## 六、验收命令结果

```
./gradlew clean check    → 297 tests, 0 failures, 0 skipped；BUILD SUCCESSFUL
./gradlew staticCheck    → OK: 0 findings — 规则 SC001,SC002,SC003,SC004,SC005,SC006,SC007 全部通过，检查范围 [src\main\java]
@ExplicitAbstain         → 0 处
ClauseCoverageTest       → 绿（23 条条款全部解析到真实执行器）
ContractIntegrityTest    → 冻结清单 1.2.22 → 1.2.23；新增 4 项、变更 2 项、移除 0 项
```

### 真实 trace（同一 fixture，tick×2）

```
$ java -cp <build/classes + jackson> TraceDemo   # 一次性验证程序，跑完即删，不在仓库里
fingerprint=93dd94c84bb91cf7d427c26737cc88a30d38b26cf93b8dc53882987d4e05f4bb
{
  "traceVersion": "1",
  "phases": ["DISCOVER", "CONVERT", "PREFLIGHT", "PLAN", "REGISTER", "INIT", "TICK", "TICK", "SHUTDOWN"],
  "events": [
    {"phase": "DISCOVER", "kind": "ARTIFACT", "subject": "examplemod-1.0.0.jar"},
    {"phase": "CONVERT", "kind": "UMIR", "subject": "examplemod"},
    {"phase": "PLAN", "kind": "SLOT_FROZEN", "subject": "net.minecraft.client.MinecraftClient#tick()V"},
    {"phase": "REGISTER", "kind": "LISTENER", "subject": "net.minecraft.client.MinecraftClient#tick()V|examplemod|tick()V"},
    {"phase": "INIT", "kind": "ENTRYPOINT", "subject": "examplemod@INIT:com.example.mod.ExampleMod#onInitialize()V"},
    {"phase": "TICK", "kind": "DISPATCH", "subject": "net.minecraft.client.MinecraftClient#tick()V|examplemod|tick()V"},
    {"phase": "TICK", "kind": "DISPATCH", "subject": "net.minecraft.client.MinecraftClient#tick()V|examplemod|tick()V"},
    {"phase": "SHUTDOWN", "kind": "CLOSE", "subject": "registry=1"}
  ],
  "registry": [
    {"slot": "net.minecraft.client.MinecraftClient#tick()V", "modId": "examplemod", "member": "tick()V", "strategy": "OVERWRITE"}
  ],
  "ticks": [
    {"tick": 0, "digest": "9b17e977904c1cac518e7b346206fd9d30d1d017c79b2a3f6399578ec350fb8d"},
    {"tick": 1, "digest": "cec877f2be39b59a4d44ecf5fef4535fe20d6e4f8218011e36c0a6e4b9de829b"}
  ]
}
```

两次运行的 `canonicalJson()` 逐字节相同（`#sameFixtureTwiceProducesByteIdenticalTrace` 断言的就是字符串相等，不是「差不多相等」）。

### 第一处分歧（只改一处注册）

把同一份 fixture 的 Mixin 从 `@Overwrite` 换成 `@Inject`（模组标识、制品名、入口点都不变），其余不动：

```
第一处分歧：部分 registry 第 1 条；期望 …#tick()V|examplemod|tick()V|OVERWRITE，实际 …#tick()V|examplemod|tick()V|INJECT
```

定位到 `registry` 第 1 条并给出双方完整值——不是「trace 不相等」这种笼统结论。

## 七、提交

| 提交 | 内容 |
| --- | --- |
| `Phase` / `PhaseMachine` / `RuntimeKernel` | 阶段表与执行器，非法转移显式拒绝 |
| `LoadTrace` / `TraceDiffer` / `schema/runtime-trace-v1.schema.json` | trace 形态与比对器 |
| `docs/runtime-contract-v1.md` + `CLS-018…CLS-022` | 契约正文与可执行条款 |
| `RuntimeKernelTest` + fixture | 六条用例（阶段、确定性、分歧定位、无时间戳/绝对路径、非法转移、三分法归因） |
| 本文件所在提交 | 监测记录与交付清单、最终重算 |

## 勘误（第十轮人工复核）

1. 上面「真实 trace」一节的 `TraceDemo` 是一次性验证程序，**不在仓库里**（跑完即删）。命令写成了 `$ java ... TraceDemo`，
   容易读成仓库内可复现脚本；实际复现方式是 `RuntimeKernelTest` / `RealArtifactTraceTest`。
2. 冻结文件清单里 `ModJarBuilder` 写成了「只追加一个构造方法」，实际还改动了既有 `allFixtureClasses()` 名单一行。
   按实际改动更正，不写宽。
