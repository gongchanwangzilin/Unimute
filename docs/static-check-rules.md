# 静态检查规则（第二轮）

规则实现基于 javac 自身的语法树（`com.sun.source`），不是正则匹配：正则无法区分「catch 里抛异常」与
「catch 里把异常变量名当字符串提了一次」。执行器是 `dev.unimute.check.StaticCheckRunner`，入口是 `StaticCheckMain`。

## 规则表

| 规则 | 含义 | 对应条款 | 违规样本 |
| --- | --- | --- | --- |
| `SC001` | catch 块为空：异常被完全吞掉 | CLS-002 | `src/test/resources/staticcheck/violations/Violations.java` |
| `SC002` | catch 块既不抛出也不生成拒绝记录（仅记录日志或仅兜底） | CLS-002 | 同上 |
| `SC003` | null 守卫分支静默退出或返回默认值 | CLS-003 | 同上 |
| `SC004` | catch 块内以默认值兜底返回 | CLS-003 | 同上 |
| `SC005` | `Objects.isNull(...)` / `Objects.nonNull(...)` 守卫分支静默退出或返回默认值 | CLS-003 | `src/test/resources/staticcheck/gap/GapViolations.java` |
| `SC006` | `Optional.isEmpty()` / `Optional.isPresent()` 守卫分支静默退出或返回默认值 | CLS-003 | 同上 |
| `SC007` | sealed 结果类型的失败分支未消费（default 不抛、叶子覆盖不全、case 空体或仅 break、混合形态下失败分支被兜底常量顶替） | CLS-015 | `src/test/resources/staticcheck/gap/SealedViolations.java`、`SealedNestedLeafGaps.java`、`SealedMixedFallback.java` |
| `SC008` | 同一个「记码 + 印一行」的失败汇出现第二个名字（别名就是第二个入口，重写时必然分叉） | `CLS-002` | `src/test/java/dev/unimute/check/StaticCheckSecondSinkNameTest.java` |
| `SC009` | 已登记的诊断码在 `HostCodes` 之外还有第二份同值字面量定义：`static final String X = "已登记码值"` 的任何副本都报，两处定义迟早分出两个字面值，按码聚合的报表对不上 | `CLS-030` | `src/test/java/dev/unimute/check/HostCodeDuplicateConstantTest.java` |

第一轮声明的两个缺口里，`Objects.isNull/nonNull` 与 `Optional` 空值守卫在第二轮补上（SC005 / SC006），
各自的命中样本、合规样本与范围边界样本都在 `src/test/resources/staticcheck/gap/` 下，由
`dev.unimute.check.GapRulesTest` 断言。

## SC005 / SC006 的判定口径

判定口径与 SC003 完全一致，只是守卫谓词换成了三种新形态：

1. 守卫分支（block 仅一条语句时取该语句）必须是 `return`（无值，或默认字面量 / 空集合工厂）、`continue`、
   `break` 之一；
2. 该分支子树内没有 `throw`，也没有调用拒绝汇（复用 `RuleScanner.reportsFailure`）；
3. 所在方法或类没有 `@ExplicitAbstain`。

「缺值分支」由谓词的极性决定，`!` 翻转一次：`Objects.isNull` 与 `Optional.isEmpty()` 为真即缺值，
`Objects.nonNull` 与 `Optional.isPresent()` 为真即存在——所以 `if (Objects.nonNull(x)) { ... } else { return 0; }`
命中在 else 分支，`if (!value.isPresent()) { return ""; }` 命中在 then 分支。复合条件（`&&` / `||`）里
`!` 会统一传播到两侧，这是近似：宁可多报一次要求补拒绝汇，也不静默漏掉。

### Optional 归属：为什么按语法判定而不是按类型

javac 在这里只 parse 不 analyze（`RuleScanner` 拿到的是 `JavacTask.parse()` 的语法树，没有类型镜像），
所以「接收者是不是 Optional」不能问编译器，只能靠语法事实。本轮选的是**收窄到可判定的 Optional 形态**：

- 接收者是标识符，且同一编译单元内该名字被声明为 `Optional...` / `java.util.Optional...`（含参数、字段、局部变量）；
- 接收者是 `Optional.of(...)` / `Optional.ofNullable(...)` 的直接调用。

