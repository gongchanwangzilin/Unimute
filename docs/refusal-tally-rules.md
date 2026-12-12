# 拒绝统计的归属规则（RefusalTally）

本文固定第四轮的两件事：多条件同时成立时一条拒绝记录**只进一个桶**的归属规则，以及两个插槽解析码
（`MIXIN_TARGET_MEMBER_MALFORMED` / `MIXIN_TARGET_SCOPE_UNSUPPORTED`）在生产入口上的可达性结论。

执行器：`dev.unimute.failure.RefusalTally`，规则的唯一实现处是 `RefusalTally.bucketOf(LoadRefusal)`。
码表登记处：`dev.unimute.failure.CapabilityGapCodes`。

## 1. 选定的口径

**一条拒绝记录只进一个桶，优先级 `CAPABILITY_GAP` → 其它按 `kind()`。**

即：`CapabilityGapCodes.isCapabilityGap(code)` 命中时进 `CAPABILITY_GAP`，无论它的
`LoadRefusal.kind()` 是 `LOADER_DEFECT`、`MOD_DEFECT` 还是 `MOD_CONFLICT`；其余记录按 `kind()` 落桶。

由此得到四条可执行的不变量（`RefusalTallyTest` 逐条断言）：

1. `total()` 等于各桶计数之和，也等于输入拒绝记录条数；
2. 同一个 `LoadRefusal` 在四个桶的 `in(bucket)` 里出现**恰好一次**（不重复计数）；
3. `byCode()` 各计数之和等于 `total()`；
4. 桶顺序固定为 `Bucket` 的声明顺序（`EnumMap`），码顺序按字符串升序（`TreeMap`）；同样的输入换一种排列，
   `byBucket()`、`byCode()` 与每桶的多重集完全相等。`in(bucket)` 内部保留输入顺序，调用方的拒绝记录
   本身已定序（`MixinPreflight` 按 code/subject 排序），所以最终输出仍是确定的。

## 2. 为什么否决「多桶同时计数」

「能力缺口码 + 其它桶条件同时成立」的记录不是假想：`FailureClassifier` 校验的是归因证据**本身**是否完整
（`LoaderInternal` 可复现、`SingleModArtifact` 定位到制品内部、`ConflictWitness` 最小集成立），
它不校验「码与归因是否同类」。因此下面三种记录都能用公开 API 构造出来，并由
`RefusalTallyTest#capabilityGapCodeWinsEvenWhenAnotherBucketConditionAlsoHolds` 实测构造成功：

- 缺口码 + `Attribution.LoaderInternal`（`kind()` = `LOADER_DEFECT`）：`Refusals.capabilityGap` 的常规形态；
- 缺口码 + `Attribution.SingleModArtifact`（`kind()` = `MOD_DEFECT`）；
- 缺口码 + `Attribution.ConflictWitness`（`kind()` = `MOD_CONFLICT`）。

让一条记录同时进两个桶，会同时坏掉三件事：

1. **缺口数渗进缺陷数**。缺口是「加载器没实现」（CLS-005 的默认拒绝），缺陷是「加载器有 bug / 模组有 bug」。
   两类混计后，缺陷计数不再能被当作缺陷证据阅读——这正是 M6 要求独立计数的原因。
2. **总拒绝数大于拒绝记录条数**。`total()` 不再等于输入条数，审计者无法用「记录条数」核对统计表，
   任何以 `total()` 为分母的比例都失去意义。
3. **同一个对象被计两次**，`in(bucket)` 的并集出现重复元素，「每条拒绝对应一条记录」的对照关系断裂。

反过来，单桶归属的代价只有一条，而且必须写明：**缺口码下的 `kind()` 信息在统计口径里被压掉了**。
需要区分「缺口在归因上属谁」时，回到 `LoadRefusal.kind()` 逐条读，不靠桶计数。这是有意的取舍：
桶回答「这次拒绝是谁的问题导致没装上」，`kind()` 回答「按三分法证据它归谁」。

## 3. 未来新增码怎么归类

`CapabilityGapCodes` 的登记表是**唯一入口**：

- 新增一个 `MIXIN_TARGET_*` 能力缺口码，必须同时加进 `CapabilityGapCodes.Code` 枚举与 `REGISTERED` 清单，
  两者不一致会在类初始化时抛 `IllegalStateException`，`CapabilityGapCodesTest#registeredSetMatchesDeclaredCodesExactly`
  也会失败；
- 未登记的码不会进缺口桶。`CapabilityGapCodes.isCapabilityGap` 对未知码返回 `false`（不猜测），
  于是该记录按 `kind()` 落桶——缺口会静默落进缺陷桶。这条代价由
  `RefusalTallyTest#unregisteredCodeFallsToItsKindBucket` 用一条真实的模组缺陷码显式写出来。

