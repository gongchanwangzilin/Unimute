# 插槽解析：细粒度失败码与一层继承推断

本文记录第三轮对「Mixin 注入目标解析」的判定口径。执行器是
`dev.unimute.preflight.host.JarInjectionTargetRegistry`（判定）与 `dev.unimute.preflight.MixinPreflight`
（消费判定结果生成拒绝记录），码表登记在 `dev.unimute.failure.CapabilityGapCodes`。

## 1. 为什么删掉单一"目标缺失"码

第二轮预检只用布尔 `resolves(...)`，任何一个否定都写成同一条笼统码。用户拿到拒绝记录后无法区分
「宿主里没有这个类」「类有但方法不存在」「同名方法描述符不同」三种完全不同的修法，这直接违背
「拒绝理由必须可执行」。第三轮把判定改成结构化返回（`InjectionTargetRegistry.Resolution`：可解析时带出真实声明者，
不可解析时带出拒绝记录），`MixinPreflight` 直接消费注册表给的 code / clause / detail 与归因证据，
只补上 mod id 作为 subject、以及 `target.origin().path()` / `pointer()` / `strategy()`。
原笼统码已从代码与规范中移除。

## 2. 码表（六个，全部 CLS-005，全部走 `Refusals.capabilityGap`）

| 码 | 触发条件 | detail 必须包含的证据 |
| --- | --- | --- |
| `MIXIN_TARGET_MEMBER_MALFORMED` | 成员声明不是合法的 `name+descriptor`（缺括号、描述符不合法或夹带多余内容） | 不合法原因 + 目标类名 |
| `MIXIN_TARGET_SCOPE_UNSUPPORTED` | `<init>` / `<clinit>`：v1 不做构造器/初始化器语义推断 | 成员角色（构造函数 / 静态初始化器） |
| `MIXIN_TARGET_CLASS_UNRESOLVED` | 宿主索引里没有这个类 | 类名 + 索引规模 |
| `MIXIN_TARGET_SIGNATURE_MISMATCH` | 目标类声明了**同名**方法但描述符不同 | 同类已声明的同名候选（如 `tick()V、tick(J)V`）与目标描述符 |
| `MIXIN_TARGET_MEMBER_UNRESOLVED` | 继承链已完整探查（目标类 → 直接父类 → `java.lang.Object`）后仍不存在 | 目标类（与直接父类）已声明的方法列表、探查路径 |
| `MIXIN_TARGET_INHERITED_UNSUPPORTED` | 无法推断：直接父类不在索引内，或直接父类已索引但没有该成员而更上层未被推断覆盖 | 父类名、更上层类名、以及「继承推断只做一层」的能力边界 |

`MIXIN_TARGET_SIGNATURE_MISMATCH` 不得退化成 `MIXIN_TARGET_MEMBER_UNRESOLVED`：前者是"名字对、描述符错"的
真实签名否定证据，后者要求整条可探查的继承链都没有该成员。

## 3. 解析顺序与一层继承

`HostClassIndex` 现在为每个宿主类额外记录直接父类的二进制名（点分），进入确定性快照；
`ofJar` 与 `ofClassesDirectory` 两条建索引路径都覆盖。解析顺序固定：

1. 成员声明格式（非法 ⇒ `MIXIN_TARGET_MEMBER_MALFORMED`）；
2. `<init>` / `<clinit>` ⇒ `MIXIN_TARGET_SCOPE_UNSUPPORTED`；
3. 目标类不在索引 ⇒ `MIXIN_TARGET_CLASS_UNRESOLVED`；
4. 目标类声明了 `name+descriptor` 完全一致的方法 ⇒ 可解析，`declaredBy` 为目标类；
5. 直接父类在索引里且声明了完全一致的方法 ⇒ 可解析，`declaredBy` 为直接父类（**这是本轮修复的误拒点**）；
6. 仍未命中：
   - 目标类存在同名方法 ⇒ `MIXIN_TARGET_SIGNATURE_MISMATCH`；
   - 无直接父类或父类是 `java.lang.Object` ⇒ `MIXIN_TARGET_MEMBER_UNRESOLVED`；
   - 直接父类不在索引 ⇒ `MIXIN_TARGET_INHERITED_UNSUPPORTED`；
   - 直接父类已索引、其直接父类为 `java.lang.Object`（或无父类）⇒ `MIXIN_TARGET_MEMBER_UNRESOLVED`；
   - 直接父类已索引、其直接父类仍是别的类 ⇒ `MIXIN_TARGET_INHERITED_UNSUPPORTED`。