不选「凡是 `isEmpty()` / `isPresent()` 守卫都算」的宽口径，理由是可执行的：本仓库 `src/main/java` 里
`StaticCheckRunner`（`errors.isEmpty()` 后裸 `return;`）与 `MixinPreflight`（`!unresolved.isEmpty()` 后退回
`false`）都是列表语义的正常分支，宽口径会把它们判成违规，而 SC005/SC006 不能靠改别人的模块或加豁免来收场。
收窄口径下，`String.isEmpty()` / `List.isEmpty()` 守卫不进入扫描范围——`GapNonOptionalReceivers.java` 就是这条
边界的可执行证据。

另一侧的代价同样写明：`Optional` 由**方法返回值**给出（例如 `registry.find(id)`）、或字段在别的文件里声明时，
语法上看不出类型，SC006 不命中。这类写法要靠调用点声明局部变量（`Optional<X> found = ...; if (found.isEmpty())`）
才会被覆盖。`FabricConverter` 的 `Optional<String> id = textual("id"); if (id.isEmpty()) { return modDefect(...); }`
是这条路径的真实例子：命中形态成立，但分支返回的是拒绝记录构造调用，不属于默认值，因此不报——规则与现有代码
形态是吻合的，不是靠豁免。

## SC007：sealed 结果类型的失败分支必须被消费

sealed 类型把「失败也是一等结果」写进了类型：只要 `switch` 能把失败分支悄悄丢掉，sealed 就只是形式上的改进。
SC007 把「丢掉」变成可判定的事实（条款 `CLS-015`）。

### 判定条件

规则先为每个 `switch` 语句 / `switch` 表达式求出选择子的**声明类型**，只有当该声明类型命中跨文件 sealed 索引时
才参与判定。命中后，以下任一条成立即报 SC007：

1. **有 `default`，但 default 体没有 `throw`。** 未匹配的分支被静默吞掉（返回默认值、赋值、`break`、空体都算）。
   发现指向 `default` 行。
2. **没有 `default`，且 case 标签没有覆盖索引里的全部叶子子类型。** 被漏掉的叶子即被丢弃的失败分支；
   发现指向 `switch` 行，并在消息里列出缺失的叶子（按全名排序）。「覆盖」按传递展开计算，计量单位是叶子，
   见下一节。
3. **某个 case 匹配了却不处理。** case 体为空、或只有 `break` / 空语句即违规；发现指向该 case 行。
   规则式（`->`）case 的空体一律违规；语句式（`:`）case 的空体若是标签分组的落穿
   （`case A: case B: 处理;`），由下一个 case 处理，不报。
4. **混合形态下，某个 case 匹配了，却只产出一个常量。** 这时匹配到的结果被一个兜底常量顶替，
   失败分支连同它的原因被静默丢弃。发现指向该 case 行。「混合形态」的定义与常量产出的精确边界：
   - **混合**：同一个 switch 里，既有分支使用了自己的绑定变量（调用其方法、访问其字段），又有分支只产出一个常量。
     整表都产常量的 switch 不属于混合形态——那是该 sealed 类型的正常取值范围，不是兜底顶替；
   - 规则式：体就是常量表达式本身，如 `case Failed failed -> "fallback";`、`-> Codes.FALLBACK;`、`-> fallbackText();`；
   - 语句式：体是 `return <常量>;` / `yield <常量>;`，如 `case Failed failed: return "fallback";`；
   - 常量 = 字面量（字符串 / 整数 / 长整 / 浮点 / 双精度 / 字符 / 布尔 / `null`，外层括号忽略）、
     成员选择形式的字段访问（`X.Y`，接收者是本 case 绑定变量的除外——`rejected.reason` 是在用绑定变量）、
     无参且以裸名调用的方法（`foo()`）。带参数的方法调用、三元、字符串拼接明确不判定，见「明确不判定的范围」。

   该形态只对「标签覆盖到某个叶子子类型」的 case 生效，标签不属于 sealed 类型的父子体系时
   （例如外层 `String` switch 的 `case "a" -> "handled";`）不判定。

### 覆盖判定：按叶子计量，沿 permitted 边传递展开