由此推论：**新增缺口码而不登记 = 统计口径错误，且不会有任何运行时提示**。所以「登记」不是可选的文档动作，
它是本规则的一部分。

## 4. 生产可达性（必做 4）

判定通道只有一条：`LoaderPipeline.loadAgainstHostJar(List<Path> modJars, Path hostJar)`。
宿主 jar 在测试里合成（只含 `net/minecraft/client/MinecraftClient`），模组制品用 ASM 现场写出真实注解字节码
（`@Mixin(value = MinecraftClient.class)` + `@Inject(method = {...})`），选择器字符串原样写进注解。
执行器：`dev.unimute.preflight.ProductionPathCodesTest`。

### 4.1 `MIXIN_TARGET_SCOPE_UNSUPPORTED`：生产可达（已补能触发的生产输入）

结论：**可达，已用生产入口实测**。前置拦截码：无。

| 输入（`@Inject.method` 选择器） | 生产路径实际码 | 用例 |
| --- | --- | --- |
| `<init>()V` | `MIXIN_TARGET_SCOPE_UNSUPPORTED` | `ProductionPathCodesTest#constructorSelectorReachesScopeUnsupportedThroughThePipeline` |
| `<clinit>()V` | `MIXIN_TARGET_SCOPE_UNSUPPORTED` | `ProductionPathCodesTest#staticInitializerSelectorReachesScopeUnsupportedThroughThePipeline` |

链路是：`MixinClassReader` 只要求选择器含 `(`，构造器选择器照常记成注入目标 →
`MixinPreflight` 调注册表 → `JarInjectionTargetRegistry` 在格式检查之后、类解析之前判出范围限制。
两条记录的 `kind()` 都是 `LOADER_DEFECT`，但在 `RefusalTally` 里进 `CAPABILITY_GAP`，
即 `ProductionPathCodesTest#productionRefusalsOfBothCodesLandInTheCapabilityGapBucket` 断言的四桶计数 1/0/0/0。

### 4.2 `MIXIN_TARGET_MEMBER_MALFORMED`：分层可达——含括号的畸形选择器可达，缺括号的被前置拦截

结论：**可达，但只覆盖「含括号的畸形选择器」这一子集**；`MixinClassReader` 只要求选择器包含 `(`，
所以不含括号的选择器根本到不了注册表，被转换阶段以 `UNMAPPED_DECLARATIONS` 拦下。**没有放宽转换阶段的校验**。

| 输入（`@Inject.method` 选择器） | 生产路径实际码 | 用例 |
| --- | --- | --- |
| `(I)V`（缺方法名） | `MIXIN_TARGET_MEMBER_MALFORMED` | `ProductionPathCodesTest#malformedSelectorWithParenthesisReachesMalformedThroughThePipeline` |
| `tick()Vgarbage`（描述符夹带多余内容） | `MIXIN_TARGET_MEMBER_MALFORMED` | 同上 |
| `tick`（缺描述符括号） | `UNMAPPED_DECLARATIONS`（转换阶段） | `ProductionPathCodesTest#selectorWithoutParenthesisIsInterceptedBeforePreflight` |

`tick` 这条是本轮刻意锁住的分层：`MixinClassReader` 把 `injection-selector-without-descriptor` 记成未映射声明，
`FabricConverter` 因 `unmappedDeclarations` 非空按 CLS-006 拒绝，`MixinPreflight` 根本没有被调用。
用例同时断言拒绝列表里没有 `MIXIN_TARGET_MEMBER_MALFORMED`，防止将来有人为了让 MALFORMED 更"可达"
而去放宽转换阶段的校验——那会让没有描述符的选择器被猜成一个具体注入点，违反 CLS-006。

### 4.3 截断的描述符：拒绝码，而不是逃逸的运行时异常（第六轮修复）

`tick(`、`tick(I)`、`tick()`（有括号但描述符缺返回类型）这三种形态在第五轮**没有**给出
`MIXIN_TARGET_MEMBER_MALFORMED`，而是让 `LoaderPipeline.loadAgainstHostJar` 抛出
`java.lang.StringIndexOutOfBoundsException`：

```
at org.objectweb.asm.Type.getReturnType(Type.java:...)
at dev.unimute.preflight.host.JarInjectionTargetRegistry.canonicalDescriptor(JarInjectionTargetRegistry.java:248)
at dev.unimute.preflight.host.JarInjectionTargetRegistry.resolve(JarInjectionTargetRegistry.java:78)
at dev.unimute.preflight.MixinPreflight.collectUnresolvedTargets(MixinPreflight.java:79)
```

原因：`resolve` 只捕获 `IllegalArgumentException`，而 ASM 对截断描述符抛的是
`StringIndexOutOfBoundsException`（`Type.getReturnType` 直接对字符串取下标）。

