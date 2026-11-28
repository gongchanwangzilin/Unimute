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
| `SC007` | sealed 结果类型的失败分支未消费（default 不抛、覆盖不全、case 空体或仅 break、失败分支被兜底常量顶替） | CLS-015 | `src/test/resources/staticcheck/gap/SealedViolations.java` |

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
2. **没有 `default`，且 case 标签没有覆盖索引里的全部 permitted 子类型。** 被漏掉的子类型即被丢弃的失败分支；
   发现指向 `switch` 行，并在消息里列出缺失的子类型（按全名排序）。「覆盖」按传递展开计算，见下一节。
3. **某个 case 匹配了却不处理。** case 体为空、或只有 `break` / 空语句即违规；发现指向该 case 行。
   规则式（`->`）case 的空体一律违规；语句式（`:`）case 的空体若是标签分组的落穿
   （`case A: case B: 处理;`），由下一个 case 处理，不报。
4. **某个 case 匹配了，却只产出一个常量。** case 体是单一常量产出，即匹配到的结果被一个兜底常量顶替，
   失败分支连同它的原因被静默丢弃。发现指向该 case 行。常量产出的精确边界：
   - 规则式：体就是字面量表达式本身，如 `case Failed failed -> "fallback";`；
   - 语句式：体是 `return <字面量>;` / `yield <字面量>;`，如 `case Failed failed: return "fallback";`；
   - 字面量 = 字符串 / 整数 / 长整 / 浮点 / 双精度 / 字符 / 布尔 / `null` 字面量（外层括号忽略）。

   这一形态的判定**与绑定变量是否被使用无关**：常量本来就不使用绑定变量，正因为它不使用，
   失败原因才被丢弃。反过来，分支体调用了绑定变量的方法或读它的字段，就不属于这个形态
   （例如 `case Failed failed -> failed.reason();`）。该形态只对「标签覆盖到某个 permitted 子类型」的 case 生效，
   标签不属于 sealed 类型的父子体系时（例如外层 `String` switch 的 `case "a" -> "handled";`）不判定。

### 覆盖判定：沿 permitted 边传递展开

一个 case 标签覆盖的类型是「**标签类型自身 ∪ 它沿 permitted 边传递展开的全部子类型**」，
再与 switch 的 sealed 类型的 permitted 集合求交。因此父类型兜底是合规的全覆盖写法：

```java
sealed interface Step permits Done, Failed, Retry {}

return switch (step) {
    case Done done -> done.value();
    case Failed failed -> throw new IllegalStateException(failed.reason());
    case Step other -> throw new IllegalStateException("unexpected: " + other); // 覆盖 Done/Failed/Retry
};
```

传递展开的必要性在于标签可以是任意一层父类型：`sealed interface Tree permits Leaf, Group` 且
`sealed interface Group extends Tree permits PairGroup, SingleGroup` 时，对 `switch (group)` 使用
`case Tree tree ->` 要沿 `Tree → Group → PairGroup / SingleGroup` 展开两层才能得到 `Group` 的全集。

标签类型的解析只在索引内有意义：

- 候选是索引里全部声明的全名，按包名、显式导入、简单名规则匹配；匹配到多个（歧义）时不判定该标签的覆盖；
- 只有「能覆盖到本 sealed 类型某个 permitted 子类型」的候选才被采用，所以 `java.lang.String` 与索引外的
  第三方类型天然是空集——它们覆盖不到任何 permitted 子类型；
- 解析不到或有歧义时按空集处理，与「这个标签没覆盖什么」等价。

### 通过的形态

- `default -> throw ...`、`default: throw ...;`，以及 `default -> { ...; throw ...; }`（throw 在 case 体顶层）；
- 无 `default` 但 case 覆盖全部 permitted 子类型（含一个 case 同时列出多个标签：`case Ok ok, Bad bad -> ...`）；
- **父类型兜底**：`case Step other -> throw ...`（或体内调用拒绝汇 / 正常处理），即使没有逐个子类型列出；
- 语句式落穿分组与「处理语句 + break」。

合规样本见 `src/test/resources/staticcheck/gap/SealedCleanSample.java`（含父类型兜底与传递展开），四种违规形态的命中样本见
`SealedViolations.java`（含常量兜底的三条），范围边界样本见 `SealedOutOfScope.java`，三者都由
`dev.unimute.check.SealedFailureBranchTest` 断言（命中行集合与 `// expect: SC007` 标记逐项相等，
少报、多报、指错行都失败）。父类型兜底与常量兜底各有一个专门的方法：
`parentTypeFallbackCountsAsCoveringEveryPermittedSubtype` 与 `constantFallbackIsReportedOnTheCaseLine`。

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
- **常量兜底只认语法字面量**。`case Failed failed -> DEFAULT_REASON;`（常量字段）、
  `-> someMethod();`、`-> flag ? "a" : "b";`、`-> String.valueOf(code);` 都不推断取值，
  因此不判为常量兜底。要把这些形态一并覆盖，需要在分支体里显式写出字面量，或直接抛出 / 调用拒绝汇。
- **`case null` 标签不参与覆盖与常量兜底**：标签文本不是类型名，覆盖集为空，只保留「空体或仅 break」的判定。
- **父类型兜底要求标签类型能被索引解析**：标签写成索引外的第三方父类型（不在本次检查的输入集合里）时解析不到，
  覆盖集为空，会按覆盖不全报出缺失分支——这是「不确定时默认拒绝」的方向安全选择。
- 判定是纯语法的：不追踪数据流，也不判断 `throw` 是否可达。

## 唯一合法的失败出路

一条 catch 块或一个守卫分支（null 守卫、`Objects.isNull/nonNull`、`Optional` 空值守卫），若没有 `throw`，就必须调用**拒绝汇**：
方法名等于 `refuse`、`emitRefusal`、`reportDefect`、`requirePresent`、`failWith`，或以 `refuse` 开头后接大写字母
（例如 `refuseModDefect`、`refuseOutcome`）。

这条约定不是风格偏好，而是让「有没有报告失败」成为语法可判定的事实。第一轮实现时就撞上了它：
`FabricConverter` 的 catch 分支调用的是 `modDefectInPlace`，语义上确实生成了拒绝记录，但命名不在拒绝汇里，
SC002 与 SC004 各命中一次。修正方式是把调用改名为 `refuseModDefect`——**改代码，而不是加豁免**。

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

## 如何运行

```bash
./gradlew staticCheck          # 只跑静态检查，输出 OK: 0 findings 或逐条发现
./gradlew check                # staticCheck + 全部契约测试
```

发现格式固定为 `file:line:column [RULE] message`，便于机器解析与 CI 日志检索。
