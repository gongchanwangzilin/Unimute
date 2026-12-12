# 缺口诊断：`MIXIN_INJECTOR_UNSUPPORTED`（MixinExtras 家族）

**一行答案**：这顶「MixinExtras 能力缺口」的帽子下装的是三样东西 —— 真注入器 343 条（27 件，需要新写字节码变换）、
上游原版注入器 50 条（13 件，`@ModifyConstant`/`@ModifyArgs` 的解析器与变换**产品里已经有了**，卡在转换期的注解映射表没接线）、
以及根本不是注入器的元注解 64 条（23 件，`@Dynamic`/`@Intrinsic`/`@Coerce`/`@Group`/`@Implements`）。
**最便宜的一步不是写 MixinExtras，是先把后两类从这顶帽子下摘出去**：摘掉 114 条 / 23 件，代价是改一张名单加两条用例。

## 数据来源与口径（先说清楚，避免拿这组数当别的树的趋势）

- 语料产物：本机唯一的判分产物 `~/.capy/work/judge-reports-1ece6617/`（head `1ece6617c5`，batch 模式，45 件真实制品）。
  判分面口径见该目录 `README.txt`：对真实制品跑 `LoaderMain`，**只判不装载**，所以日志里 `APPLIED` 行恒为 0 条 ——
  凡本文提到「装了没有」，都不是这份数据能回答的（见末节未验证项）。
- 本文统计的是 `logs/batch.stdout` 里 `MIXIN_INJECTOR_UNSUPPORTED` 的缺口行：**457 条 / 49 个模组 id**（batch 会带上依赖闭包，
  模组 id 数大于制品件数）。
- **与派单里的「16 件 / 193 条」不一致**，我不拿它去凑。本机语料目录 `~/.capy/work/refm-jars` 现在是 0 件，
  判分产物只有上面这一份，所以我复现不出 193/16。结构（各注解谁多谁少、各占几件）是稳的；
  要绝对数对齐，请给那份 193/16 的产物路径，我按同一口径重算。
- 另有一份字节码侧的独立旁证（与我们的判分无关）：本机 49 个 jar 里 MixinExtras 注解出现的类数 ——
  `WrapOperation` 43、`ModifyExpressionValue` 21、`ModifyReturnValue` 15、`WrapMethod` 13、`WrapWithCondition` 9、
  `sugar/Local` 39、`sugar/ref/LocalRef` 10、`wrapoperation/Operation` 56。**同一族注解在两组独立数据里都是「WrapOperation 第一」**。

## ① 分布（457 条按声明名）

| 声明 | 条数 | 件数 | 性质 | 出现在哪些件（示例） |
| --- | --- | --- | --- | --- |
| `WrapOperation` | 150 | 20 | 真注入器 | badoptimizations / create / railway / porting_lib_* / fabric-api 若干子模组 |
| `ModifyExpressionValue` | 92 | 13 | 真注入器 | create / modernfix / badoptimizations / fabric-*-api-v1 |
| `Dynamic` | 49 | 20 | **不是注入器**（成员标记） | c2me 家族 / modernfix / porting_lib_* |
| `WrapWithCondition` | 45 | 9 | 真注入器 | create / iris / modernfix / porting_lib_* / supplementaries |
| `ModifyConstant` | 36 | 9 | **原版注入器，下游已实现** | architectury / lithium / iris / oculus / placebo / trinkets |
| `ModifyReturnValue` | 34 | 11 | 真注入器 | badoptimizations / create / modernfix / porting_lib_* |
| `WrapMethod` | 16 | 4 | 真注入器 | modernfix / porting_lib_* / railway |
| `ModifyArgs` | 14 | 6 | **原版注入器，下游已实现** | botania / iris / porting_lib_* |
| `Intrinsic` | 9 | 1 | **不是注入器**（自选择策略） | lithium |
| `ModifyReceiver` | 6 | 4 | 真注入器（MixinExtras 轻量版） | create / porting_lib_* / railway |
| `Coerce` | 3 | 3 | **不是注入器**（参数注解） | lithium / modernfix / sodium-extra |
| `Group` | 2 | 1 | **不是注入器**（注入器编组） | create |
| `Implements` | 1 | 1 | **不是注入器**（接口注入，另一族） | krypton |

按性质归并：