**第六轮已修**：`resolve` 的捕获类型放宽到 `IllegalArgumentException | IndexOutOfBoundsException`——
这两类正好覆盖 ASM 的两个失败点（语法错误 / 下标越界），没有更宽。三种形态现在都在生产入口上得到
`MIXIN_TARGET_MEMBER_MALFORMED`（`FailureKind.LOADER_DEFECT`，缺口桶），detail 写明「描述符不合法」
以及 ASM 抛出的异常类型与消息。用例是
`ProductionPathCodesTest#truncatedDescriptorIsRefusedWithMalformedCode`（原
`truncatedDescriptorEscapesCanonicalizationAsRuntimeException` 断言的是缺陷本身，已按新行为改名并改断言）。

**异常与拒绝码的边界**（本文采用的口径）：输入来自制品内容时，一切不成立都必须是拒绝记录；只有
**环境故障**（文件系统读不动、进程被中断）才允许以异常终止。理由是判定的价值在于「哪一类证据导致拒绝」，
而运行时异常不带条款、不带 subject、也不进统计桶——它让一次默认拒绝变成一次崩溃，统计上完全隐身。

## 5. 测试映射

| 判定 | 用例 |
| --- | --- |
| 混合语料每条恰好一个桶、四桶之和 = 条数、桶互不相交、并集 = 输入、含同码多条 | `RefusalTallyTest#everyRefusalLandsInExactlyOneBucketOfAMixedCorpus` |
| 「表面同时满足两个条件」的输入可构造，且只进缺口桶一次 | `RefusalTallyTest#capabilityGapCodeWinsEvenWhenAnotherBucketConditionAlsoHolds` |
| 未登记码按 `kind()` 落桶（登记表是唯一入口的代价） | `RefusalTallyTest#unregisteredCodeFallsToItsKindBucket` |
| `byCode` 之和 = `total()`、顺序与输入排列无关 | `RefusalTallyTest#everyRefusalLandsInExactlyOneBucketOfAMixedCorpus` / `#countsDoNotDependOnInputOrder` / `#bucketAndCodeOrderingIsFixed` |
| 缺口不并入加载器缺陷（M6） | `RefusalTallyTest#capabilityGapsAreNeverFoldedIntoLoaderDefects` |
| `SCOPE_UNSUPPORTED` 生产可达（构造器 / 静态初始化器） | `ProductionPathCodesTest#constructorSelectorReachesScopeUnsupportedThroughThePipeline` / `#staticInitializerSelectorReachesScopeUnsupportedThroughThePipeline` |
| `MALFORMED` 生产可达（含括号的畸形选择器） | `ProductionPathCodesTest#malformedSelectorWithParenthesisReachesMalformedThroughThePipeline` |
| 缺括号选择器在转换阶段被拦截（分层锁住） | `ProductionPathCodesTest#selectorWithoutParenthesisIsInterceptedBeforePreflight` |
| 截断描述符被拒为 MALFORMED（不再抛运行时异常） | `ProductionPathCodesTest#truncatedDescriptorIsRefusedWithMalformedCode` |
| 生产路径上的这两个码进缺口桶 | `ProductionPathCodesTest#productionRefusalsOfBothCodesLandInTheCapabilityGapBucket` |

## 6. 已知边界与「只记录、不修」

- **`kind()` 与 `code()` 的一致性不做交叉校验。** `FailureClassifier` 放行「缺口码 + 非加载器归因」的组合，
  `RefusalTally` 也不拦。不在统计层加这条校验：统计的职责是计数，不是定责校验；在统计里加校验只会把
  分类器的漏洞藏进计数代码。是否要在 `FailureClassifier` 里禁止该组合（缺口码必须配 `LoaderInternal`）
  留给分类器的持有者判断。
- **`in(bucket)` 保留输入顺序而非内部排序。** 桶内顺序因此依赖调用方的序；`total()` / `byBucket()` / `byCode()`
  仍与顺序无关。这一不变式写在 `RefusalTally` 的类注释里。
- **截断描述符的崩溃已在第六轮修复**（4.3）：捕获类型放宽到 `IllegalArgumentException | IndexOutOfBoundsException`，比这更宽的 `RuntimeException` 故意不捕获——非这两类的运行时异常仍是缺陷，应当响亮地暴露。
- **`@Inject` 的 `at` 属性不被读取**（既有能力边界，非本轮引入）：真实 Mixin 的 `@Inject` 必带 `at`，
  转换器目前只读 `method`，因此本文的生产可达性结论对「选择器形态」成立，不覆盖 `at` 语义。

## 7. 降级通过（DEGRADED）与声明面对账