继承推断**只做一层**：即使更上层的类恰好也在索引里，也不继续沿链查找。原因写在码表的能力边界里，
而不是悄悄给出一个"成员缺失"的结论。接口与抽象方法不在推断范围内：索引只记录字节码方法表中的声明。

## 4. 统计口径：缺口与缺陷分开计数

`dev.unimute.failure.RefusalTally` 把拒绝记录分成四桶：
`CAPABILITY_GAP` / `LOADER_DEFECT` / `MOD_DEFECT` / `MOD_CONFLICT`。分桶规则只有一条优先级：
`CapabilityGapCodes.isCapabilityGap(code)` 命中即进 `CAPABILITY_GAP`，**即使** `LoadRefusal.kind()` 是
`LOADER_DEFECT`（CLS-005 在归因上仍属加载器缺陷，但它是"加载器没实现"而不是"加载器有 bug"）；
其余记录按 `kind()` 落桶。不变量：`total()` 等于各桶计数之和，`CAPABILITY_GAP` 的计数绝不并入
`LOADER_DEFECT`，桶与码顺序固定（`EnumMap` / `TreeMap`），空输入全 0。

## 5. 测试映射

| 判定 | 测试 |
| --- | --- |
| 六个码各有一个端到端用例（从 `MixinPreflight.check` 的 `Result.Refused` 取码） | `MixinRefusalCodesTest#memberWithoutDescriptorReportsMalformed` / `#constructorReportsScopeUnsupported` / `#absentClassReportsClassUnresolved` / `#sameNameDifferentDescriptorReportsSignatureMismatch` / `#missingMemberOnlyReportedAfterFullChainIsExplored` / `#parentOutsideIndexReportsInheritedUnsupported` / `#parentIndexedButUpperLevelUnsampledReportsInheritedUnsupported` |
| 父类声明命中时不误拒，并带出 `declaredBy` | `MixinRefusalCodesTest#memberDeclaredByDirectParentIsResolvedNotRefused` |
| 父类名进入索引与确定性快照（jar 与 classes 目录两条路径） | `HostInjectionTargetTest#indexIsDeterministicRegardlessOfEntryOrder` / `#indexesClassesDirectoryAsHost` |
| 码表自检：新增 `MIXIN_TARGET_*` 码未登记即失败 | `CapabilityGapCodesTest#registeredSetMatchesDeclaredCodesExactly` |
| 四桶各 1、缺口不并入加载器缺陷、`total()` 守恒 | `RefusalTallyTest#capabilityGapsAreNeverFoldedIntoLoaderDefects` / `#bucketAndCodeOrderingIsFixed` |

## 6. 已知边界（写出来而不是假装没有）

- 继承只沿直接父类推断一层；接口、抽象方法与桥接方法不推断。
- 父类是否"已索引"取决于宿主 jar/classes 目录的范围；`java.lang.Object` 视为链的终点，不要求它在索引里。
- `MIXIN_TARGET_SIGNATURE_MISMATCH` 只针对目标类自身的同名候选；直接父类的同名不同描述符候选在当前判定
  路径里表现为 `MIXIN_TARGET_MEMBER_UNRESOLVED`（链已完整探查时）或 `MIXIN_TARGET_INHERITED_UNSUPPORTED`
  （更上层未覆盖时），因为此时无法证明"名字对、描述符错"是模组的真实缺陷。

## 7. 侧别判定（CLS-026）

`MixinPreflight.check` 先按侧别分拣，再解析目标：

1. 宿主侧别由 `InjectionTargetRegistry.hostSide()` 声明，v1 整合宿主是 `BOTH`（客户端与服务端同进程），
   单侧宿主由实现覆盖默认值。
2. 兼容性只有一个判据：`mod.side().appliesTo(hostSide)`——`BOTH` 的声明在两侧都生效，单侧声明只与同名
   一侧及 `BOTH` 宿主兼容。
3. 不兼容的模组**不进入静态计划**，逐条记入 `Plan.sideInapplicable`（模组、目标、模组侧别、宿主侧别、声明位置），
   并以 `Plan.sideSkipped()` 计数。它不是拒绝：客户端模组出现在纯服务端宿主上属于“不该生效”，
   不是“制品有问题”，也不是加载器缺陷。
4. 分拣发生在目标解析与冲突判定**之前**：客户端注入目标（`net.minecraft.client.*`）在纯服务端宿主上本就解析不到，
   先解析会把它误判成 `MIXIN_REQUIRED_TARGET_UNRESOLVED`（加载器缺陷）；不生效的占用也不可能与别人抢插槽，
   因此不参与冲突见证。

执行器：`SideCompatibilityTest`（兼容、跳过、先于解析、不参与冲突）与 `SideDeclarationTest`（两侧转换器如何把
来源声明落成 `side`）。

