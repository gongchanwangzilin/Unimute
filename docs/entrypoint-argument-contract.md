# 入口点参数契约：预检判定与运行时提供方（第五轮）

第四轮把 `@Mod` 类的构造器改成「记录字节码里实测的 descriptor」，于是 `(IEventBus;ModContainer)V`
这类带 NeoForge API 参数的描述符进了 IR。但当时没有任何契约回答两个问题：**运行期谁提供这些实参**、
**预检凭什么判定这个入口点可以加载**。本文把这两件事写死，执行器是
`dev.unimute.preflight.EntrypointArgumentPreflight`（判定）与 `dev.unimute.host.EntrypointArgumentProvider`
（运行时的提供方接口），码登记在 `dev.unimute.failure.CapabilityGapCodes`。

本文只定契约，不含「宿主已经能把带参构造器跑起来」的声明：宿主执行器未实现（见第 8 节）。

## 1. 判定：只有两个结论，没有中间态

预检对每个模组的每个入口点给出 `Accepted` 或 `Refused`，两个结果都是 sealed 类型
（`EntrypointArgumentPreflight.Result`），不存在「跳过这个入口点继续」的第三种出路。
判定顺序固定：

1. 入口点方法名是 `<clinit>` ⇒ `ENTRYPOINT_DESCRIPTOR_MALFORMED`（静态初始化器不能被当作入口点调用）；
2. 描述符能被 ASM 解析成方法类型 ⇒ 否则 `ENTRYPOINT_DESCRIPTOR_MALFORMED`
   （解析整段包在同一个 try 里：ASM 对截断描述符的失败点在 `getReturnType()` / `getArgumentTypes()`，
   不是 `getMethodType()`，漏包就会让畸形输入以运行时异常逃出预检）；
3. 方法名是 `<init>` 且返回类型不是 `void` ⇒ `ENTRYPOINT_DESCRIPTOR_MALFORMED`；
4. 逐参数问 `provider.supplies(类型名)`，任一个为否 ⇒ `ENTRYPOINT_ARGUMENT_UNSUPPORTED`；
5. 全部命中 ⇒ 产出一条 `Admission`（mod id、类名、方法名、描述符、参数类型列表），供审计与测试断言。

| 码 | 触发条件 | detail 必须包含的证据 | 条款 | 归因 | 统计桶 |
| --- | --- | --- | --- | --- | --- |
| `ENTRYPOINT_ARGUMENT_UNSUPPORTED` | 某个参数类型不在 `provider.suppliedTypes()` 内 | 缺哪些类型（排序后）、宿主目前能提供哪些类型、入口点位置 | CLS-004 | `LOADER_DEFECT`（`LoaderInternal`） | `CAPABILITY_GAP`（已登记 `CapabilityGapCodes`） |
| `ENTRYPOINT_DESCRIPTOR_MALFORMED` | 描述符不是合法方法描述符 / `<init>` 非 void / `<clinit>` | 入口点位置 + 具体不合法原因（含 ASM 异常类型与消息） | CLS-006 | `LOADER_DEFECT`（`LoaderInternal`） | `LOADER_DEFECT`（**不**登记为能力缺口） |

`ENTRYPOINT_ARGUMENT_UNSUPPORTED` 绝不判成 `MOD_DEFECT`：模组是合法的（FML 确实会注入这些参数），
缺的是宿主侧的实参来源。

**构造器的可见性与唯一性不在预检**：判定它需要制品字节码，转换器读 `@Mod` 类时已经判过
（零个或多个 public 构造器 ⇒ `NEOFORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE`），预检只判 IR 里已记录的形态
与参数类型。这条分工写在两个类的文档里，避免两处各判一半。

## 2. 运行时提供方接口

```java
public interface EntrypointArgumentProvider {
    Set<String> suppliedTypes();                                    // 唯一的能力声明源
    default boolean supplies(String internalTypeName);               // 默认直接读 suppliedTypes()
    Object[] argumentsFor(String ownerClass, String descriptor);      // 按描述符顺序给出实参
    static String typeName(org.objectweb.asm.Type argumentType);      // 两侧共用的类型命名
}
```

`typeName` 的取值规则：对象类型用内部二进制名（`net/neoforged/bus/api/IEventBus`），基本类型与数组用
描述符文本（`I`、`[Ljava/lang/String;`）。预检与运行时都调这一处，避免同一个参数在两侧写成两个名字。

宿主的实现是 `dev.unimute.host.NeoForgeEntrypointArguments`：

