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