覆盖判定的计量单位是**叶子**子类型（自身没有 permitted 子类型的那些）。一个 case 标签覆盖的类型是
「**标签类型自身 ∪ 它沿 permitted 边传递展开的全部子类型**」，再与叶子集合求交；完整性要求**每个叶子**都被
某个标签覆盖。中间节点不单独计入「已覆盖」——覆盖中间节点就等于覆盖它展开的全部叶子，所以父类型兜底
仍然是合规的全覆盖写法：

```java
sealed interface Step permits Done, Failed, Retry {}

return switch (step) {
    case Done done -> done.value();
    case Failed failed -> throw new IllegalStateException(failed.reason());
    case Step other -> throw new IllegalStateException("unexpected: " + other); // 覆盖 Done/Failed/Retry
};
```

按叶子计量是为了让嵌套 sealed 与 javac 的判断对齐。`sealed interface Node permits Tip, Bundle` 且
`sealed interface Bundle extends Node permits Pair, Single` 时，下面这段 switch 由 javac 判穷尽：

```java
switch (node) {
    case Tip tip -> ...;
    case Pair pair -> ...;
    case Single single -> ...;
}
```

逐叶子列出时中间节点 `Bundle` 从来没有被单独匹配过，若拿 `Node` 的直接 permitted 集合
（`Tip`、`Bundle`）当全集，`Bundle` 就会被报成「缺失分支」——那是误报（第六轮缺陷 1 的复现）。
按叶子计量后全集是 `Tip / Pair / Single`，三个 case 各自覆盖一个叶子，判定为穷尽。反过来，
只处理叶子的一部分时，缺失集合列出的也是漏掉的叶子，不是中间节点：`Bundle` 被覆盖却不覆盖它的叶子
这种状态在新口径下不存在，因为「覆盖 `Bundle`」的含义就是覆盖 `Pair` 与 `Single`。

传递展开的必要性在于标签可以是任意一层父类型：对 `switch (group)` 使用 `case Tree tree ->` 要沿
`Tree → Group → PairGroup / SingleGroup`（`SealedCleanSample` 里的层级）展开两层才能得到 `Group` 的叶子全集。
叶子集合由同一份索引算出，层级里任何一层的 permitted 解析不到时，该 sealed 类型整体不进索引（见下文），
不会出现「半个叶子集」。

标签类型的解析只在索引内有意义：

- 候选是索引里全部声明的全名，按包名、显式导入、简单名规则匹配；匹配到多个（歧义）时不判定该标签的覆盖；
- 只有「能覆盖到本 sealed 层级某个叶子子类型」的候选才被采用，所以 `java.lang.String` 与索引外的
  第三方类型天然是空集——它们覆盖不到任何叶子子类型；
- 解析不到或有歧义时按空集处理，与「这个标签没覆盖什么」等价。

### 通过的形态

- `default -> throw ...`、`default: throw ...;`，以及 `default -> { ...; throw ...; }`（throw 在 case 体顶层）；
- 无 `default` 但 case 覆盖全部叶子子类型（含一个 case 同时列出多个标签：`case Ok ok, Bad bad -> ...`，
  以及嵌套 sealed 的逐叶子写法：`case Tip / Pair / Single`）；
- **父类型兜底**：`case Step other -> throw ...`（或体内调用拒绝汇 / 正常处理），即使没有逐个子类型列出；
- 语句式落穿分组与「处理语句 + break」；
- **整表返回常量**：`case Ok ok -> 1; case Failed failed -> 2;` —— 没有分支使用绑定变量时，常量是该类型的
  正常取值，不是兜底顶替（`SealedConstantTable.java`）。

合规样本见 `src/test/resources/staticcheck/gap/SealedCleanSample.java`（含父类型兜底与传递展开）、
`SealedNestedLeaves.java`（嵌套 sealed 逐叶子，round6 缺陷 1）与 `SealedConstantTable.java`（整表常量，round6 缺陷 2）；
命中样本见 `SealedViolations.java`（四种形态共 8 条）、`SealedNestedLeafGaps.java`（缺失集合按叶子，round6 缺陷 1）与
`SealedMixedFallback.java`（混合形态下的常量字段 / 无参调用，round6 缺陷 2、3）；范围边界样本见
`SealedOutOfScope.java`。全部由 `dev.unimute.check.SealedFailureBranchTest` 断言（命中行集合与
`// expect: SC007` 标记逐项相等，少报、多报、指错行都失败）。父类型兜底、常量兜底、嵌套叶子与整表常量各有专门的方法：
`parentTypeFallbackCountsAsCoveringEveryPermittedSubtype`、`constantFallbackIsReportedOnTheCaseLine`、
`nestedSealedLeafCoverageIsExhaustive`、`missingCoverageIsReportedAsLeavesNotIntermediateNodes`、
`wholeTableConstantsAreNotPlaceholderFallbacks` 与 `mixedFallbackOfFieldAccessAndBareCallIsReported`。