- `SUPPLIED_TYPES` 是**唯一声明表**，`suppliedTypes()` 直接返回它；
- `declared()` 给出「只有声明、没有实参来源」的实例，启动装配用它做预检；
- `with(类型, 来源)` 为已声明类型安装实参来源，**清单外的类型一律拒绝**
  （否则运行时可以偷偷扩写能力，重新打开「预检说不行、运行时其实行」的反向漏洞）；
- `argumentsFor` 遇到未声明类型抛 `IllegalArgumentException`，遇到「已声明但没装来源」抛
  `IllegalStateException` 并点名缺哪个类型——不允许用占位对象顶替（那会让入口点带着假总线跑起来）。

### 2.1 「同一声明源」是结构性的，不是约定

预检组件里**没有任何类型清单**：它只调 `provider.supplies(...)`，detail 里的「宿主目前能提供」也来自
`provider.suppliedTypes()`。换一个 provider，判定随之改变——`EntrypointArgumentPreflightTest#preflightJudgmentFollowsTheProvidersDeclarationInsteadOfAnInternalList`
用一个只提供 `IEventBus` 的 provider 证明：`(IEventBus)V` 通过、`(IEventBus, ModContainer)V` 被拒绝并点名
缺 `ModContainer`。

`LoaderPipeline` 在预检阶段持有同一个 `NeoForgeEntrypointArguments.declared()` 实例；执行器落地时必须使用
同一实例（或同一声明表）装配对象来源，否则 `argumentsFor` 会以 `IllegalStateException` 失败——这是有意的
响亮失败，而不是静默放行。

## 3. 可提供类型清单（第一版，两个）

| 类型 | 宿主提供什么 | 为什么在清单内 |
| --- | --- | --- |
| `net/neoforged/bus/api/IEventBus` | 该模组自己的事件总线句柄（按 `ownerClass` 区分，不得跨模组复用） | FML 在模组构造阶段注入它，模组用它注册监听器；宿主可以自己造一条对应语义的总线，且「每个模组一条」是可复述的不变量 |
| `net/neoforged/fml/ModContainer` | 该模组的容器句柄（标识、元数据、状态） | 同上：它是宿主对「这个模组」的表示，宿主本来就持有全部信息 |

**为什么 `Dist` 不够格进清单**（`net/neoforged/api/distmarker/Dist`）：

1. **它是平台穷举常量，不是宿主分发的对象。** FML 传的是「这次加载跑在哪一侧」这一事实；我们的宿主是
   客户端与服务端同进程的整合宿主（见 `docs/neo-forge-capabilities.md` 第 7 节的同一条前提），任何取值都是编造。
2. **伪造侧标记会把模组送上错误分支。** 拿到 `Dist.CLIENT` 的模组会走客户端专用路径（渲染、按键、屏幕），
   在服务端语境里执行即崩；而 UMIR v1 没有 side 字段（缺口 G6），预检无法证明这些分支安全。
3. **宿主无法从可信来源推出侧。** 宿主 jar 在测试里是合成的，真实 Minecraft 主机不在本仓库的实现范围；
   「猜一个最可能的取值」正是规则 3 禁止的放行后运行期再看。

同样被排除的还有：基本类型、数组、以及任何未登记的对象类型。清单只收「宿主能为自己造出正确语义」的类型，
其余一律 `ENTRYPOINT_ARGUMENT_UNSUPPORTED`。实测里 `JEI` 的 `@Mod` 类构造器是 `(IEventBus;Dist)V`——它目前更早
被 `UNMAPPED_DECLARATIONS` 拦下；一旦转换侧补上那些声明，它会落在这条参数缺口上，而不是被猜着放行。

## 4. 构造成本与失效条件

- `IEventBus` 必须是**该模组自己的**总线：共享一条全局总线会让两个模组的监听器互相触发。失效条件：宿主改成
  全局总线模型时，本契约的「按 ownerClass 区分」条款必须重写。
- `ModContainer` 的字段集只要与模组实际读取的成员不一致，入口点就会在运行期抛 `NoSuchMethodError`。
  失效条件：真实制品开始读取 `ModContainer` 的方法（当前样本只把它存起来）时，必须逐个方法核对。
- 清单是「宿主能力」，不是「模组事实」：新增类型必须改 `SUPPLIED_TYPES` 并补 `argumentsFor` 的来源，
  两侧同步；只在预检侧放宽会在运行时炸，只在运行时加来源则永远判不出来。

## 5. 为什么不在 IR schema 里加字段

1. **信息已经在描述符里，且是最权威的形式。** `entrypoint.descriptor` 与制品字节码逐字符一致，
   `Type.getArgumentTypes` 能无损还原参数类型列表。再加一个 `argumentTypes` 数组等于把同一事实写两遍，
   两处不一致时没有裁决者。
