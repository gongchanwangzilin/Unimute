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

## 二·五、A4 注入落点：两笔待做（2026-12-12）

- **方法体 `Code` 字节的直接比较需要一个自写的 class 读取器**：用户口径的主判据是「先比方法体字节的 sha256」，
  而本仓 ASM 9.11.1 的 `ClassReader` 没有 `readBytecode(MethodNode)`（`javap` 只列
  `readBytecodeInstructionOffset`），取不到 `Code` 属性原文。今天的形态是
  **类文件级 sha 快路径 + 归一化慢路径**：类字节与成员键都相同（即同一个方法）才短路，
  否则逐条比归一化后的指令与操作数。
  为什么够用：判据仍是「代码是否一样」，语义上与 `Code` 字节比较等价（唯一的差别是类字节相同但成员不同时不短路——
  那是必须的，同一个类里两个不同处理器的类文件当然相同而方法体可以完全不同）。
  代价：双加载器上两份混入是**不同的类**，类字节必然不同，常见形态仍走慢路径，**不是 O(1)**。
  要拿到 O(1) 就得实现那个读取器（独立一笔）。
- **同一落点上两条不同注入的「指令级合成」**：一条指令只能被替换一次，第二条注入找不到可改目标，
  所以本层只做「代码相同 → 一份代码两个名字」与「代码不同 → 玩家选择」。
  「相同前缀 + 不同后缀合成一段新代码」需要指令级重写与语义等价校验，不是本层的重构。

## 三、加载器自己的不变量还没接进运行路径

这些不影响判决，但会让「听起来有据」变成「其实没人看」：

- `LoadReport.abandonedLines()` / `CapabilityGap#carryReport` 模型建好，只有测试在调；
  启动摘要与 Mods 屏要读同一份对象。
- `convert/GapLedger:343` 的 `reconcile` 把声明总数写成 `carried + gaps.size()`，
  那条「差值 ≠ 0 就抛」的不变量因此恒等于 0——**对账从上线起没生效过**，
  在此之前报表里的缺口数只当「代码算出来的值」，不当对过账的数。
- `scripts/sandbox-run.sh:160` 把 `exit=1` 直接记 `refused`、不看判决行 → 崩溃与拒绝同形。
  在这条修好之前，批量跑出来的「全部被拒」都要先怀疑脚本。

## 四、明确不在范围内

威胁模型只覆盖①恶意/畸形模组输入（必须显式拒绝 + 有码 + 不崩溃）②正常模组不许误判。
**不在范围内**：需要改本地 `.jar`、伪造构建环境才能触发的形态（删校验器、替换重算链、篡改记录）——
不修，只写已知边界。这类「绕过」不算靶。