**判据先定、条款待挂**：本节由主导者在 2026-11-29 定，替换「`unmappedDeclarations` 非空即整件拒绝」的旧口径。
对应的条款修订（CLS-006 的收窄 + 新增降级条款）由 `主` 在 L2 转换器与 L5 阶段机落地之后挂接真执行器——
先改条款后写代码会造出引用不存在执行器的幽灵条款，`ClauseCoverageTest` 会直接挡下。

### 7.1 计分只许三栏

| 栏 | 含义 | 退出码 |
| --- | --- | --- |
| `PASS(clean)` | 声明面与承载面对账相等，零 gap | 0 |
| `PASS(degraded, N gaps)` | 整件可用，但有 N 条未承载声明进台账 | 0（**必须**在 stdout 打出台账） |
| `REFUSED(code)` | 命中下面四类整件拒绝之一 | `EXIT_REFUSED` |

分母固定为语料件数，**不得合成一个「通过率」**：`PASS(clean)` 与 `PASS(degraded)` 是两种可信度不同的结论。

### 7.2 整件拒绝只剩四类

1. **元数据缺失或不可读**：`ARTIFACT_UNREADABLE` / `MOD_METADATA_MISSING`。
2. **入口点类不存在**：`ENTRYPOINT_CLASS_ABSENT`。
3. **零可承载面**：一个 mixin 类都解析不到、注册与事件全不可解析、入口点全废。
4. **安全类**：路径穿越、压缩炸弹、配额超限、畸形描述符。

`UNMAPPED_DECLARATIONS` 不在其中：它退化为 `gaps` 台账里的一条记录，不再单独构成拒绝理由。

### 7.3 声明面与承载面必须对账

一件制品的 mixin 声明可能来自四条路径：`fabric.mod.json` 的 `mixins`、`mods.toml` 的 `[[mixins]]`、
`META-INF/MANIFEST.MF` 的 `MixinConfigs`、嵌套 jar 内的配置。判据是：

> **声明了 N 条 mixin 配置、承载到 M 个 mixin 类，则 `N - M > 0` 必须逐条进 gaps；M 为 0 而 N 大于 0
> 时不许判 `PASS(clean)`，必须出 `MIXIN_DECLARATION_MISSING` 并判 degraded 或 refused。**

没有这条对账，「声明面根本没读到」会以零声明的样子冒充干净通过——Forge 把 mixin 声明写在 manifest 里
就是这样整批丢掉的：9 件模组、≥112 个 mixin 类，制品却报 PASS、`skipped=0`、无一条 gap。

### 7.4 降级不是静默

放开的是整件拒绝，不是放开可见性：每条未承载声明都要有码（`CapabilityGapCodes` 登记）、声明原文、来源位置，
按码聚合计数，并在 stdout 的加载报告里单列 `DEGRADED` 行写明「N 条未承载，运行时可能缺 X 功能」。
只出现在 `verbose` 里视为未报告。

## 4. 2026-12-01 修订：`LOADER_SELF_DEFECT` 单列（覆盖第 1 节的优先级表述）

第 1 节写的「优先级 `CAPABILITY_GAP` → 其它按 `kind()`」在实现上读的是归因表 `OUR_DEBT`，
而 `OUR_DEBT` 同时装着两类不同的事：

- **加载器还没做**（能力缺口，待偿清单）；
- **加载器做了但做错了**（`TRACE_INVALID`、`ENTRYPOINT_NOT_REACHED`、`STAGE_OUTCOME_UNKNOWN`…）。

把后者印进 `CAPABILITY_GAP`，玩家与修的人读到的都是「这个功能还没实现」，于是去排期补功能，
而真正该做的是改一个 bug。所以桶改成五个：

| 桶 | 判据 | 对玩家说的话 |
| --- | --- | --- |
| `CAPABILITY_GAP` | **只**认 `CapabilityGapCodes.isCapabilityGap(code)` 为真 | 这个功能加载器还没做，记在待偿清单上 |
| `LOADER_SELF_DEFECT` | 归因表 `OUR_DEBT`，而上面那条为假 | 这个功能加载器做了，但做错了——是 bug |
| `LOADER_DEFECT` | 其余 `kind()==LOADER_DEFECT` | 加载器自身出了无法归因到任何模组的状态 |
| `MOD_DEFECT` | `MOD_DEFECT` | 模组自己的声明/字节有问题 |
| `MOD_CONFLICT` | `MOD_CONFLICT` | 两件制品撞车 |

实现只此一处：`RefusalTally.bucketOf`。判定顺序固定为「先问缺口表，再问归因表，最后看 `kind()`」，
**不许**再用「归因表说 OUR_DEBT ⇒ 缺口」这条捷径——那正是本次修订要拆掉的那条。

前文第 1 节的四条不变式依旧成立：一条记录只进一个桶、桶计数之和等于 `total()`、`byCode()` 之和等于
`total()`、输出与输入顺序无关。新增的只有「缺口与自缺陷不许合桶」这一条。