### 跨文件 sealed 索引

sealed 与 permitted 子类型可能分散在不同文件里，单个编译单元看不出全集，所以索引由 `StaticCheckRunner` 在
**解析完全部单元之后**一次性构建（`RuleScanner.SealedIndex.of`），再分发给每个单元的扫描：

- 索引键是 sealed 类型的全名，值是 permitted 子类型的全名集合（`permits` 子句解析结果）；
- 索引同时登记全部声明的全名，case 标签的父类型兜底靠它解析成全名，再沿 permitted 边展开；
- 没有 `permits` 子句时，用密封类型体内的嵌套子类型补齐；
- 索引按全名排序、permitted 集合去重排序，结果与文件遍历顺序无关（确定性）；
- 任何一个 permitted 子类型解析不到，该 sealed 类型整体不进索引——覆盖度不可判定就不判定，
  而不是猜一个覆盖集。

### 明确不判定的范围

- **选择子必须是标识符**（忽略外层括号）。`switch (readHeader(line))`、`switch ((Signal) payload)` 这类
  方法调用 / 强制转型选择子不判定：它们要在语法层判定类型归属，需要类型镜像，而本检查器只 parse 不 analyze。
  `SealedOutOfScope.java` 是这条边界的可执行证据。
- **声明类型必须命中索引**。校验范围只覆盖同一批输入里的源码；sealed 类型来自第三方 jar（或不在本次检查的
  文件集合里）时不在索引内，因此不判定。
- **声明类型必须可静态解析**：变量声明（局部变量、参数、字段、record 组件、for / catch 参数）、且按最内层作用域
  取第一个同名声明。泛型通配（`List<? extends Outcome>` 的泛型实参）、`var` 推断、跨文件的字段不判定。
- **类型名解析有歧义时不判定**：多个同名候选（例如不同包下的 `Result`）且没有 import / 包 / 外层类可以消歧时，
  规则返回「不判定」，而不是挑一个。
- **`default` 体只认顶层 `throw` 语句存在**，不对异常类型做语义判定；嵌套在 `if` 里的 `throw` 不算覆盖。
- **常量兜底只在混合形态下判定，且只认语法可判定的常量**。`-> flag ? "a" : "b";`（三元）、
  `-> "a" + code;`（字符串拼接）、`-> String.valueOf(code);` / `-> describe(failed.reason());`（带参数调用）
  都不推断取值，因此不判为常量兜底；整表都产常量的 switch 也不判定（见「通过的形态」）。
  可判定的三种形态是字面量、`X.Y` 形式的字段访问、无参裸名调用 `foo()`。
- **裸名字段（无 `X.` 限定）不判定**：`-> FALLBACK;` 与同名局部变量在语法层无法区分，只认成员选择。
  同理只认无参方法调用，带参数的调用即使实际返回常量也不判定。
- **`case null` 标签不参与覆盖与常量兜底**：标签文本不是类型名，覆盖集为空，只保留「空体或仅 break」的判定。
- **父类型兜底要求标签类型能被索引解析**：标签写成索引外的第三方父类型（不在本次检查的输入集合里）时解析不到，
  覆盖集为空，会按覆盖不全报出缺失分支——这是「不确定时默认拒绝」的方向安全选择。
- 判定是纯语法的：不追踪数据流，也不判断 `throw` 是否可达。

## 唯一合法的失败出路

一条 catch 块或一个守卫分支（null 守卫、`Objects.isNull/nonNull`、`Optional` 空值守卫），若没有 `throw`，
就必须调用**拒绝汇**。判定分两层：

1. **对 `Refusals` 的调用总是合法出路**（`Refusals.refuse(...)`、`Refusals.capabilityGap(...)`）。
   拒绝记录的唯一构造入口是 `dev.unimute.failure.Refusals`，调用它不依赖调用点命名，也无法用空方法伪造。