| 桶 | 条数 | 件数 | 判定 |
| --- | --- | --- | --- |
| 真注入器（要新写字节码变换） | 343 | 27 | 真能力缺口 |
| 原版注入器，下游已实现、转换期没接线 | 50 | 13 | **假债风险**（见 ④） |
| 非注入器（元注解/成员事实/另一族） | 64 | 23 | **记账口径错误** |

`@Local` / `@Share` / `@Pseudo` / `@Interface` / `@Debug` 在本轮日志里 **0 条**（它们要么走别的桶、要么被当成员事实处理），
所以「sugar 族」不是当前的记账问题 —— 但它是 MixinExtras 落地时的依赖（见 ⑤）。

## ② 产出点（`git grep -n MIXIN_INJECTOR_UNSUPPORTED`）

| 位置 | 作用 |
| --- | --- |
| `src/main/java/dev/unimute/convert/GapLedger.java:202-204` | 判决点：声明名命中名单 → 返回这枚码 |
| `src/main/java/dev/unimute/convert/GapLedger.java:44-62` | **名单本体**（18 个简单名，三类混装） |
| `src/main/java/dev/unimute/convert/MixinClassReader.java:389` | 声明来源：`classifyUnhandled(...)` 把所有未映射的 Mixin 家族注解记成 `unmappable` |
| `src/main/java/dev/unimute/convert/MixinClassReader.java:63-76` | **转换期映射表**：`@Overwrite` / `@Accessor` / `@Invoker` / `@Inject` / `@Redirect` / `@ModifyArg` / `@ModifyVariable` —— 只有这 7 个 |
| `src/main/java/dev/unimute/convert/MixinClassReader.java:111-112` | 家族判据是**包前缀**（`Lorg/spongepowered/asm/mixin/`、`Lcom/llamalad7/mixinextras/`），所以 `@Dynamic` 这类元注解也会落进来 |
| `src/main/java/dev/unimute/failure/CapabilityGapCodes.java:167` | 枚举定义 |
| `src/main/java/dev/unimute/failure/CapabilityGapCodes.java:743`、`:968` | 登记表 / 家族映射 |
| `src/main/java/dev/unimute/failure/CodeLabels.java:424` | 归属 `LOADER_DEBT` |
| `docs/refusal-codes.json:91` | 玩家可见文案（`CLS-005`） |
| `docs/known-gaps.md:27` | 文档口径（只列了四个注解名，实际名单 18 个） |

## ③ 上游语义：每个注解等价的字节码改造

| 注解 | 字节码等价改造 | 复用我们已有的哪一步 |
| --- | --- | --- |
| `@WrapOperation` | 每个匹配的 `INVOKE`/`FIELD`/常量指令点，替换为「构造 `Operation<T>` 实例（捕获原参数）→ 连同原参数一起传给 handler → 用 handler 返回值替换原指令结果」。handler 里调 `original.call(args…)` 零次/一次/多次都合法，这是我们无法用静态替换表达的根源 | 注入点定位（`InjectionPoint`/`AtKind`）+ `Redirect` 的替换落点 |
| `@ModifyExpressionValue` | 每个匹配点包一层 handler：`原值 → handler(原值, …)` | 同 `@Redirect` 的 INVOKE 定位，落点从「调用」改成「结果」 |
| `@ModifyReturnValue` | 目标方法每个 `RETURN` 前插 `handler(result)`，返回值换成 handler 结果 | 等价于 `@Inject(at=RETURN)` + `CallbackInfoReturnable.setReturnValue`，**不需要新的注入点解析** |
| `@WrapWithCondition` | 每个匹配点替换为 `if (handler(...)) <原指令>`，返回 `false` 就跳过原调用 | `@Redirect` 定位 + 一条条件跳转 |
| `@WrapMethod` | 整个目标方法体被「改名 + 包裹」：原体搬进私有方法，handler 拿到 `Operation` 决定调几次 | `@Overwrite` 的方法体接管 + `Operation` |
| `@ModifyReceiver` | 匹配 `INVOKE` 的 receiver 替换为 handler 返回值 | `@Redirect` 定位（只替换栈顶 receiver，不替换整个调用） |
| `@ModifyConstant`（原版） | 匹配的常量指令替换为 handler 返回值 | **已实现**：`inject/ModifyConstantParser`（`InjectionKind.MODIFY_CONSTANT`） |
| `@ModifyArgs`（原版） | 匹配 `INVOKE` 的实参列表换成 handler 填充的 `Args` 对象 | **已实现**：`inject/arg/ArgInjectionParser` 认 `ModifyArgs` 描述符 |
| `@Local` / `@Share`（sugar） | handler 签名尾部追加局部变量引用参数；`LocalRef<T>` 家族是可写句柄 | 我们已有 `inject/LocalsCapture`，但需要运行期 `LocalRef` 类型 |