2. **宿主能力是宿主的属性，不是制品的属性。** 把「可提供清单」写进 UMIR 等于把某个宿主的实现状态冻结进
   模组表示：换一个宿主，那份清单就变成谎言，而 IR 必须对任何宿主都成立。
3. **schema 是冻结的**（CLS-016），本轮明确不扩。判定需要的信息已足够，扩 schema 没有收益。

## 6. `NEOFORGE_ENTRYPOINT_AMBIGUOUS` 仍是明确的拒绝

一个制品里出现两个 `@Mod` 类（`balm` 实测：主类 + 客户端类）时，v1 无法在不猜测的前提下选出唯一入口点，
转换器按 `NEOFORGE_ENTRYPOINT_AMBIGUOUS`（`MOD_DEFECT`）拒绝，detail 列出全部带注解的类。
这**不是**本轮要消灭的「不知道怎么办」：码、归因、证据都确定，缺的是一个表达「多入口」的 IR 能力（缺口 G1），
而「选哪个」是语义猜测。测试 `EntrypointArgumentPreflightTest#twoModClassesStayAnExplicitAmbiguityRefusal`
同时断言它不是被参数缺口码顶替（真实制品存在时用 `balm-neoforge-1.21.1-21.0.67.jar`）。

## 7. 测试映射

| 判定 | 测试 |
| --- | --- |
| `(IEventBus, ModContainer)V` 明确通过，装配层到 `Planned` | `EntrypointArgumentPreflightTest#entrypointTakingBusAndContainerIsExplicitlyAdmittedThroughThePipeline` |
| 清单外参数（`Dist`）明确拒绝，码与 detail 点名缺的类型 | `EntrypointArgumentPreflightTest#entrypointAskingForAnUnlistedTypeIsRefusedNamingTheMissingType` |
| 预检与运行时共用声明源（只提供 `IEventBus` 的 provider） | `EntrypointArgumentPreflightTest#preflightJudgmentFollowsTheProvidersDeclarationInsteadOfAnInternalList` |
| 两个 `@Mod` 类的歧义仍是明确拒绝（真实 `balm` 或同形态构造制品） | `EntrypointArgumentPreflightTest#twoModClassesStayAnExplicitAmbiguityRefusal` |
| 截断描述符 ⇒ MALFORMED（不是运行时异常，也不是缺口） | `EntrypointArgumentPreflightTest#descriptorThatIsNotAMethodDescriptorIsRefusedAsMalformed` |
| `<init>` 返回非 void ⇒ MALFORMED | `EntrypointArgumentPreflightTest#constructorDescriptorReturningSomethingElseIsRefusedAsMalformed` |
| 真实无参构造器（`cloth-config`）明确通过 | `EntrypointArgumentPreflightTest#realArtifactWithoutParametersIsExplicitlyAdmitted` |
| 声明表唯一、实参按描述符顺序、未声明类型与缺来源都响亮失败 | `EntrypointArgumentProviderTest#declarationSourceIsTheSingleSuppliedTypesTable` / `#argumentsFollowTheDescriptorOrderAndStayScopedToTheirModClass` / `#unlistedTypeIsRejectedInsteadOfGettingAPlaceholder` / `#declaredTypeWithoutAnInstalledSourceFailsLoudly` / `#installingASourceForAnUndeclaredTypeIsRefused` / `#typeNameIsTheSameOnBothSidesOfTheContract` |

## 8. 已知边界（写出来而不是假装没有）

- **宿主执行器未实现。** `NeoForgeEntrypointArguments.declared()` 没有任何实参来源，`argumentsFor` 对
  `(IEventBus, ModContainer)V` 会抛 `IllegalStateException`。因此本轮的结论是「预检能判定」，不是「带参构造器
  已经能跑」。执行器落地时必须用同一 provider 装配来源，并且不能绕过本接口直接反射构造模组对象。
- **只看描述符，不看构造器体。** 不分析构造器是否使用某个参数（只要求类型可提供），也不检查嵌套泛型、
  接口继承或注解。
- **只收对象类型。** 基本类型、数组、集合参数一律不支持：`supplies` 按类型名全等比较，没有隐式转换。
- **Fabric 入口点只是形式核对。** Fabric 转换器把入口点描述符固定写成 `()V`，本检查对它们没有额外信息量；
  它防的是将来有人往 IR 里写带参数的 Fabric 入口点。
- **三层以上的类型语义不在本轮。** 例如未来 `ModContainer` 换成泛型接口后，`typeName` 的命名口径需要重订。