2. **名为拒绝汇的方法调用按名字放行**：方法名等于 `refuse`、`emitRefusal`、`reportDefect`、`requirePresent`、
   `failWith`，或以 `refuse` 开头后接大写字母（例如 `refuseModDefect`、`refuseOutcome`）。但同一个编译单元里
   该名字的声明**全是空体**时不放行——`catch (Exception e) { refuseEverything(); }` 配 `private void refuseEverything() {}`
   正是「一个空方法即可放行」的漏洞，现在会被 SC002 命中（`gap/RefusalSinkSample.java`，
   `StaticCheckRulesTest#emptyRefusalSinkDeclarationsDoNotCountAsReporting`）。重载里只要有一个非空体，该名字仍放行。

这条约定不是风格偏好，而是让「有没有报告失败」成为语法可判定的事实。第一轮实现时就撞上了它：
`FabricConverter` 的 catch 分支调用的是 `modDefectInPlace`，语义上确实生成了拒绝记录，但命名不在拒绝汇里，
SC002 与 SC004 各命中一次。修正方式是把调用改名为 `refuseModDefect`——**改代码，而不是加豁免**。

### 能力边界：为什么保留按名字放行（round6 缺陷 4 的裁决）

本轮（第六轮缺陷 4）评估过更严的口径：catch 内的合法出路**只**认 `throw` 与对 `Refusals` 的调用，完全不按名字放行。
实测这个口径会让加载器自身源码产生 **10 条**发现（7 个 catch：`FabricConverter:97`、`FabricConverter:313`、
`NeoForgeConverter:180`、`NeoForgeConverter:459`、`RecordReferenceResolver:117`、
`EntrypointArgumentPreflight:121`、`JarInjectionTargetRegistry:81`），而这些 catch 的形态是**合法地返回一个拒绝记录**
（`return refuseOutcome(signal.refusal());`、`refusals.add(refuseMalformed(...));`），其中被调用的助手在方法体内
构造 `Refusals` 并返回记录。要按严格口径通过，只能把这 7 处生产代码的拒绝装配路径重写成「在 catch 里直接构造
拒绝记录」——那是转换器与预检的行为改动，超出静态规则修复的范围，而且改完仍依赖返回值类型，语法层判定不了。

所以本轮的裁决是**保留按名字放行，同时把边界写清并收掉空体漏洞**：

- 已收掉：同编译单元内声明为空体的拒绝汇名（上面第 2 条的例外）。这一条直接消灭了「空方法放行」的最小复现。
- 仍保留：跨编译单元的拒绝汇名调用按名字放行。语法层看不到别的文件的实现，一个仅有日志的非空方法
  （`void refuseEverything() { LOGGER.warn(...); }`）在当前口径下仍会被当成已上报。这是**已知能力边界**，
  加固方向是引入类型归属（JDK 的 `javax.lang.model` 语义分析）或把拒绝汇收敛为 `Refusals` 一类、
  同时接受返回拒绝记录的调用形态——两者都需要额外的契约与重写，不在本轮。
- 未因此放宽任何既有判定：其他规则（SC001、SC003、SC005、SC006 的分支条件）与 SC007 的四种形态都没有放宽。

## 唯一允许的豁免：`@ExplicitAbstain`

`@ExplicitAbstain(clause = "CLS-003", reason = "...")` 必须同时给出条款编号与具体理由，且条款必须在
`contracts/clauses.json` 中真实存在（`StaticCheckRulesTest#abstainAnnotationMustCiteExistingClause` 校验）。
当前 `src/main/java` 中豁免数为 **0**。

## 反隐藏设计

1. **没有排除名单**。`checkAll` 只接受根目录，内部递归收集全部 `.java`；不存在 ignore 文件或行内关闭注释。
2. **解析失败即报错**。源文件无法解析时抛出 `IllegalStateException`，绝不「跳过这个文件继续检查」——
   否则缺陷会藏进解析失败里（`StaticCheckRulesTest#unparsableSourceFailsInsteadOfBeingSkipped`）。
3. **空输入不算通过**。`check(List.of())` 抛 `IllegalArgumentException`，避免检查器在没检查任何东西时报 OK。
4. **对自己生效**。`./gradlew staticCheck` 的扫描范围包含加载器自身源码，且 `check` 任务依赖它（CLS-014）。

## 已知范围限制（第二轮，明确写出而不是假装没有）