`@Dynamic`（49 条）没有字节码改造：它标记「这个方法是动态生成的」，语义是**抑制**「目标里找不到该方法」的检查。
`@Coerce`（3 条）是 handler 参数上的类型强转许可。`@Group`（2 条）是注入器编组（fail-soft 备选），
我们的 `inject/InjectionGroup` 已有对应概念。`@Intrinsic`（9 条）是「用 handler 方法体整体替换目标方法体」的自选择策略。
`@Implements`（1 条）是给目标类加接口（与 `host/InterfaceInjection` 同族但注解通道当前无人消费）。

## ④ 我们缺哪一步（分层，别把「记账」当成「变换」）

1. **转换期（真正的闸门）**：`MixinClassReader` 的注解→策略表只有 7 个，MixinExtras 六族与 `@ModifyConstant`/`@ModifyArgs`
   全部落 `classifyUnhandled` → `unmappable` → `GapLedger` 记债。这一步决定了「这条声明进不进 IR」。
2. **IR**：`ir/UmIr.java:47` 的 `InjectionStrategy` 只有 7 个值（`OVERWRITE/INJECT/REDIRECT/MODIFY_ARG/MODIFY_VARIABLE/ACCESSOR/INVOKER`），
   `schema/umir-v1.schema.json:411` 那份枚举是同一套。要新增策略就是**契约改动**（只有主能做）。
   但注意：**注入层并不消费 `UmIr.Injection`** —— `host/InjectionWiring` 是按 `UmIr.MixinConfig#mixins()` 取到类字节，
   再交给 `InjectionEngine` 自己从字节码重扫注解。所以 IR 扩项影响的是「记账一致」，不是「变换可行性」。
3. **注入层（零件齐）**：`inject/InjectionEngine.java:91-96` 注册了 8 个 parser（含 `ModifyConstantParser`），并显式把
   `@ModifyArg`/`@ModifyArgs`/`@ModifyVariable` 委托给 `ArgInjectionParser`；`InjectionKind.MODIFY_CONSTANT` 存在且实现了常量置换。
   **也就是说 `@ModifyConstant`/`@ModifyArgs` 这两族在注入层是「能解析、能变换」，唯独转换期不把它们写进 IR，
   于是账上照旧记一笔债。** 如果装载运行里这两族确实 APPLIED，那这 50 条就是**假债**（记「我们没做」，实际做了）。
4. **运行期类型（MixinExtras 的前置）**：仓库里**没有** `src/main/java/com/llamalad7/**` 垫片（目录不存在）。
   而语料里 `wrapoperation/Operation` 出现在 56 个类的签名上、`sugar/ref/LocalRef` 10 个、`sugar/Local` 39 个类。
   按「上游运行期类型由我们自己提供」的规矩，这些类型必须由我们实现，否则 handler 一被调用就是 `NoClassDefFoundError`。
   这是 L5 的活，也是 `@WrapOperation` 一族无论怎么改都绕不开的前置。

## ⑤ 预计要改的类（只列文件，不写实现）与建议落地顺序

**文件清单**

