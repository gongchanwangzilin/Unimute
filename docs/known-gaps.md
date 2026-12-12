# 已知缺口（当前轮）

**先读这一页，再看通过率。** 缺口是债，不是通过：`gaps>0` 的制品判决记 `REFUSED`（加载器自身的债），
不进通过率分子。只有四类算非加载器问题——模组冲突、模组重名、重复模组、不正常依赖。

每条都带码：码是唯一入口，报表按码聚合；码表在 `failure/CapabilityGapCodes`、
`failure/LedgerCodes`（注入台账，第三族）、`failure/Refusals`（制品级拒绝）。

## 一、能力缺口（加载器自身的债）

| 码 | 缺什么 | 现状 | 消解条件 |
| --- | --- | --- | --- |
| `ARG_TRANSFORM_UNIMPLEMENTED` | `@ModifyArg` / `@ModifyArgs` / `@ModifyConstant` 一类的参数与常量变换 | 落点能解析、改写未实现，逐条记台账 | 实现参数/常量改写并有字节码级正例 |
| `MIXIN_INJECTOR_UNSUPPORTED` | MixinExtras 注入族（`WrapOperation` / `ModifyExpressionValue` / `ModifyReturnValue` / `WrapMethod`） | v1 只做五版原版注解，遇到即记缺口 | 支持上述注解并落地字节码 |
| `LAUNCH_PLUGIN_UNSUPPORTED` | 上游启动插件（`META-INF/services/…`） | 看见了但没有那个阶段，记缺口 | 实现启动插件阶段 |
| `ENTRYPOINT_ARGUMENT_UNSUPPORTED` | 入口点描述符里的某类参数（宿主提供不了实参） | 记缺口并继续 | 宿主为该参数类型提供实参来源 |
| `MIXIN_TARGET_COVERAGE_UNPROVEN` | 成员级「加载器视野没覆盖到这个拼写」 | 与类级那档分开，不合并 | 成员投影覆盖该名字，转为可复查的否定 |
| `MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT` | 类级「加载器说不了它在不在」 | 归加载器自身债务、继续加载 | 索引在该命名空间上完整，转为 `…UNRESOLVED`（模组缺陷） |
| `CLAUSE_REGISTRY_UNAVAILABLE` | 打包启动里没有仓库根，条款表取不到 | 只影响「引用哪条条款」，拒绝记录照旧构造 | 入口 jar 随包带 `contracts/clauses.json` |

## 二、真实语料上的已知缺口

- **Forge 制品的 SRG 成员命名空间**：`touhoulittlemaid-1.5.3-forge` 一件 10 条缺口，其中 9 条是
  SRG 名称没投影到选择器上（`MIXIN_TARGET_SELECTOR_NAMESPACE_UNKNOWN` 一族）。其余 44/45 件转换零缺口。
  消解条件：把 SRG→intermediary 的成员级映射套到选择器与 `@Shadow` 成员上。
- **mojmap 类覆盖 7436 → 7411**：真实客户端 jar 上有 25 个类没被 mojmap 覆盖（`RealHostIndexTest` 正面判据）。
  在这 25 个类名被贴出并查明之前，任何「这个类不存在」的结论都要打折扣。消解条件：这 25 个类各自
  有类事实 + 成员表 + 索引键三样证据。

## 三、加载器自己的不变量还没接进运行路径

这些不影响判决，但会让「听起来有据」变成「其实没人看」：

- `LoadReport.abandonedLines()` / `CapabilityGap#carryReport` 模型建好，只有测试在调；
  启动摘要与 Mods 屏要读同一份对象。
- `convert/GapLedger:343` 的 `reconcile` 把声明总数写成 `carried + gaps.size()`，
  那条「差值 ≠ 0 就抛」的不变量因此恒等于 0——**对账从上线起没生效过**，
  在此之前报表里的缺口数只当「代码算出来的值」，不当对过账的数。
- `scripts/sandbox-run.sh:160` 把 `exit=1` 直接记 `refused`、不看判决行 → 崩溃与拒绝同形。
  在这条修好之前，批量跑出来的「全部被拒」都要先怀疑脚本。
- **五档装载顺序的第 1 档（机制修改）在生产路径上恒为假阴性**（`host/LoadOrder`，PR #424 落地）。
  ① 第 1 档靠三条间接证据判：mixin 目标类属于原版 / 注册进原版注册表 / 制品带 `data/minecraft/**` 覆盖。
  后两条由 `LoadOrder.Evidence#registersIntoVanillaRegistry` / `#overridesVanillaData` 回答，
  **生产路径上恒为 `Signal.UNKNOWN`**：原版类索引要到预检阶段才建立（装配层手上只有本次加载的模组类集合
  `LoadClassSet`），注册点扫描要读模组字节（`RegistrySiteScanner` 在运行期扫描，不在排序期）。
  ② 后果：机制修改类模组退到第 3 档（普通），只留一行「证据不足，按普通档」。
  这一档错位的加载期影响**有限但不为零**：同目标上的织入先后由 mixin 优先级（`MixinClass#effectivePriority`）
  决定，不由档位决定，所以不会因此新造注入顺序错误；影响是「机制类模组失去了相对普通档的提前权」，
  以及第 1 档在整个报表里恒为 0 件——一个永远不产出的档位看起来像「这批模组都不是机制修改类」，那是假绿。
  第 5 档不受影响：它的判据是「目标类属于本次加载的另一件制品」，`LoadClassSet` 就能回答，生产上是真判据。
  ③ 消解条件：把两个证据源接成 `LoaderPipeline` 的入参——原版类集合取预检阶段已有的宿主类索引
  （`preflight/InjectionTargetRegistry` 一侧的类集合，或装配层传入的 `HostClassIndex`），
  注册扫描取 `host/RegistrySiteScanner` 在转换后对模组字节的静态预计。接口与落点见
  `handoffs/a5-evidence-sources.md`。

## 四、明确不在范围内

威胁模型只覆盖①恶意/畸形模组输入（必须显式拒绝 + 有码 + 不崩溃）②正常模组不许误判。
**不在范围内**：需要改本地 `.jar`、伪造构建环境才能触发的形态（删校验器、替换重算链、篡改记录）——
不修，只写已知边界。这类「绕过」不算靶。