- SC003 只识别 `== null` / `!= null` 形式的守卫；`Objects.isNull(...)` / `Objects.nonNull(...)` 由 SC005 覆盖，
  `Optional.isEmpty()` / `Optional.isPresent()` 由 SC006 覆盖。第二轮补上这两条后，第一轮声明的守卫形态缺口
  已关闭，且两条新规则都带命中样本（`gap/GapViolations.java`）与合规样本（`gap/GapCleanSample.java`）。
- SC005 认的是选择子文本 `Objects.isNull` / `Objects.nonNull`（含 `java.util.` 前缀）。静态导入写成裸 `isNull(x)`
  的守卫不在覆盖内：裸名与任意自定义 `isNull` 方法无法在语法层区分。自定义类型上同名的 `Objects.isNull`-式
  写法会被误报，代价是要求补拒绝汇，方向安全。
- SC006 的 Optional 归属是语法判定（见上一节）：同文件声明为 Optional 的变量、或 `Optional.of/ofNullable` 的
  直接调用。方法返回值、跨文件字段、`Optional` 别名类型、`this.field` 形式的接收者都不在覆盖内。
  `String.isEmpty()` / `List.isEmpty()` 守卫也不在覆盖内，即使它们同样静默退出。
- 判定仍是纯语法、无数据流：分支里只要出现 `throw` 或拒绝汇调用就算已上报，即使实际执行路径到不了那里；
  反过来，把失败记录进字段再统一上报、或返回一个「拒绝记录构造调用」，都不算默认值，因此不报。
- 规则只看语法树，不做数据流分析：`try/catch` 中把异常存进字段再统一上报，对 SC002 而言算「调用了拒绝汇」，
  前提是上报点确实以拒绝汇命名。
- SC002 / SC004 的提出路仍含「按方法名放行」这一层（跨编译单元的拒绝汇名、以及同单元内非空体的拒绝汇名），
  边界、实测代价与加固方向写在「唯一合法的失败出路 · 能力边界」。
- SC007 的常量兜底只在混合形态下判定：整表返回常量属于该类型的正常取值。混合形态的判定近似于「有分支的
  分支体出现过自己的绑定变量名」，不追踪该变量在运行期是否真的被用于区分失败原因；常量判定也只覆盖
  字面量、`X.Y` 字段访问、无参裸名调用，三元、字符串拼接与带参数调用都不推断取值。

## 如何运行

```bash
./gradlew staticCheck          # 只跑静态检查，输出 OK: 0 findings 或逐条发现
./gradlew check                # staticCheck + 全部契约测试
```

发现格式固定为 `file:line:column [RULE] message`，便于机器解析与 CI 日志检索。

## SC008：同一个失败汇只许有一个名字

一个类里如果既存在认可的汇（`reportDefect`），又出现另一个「记一条码 + 印一行」的私有方法，重写文件的人会凭记忆
写第二个名字，**编译挡不住**（名不同、语义同），于是一整条失败出路被静默带走。今天三次真实事故都是这个形态：

1. `ModsButton#fieldValue`——整体重写把汇带回直接 `println`；
2. `SplashStatus`——新写的两处 `catch` 各自另起 `reportFailure`；
3. `WindowBrand#applyGlfwTitle`——调了不存在的 `reportFailure`，编译直接不过。

### 判定条件

**薄失败汇**：方法体的每一条语句都只是在记码或印一行（调用 `println`/`printf`/`print`/`recordGap`/`emitRefusal`，
或把这类调用赋给局部变量），允许 `return`，**没有分支、没有循环、没有业务动作**；并且方法体里出现码常量
（全大写下划线标识符）；同时方法名不在 `RuleScanner.SINK_NAMES` 里。三条同时成立即报 SC008。

判据必须这么窄。第一版只要「出现码常量 + 出现印一行」就报，结果 CLI 的 `main`/`usage`、计划的 `printPlan`
全被扫进来——**一条把正常输出判成缺陷的规则，噪声会把它自己废掉**。

### 范围限制

- 只判「整方法」这一层：在业务方法体里顺手写一条 `catch { println }` 归 SC002，不归这条；
- 名字判据是白名单式的（`SINK_NAMES` + `refuse*` 前缀），所以新增汇名字必须同时改白名单，否则新汇会被自己拦住。