| 层 | 文件 | 改什么 |
| --- | --- | --- |
| 记账 | `convert/GapLedger.java`（名单 :44-62、判决 :202） | 名单按三类拆桶；非注入器不得再落到这枚码 |
| 转换 | `convert/MixinClassReader.java`（:63-76 映射表、:389 classifyUnhandled、selector 收集） | 接线已实现的两族；新注入器的策略与 `at` 元素 |
| 转换 | `convert/member/MemberAnnotations.java` | `@Dynamic` 落成员事实；`@Local`/`@Share` sugar 事实 |
| 契约 | `ir/UmIr.java:47`、`schema/umir-v1.schema.json:411`、`contracts/clauses.json`（CLS-005） | 新策略枚举与条款执行器（**主**） |
| 注入 | `inject/InjectionEngine.java:91-96`（注册表与 kind 分发） | 新 parser 注册 |
| 注入 | `inject/ModifyConstantParser.java`、`inject/arg/ArgInjectionParser.java` | 仅接线，不改语义 |
| 注入 | 新增 `inject/wrap/WrapOperationParser.java`、`ModifyExpressionValueParser.java`、`ModifyReturnValueParser.java`、`WrapWithConditionParser.java`、`WrapMethodParser.java`、`ModifyReceiverParser.java` | 新变换 |
| 垫片 | 新增 `src/main/java/com/llamalad7/mixinextras/**`（`wrapoperation/Operation`、`sugar/Local`、`sugar/Share`、`sugar/ref/Local*Ref`） | 运行期类型（**L5 归属**） |
| 文案 | `docs/refusal-codes.json`、`docs/known-gaps.md:27` | 名单拆分后同步口径 |
| 判决 | `failure/CapabilityGapCodes.java`（若拆细码，如 `MIXIN_INJECTOR_RECORDED_ONLY`） | 只在确实要分「没做」与「做了没记账」时才加 |

**建议顺序（按「解锁件数 / 成本」）**

1. **摘假债（最便宜，先做）**：`@ModifyConstant`（36 条 / 9 件）+ `@ModifyArgs`（14 条 / 6 件）接入转换期映射表，
   并**先做一次装载运行确认这两族到底有没有 APPLIED**。
   - 若已 APPLIED → 是记账 bug，改名单 + 一条用例即可退账（不动变换）。
   - 若没 APPLIED → 说明注入层虽然能解析，但少了某一步（`@ModifyArgs` 走 `Args` 填充路径、`@ModifyConstant` 走常量置换），
     补那一步，成本仍然远低于 MixinExtras。
2. **摘口径错误**：`@Dynamic`、`@Coerce`、`@Group`、`@Intrinsic`、`@Implements` 移出注入器名单（64 条 / 23 件）。
   其中 `@Dynamic` 最要紧 —— 49 条 / 20 件，它只是成员标记，一条变换都不用写，却占了这顶帽子 10.7%。
3. **`@ModifyReturnValue`（34 条 / 11 件）**：真注入器里最便宜的 —— 我们已有 `@Inject(at=RETURN)` 与
   `CallbackInfoReturnable.setReturnValue`，只是把它包装成「模组不用写 CallbackInfo」的形态，注入点解析一步都不用新增。
4. **`@ModifyExpressionValue`（92 条 / 13 件）+ `@WrapWithCondition`（45 条 / 9 件）**：都复用 `@Redirect` 的 INVOKE 定位器，
   区别只在「替换点」是结果还是条件跳转。
5. **`@WrapOperation`（150 条 / 20 件）**：件数最多、成本也最高（要 `Operation` 垫片 + 合成类 + 允许零次/多次调用）。
   它应排在 3、4 之后，因为 3、4 会先把注入点定位这一层跑熟。
6. **`@WrapMethod`（16 条 / 4 件）、`@ModifyReceiver`（6 条 / 4 件）、`@Local`/`@Share` sugar**：放最后。

**前置提醒**：第 5 步之前必须先有 `com/llamalad7/mixinextras/**` 垫片，否则改完也跑不起来；
垫片属 L5，跨层需要主/队长排期。

## 未验证项（不装懂）

- 「`@ModifyConstant` / `@ModifyArgs` 在装载运行里是否已经 APPLIED」：**未验证**。判分产物只判不装载（`APPLIED` 行 0 条），
  我是从代码路径（`InjectionEngine` 注册表 + 转换期未接线 + 注入层按字节码重扫）推的。要证死需要一次 `HostLauncher` 装载运行。
- 「16 件 / 193 条」的复现：**未做到**（见开头口径）。本文用的是 457 条 / 49 个模组 id 的那份产物。
- `@Implements` 是否已被 `host/InterfaceInjection` 消费：**未验证**。仓内没有任何代码引用
  `Lorg/spongepowered/asm/mixin/Implements;` 描述符，所以我按「未消费」记；但 `InterfaceInjection` 是否存在第二条通道，我没读完。
