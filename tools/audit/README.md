# 隐藏错误审计器（tools/audit）

扫「数据承载了但没人消费」这一类静默缺陷。既有 `staticCheck`（SC001–SC007）判的是
catch 空吞、null/Optional 守卫静默退出、sealed 失败分支未消费；**它从不统计成员被谁引用**。
所以「判据写好了但没人按它拒绝」在它眼里永远是 0 findings ——`UmIr.Slice#hasUnrecognized` 就是这样
活着的：实现完整，全仓 0 调用，闸门是绿的。

这个工具补的正是这一块，判据只有一条：**声明了 public/protected 成员，但没人用**。

## 一条命令

```bash
bash tools/audit/run.sh                 # 反证 + 扫描 + 与基线比对，报告写 build/audit/
bash tools/audit/run.sh <仓库根>        # 扫别的 worktree（层线程的树）
bash tools/audit/run.sh <仓库根> <输出> # 指定输出目录
NO_BASELINE=1 bash tools/audit/run.sh   # 不比对基线，只看本次结果
```

依赖只有 Python 3（标准库），不联网、不调 javac、**不写仓库任何文件**（报告只写输出目录）。
退出码：`0` 正常；`1` 反证失败（扫描器自己有问题）；`3` 有文件没解析成功（本次结果不可用）；
`4` 有命中指错了行；`6` 相对基线新增了 HIGH（回归）。**非零退出时不要采信它的报告。**

## 基线闸门（新增 HIGH = 回归）

`tools/audit/baseline/hidden-audit-baseline.json` 记下某个树的 HIGH 桶。`run.sh` 默认与它比对：

```bash
# 记基线（在整合树上由主执行；键不含行号，代码移位不算回归）
python tools/audit/hidden_audit.py --root . --out build/audit     --write-baseline tools/audit/baseline/hidden-audit-baseline.json
```

比对结果写在报告第 7 节，并在终端逐条列出 `REGRESSION` / `FIXED`。新增 HIGH 时退出码为 6，
可以当闸门用；消失的 HIGH 会被列成「修复或改名，需人工确认是哪一种」。

**基线覆盖所有 HIGH 类别**，包括后来的三个新桶：`registered-only`（码只登记不产出）、
`class-unused` / `class-test-only`（整类未接）。第 7 节按类别给出回归条数与含义，
所以「新增 HIGH = 回归」对这三类同样成立，不需要额外口径。

## 输出

`hidden-audit.json`（机器可读）+ `hidden-audit.md`（人类可读，按「现有 staticCheck 能否抓到」分组）。
每条命中带：`类别 / 文件:行 / 证据三行 / 严重度 / 置信度 / 为什么算隐藏 / 不确定度 / 引用计数`。

### 类别与严重度

| 类别 | 形态 | 含义 | 严重度 |
| --- | --- | --- | --- |
| `unconsumed` | 1 | 全仓（含声明文件自身）0 引用 | 守卫谓词、枚举常量 → HIGH；其余 MED |
| `test-only` | 1 | 产品路径 0 引用，只有 `src/test` 引用——测试绿是因为测试自己调它 | HIGH |
| `write-only-field` | 1 | 字段只有赋值、从未被读取（台账有值、报表恒默认） | HIGH |
| `internal-only` | 1 | 只在声明文件内被用，外部 0 引用（可见性过宽或外部接线缺失） | MED |
| `weak-ref-only` | 1 | 只有裸标识符形态出现，可能是同名局部变量，不作结论 | LOW |
| `stub-return` | 2 | 方法体只有一条默认值返回（`null`/`0`/`false`/`""`），或末尾无条件兜底 | 唯一语句 + 数据名 → HIGH；末尾兜底 → MED/LOW |
| `stub-empty-collection` | 2 | 方法体只有一条 `Map.of()` / `List.of()` / `Set.of()` 返回 | HIGH |
| `empty-collection-field` | 2 | 承载字段初始化成空集合（名字不像 EMPTY） | MED |
| `placeholder-throw` | 2 | `throw new AssertionError("TODO …")` 一类占位异常 | HIGH |
| `unsupported-throw` | 2 | 非垫片代码里 `throw new UnsupportedOperationException(...)` | MED |
| `annotation-constant` | 2 | 收了注解元素容器（`AnnotationElements` 等）却从不读它、只返回常量 | HIGH（有同名覆写时降级，见下） |
| `template-default` | 2 | 恒值方法但**有同名覆写**：多半是模板默认值，不是桩 | LOW |
| `shim-api` | 1/2 | 上游包名垫片（`net/fabricmc` 等）里的公开成员：给模组字节码调的 | LOW |
| `disabled-test` | 4 | `@Disabled` / `@Ignore` | MED |
| `no-assertion` | 4 | `@Test` 方法体里没有 assert / verify / expectThrows | HIGH |
| `assert-true-literal` | 4 | `assertTrue(true)` 一类恒真断言 | HIGH |
| `null-only-assert` | 4 | 只断言非空 | MED |
| `empty-parameter-source` | 4 | 参数化用例的参数源是空集合 | HIGH |
| `assume-skip` | 4 | `assumeTrue` / `assumeFalse` 跳过（无原因 MED，带原因 LOW） | MED/LOW |
| `registered-only` | 1 | 码只登记进注册数组/容器，从不产出（同名字符串在 src/main 出现则降 MED） | HIGH/MED |
| `class-unused` | 1 | 顶层类在 src/main 里除自身文件外 0 引用 | HIGH |
| `class-test-only` | 1 | 顶层类只在测试里出现，产品链路没接 | HIGH |
| `unregistered-code` | 5 | 产品会抛的码不在任何码表里（按码聚合见报告第 8 节） | MED |
| `abstain-without-reason` | 5 | `@ExplicitAbstain` 没有可读理由 | HIGH |
| `abstain-density` | 5 | 同一文件 ≥3 处弃权（靠弃权通过而不是靠改代码） | MED |

HIGH 桶是可对外引用的结论；LOW 桶是「值低但仍列出」，逐条写了不确定度。

## 判据：什么算「用了」

按标识符出现形态分级，避免「名字出现在注释/字符串里」和「同名局部变量」两种假消费：

- **强证据**——`Type.name` / `obj.name`（前面是 `.`）、`Type::name`（方法引用）、`name(`（调用）、
  `case NAME:`（枚举常量作 case 标签）；
- **弱证据**——其余裸标识符，可能是同名局部变量或参数。

分词器在计数前剥掉注释与字符串字面量，所以 javadoc 里的 `{@link Slice#hasUnrecognized()}`
**不算**引用——这正是要抓的形态。

不稳得出的形态不猜，直接排除并记账（见报告「扫描器自身的盲区记账」表）：

- 带 `@Override` 的实现：由父类型按签名派发，不是「没人用」；
- 父类/接口在我们索引内声明了同名同参方法：可能经接口派发消费；
- 所属类型继承了**索引外**类型（ASM 访问器、`javax.tools.FileObject` 等）：解析不到父类型成员，
  无法排除动态派发，一律降到 LOW 并在不确定度里写明是哪个外部父类型；
- record 组件隐式访问器、注解类型元素：编译器隐式消费；
- 私有/包私有成员：不在形态 1 范围内（另有计数）；
- 形态 2 另外排除：`@ExplicitAbstain` 的方法/类、上游兼容垫片（`net/fabricmc` 等）里的
  `UnsupportedOperationException`（AGENTS.md 允许）、循环末尾返回空集合（「没找到」的正常写法）、
  含否定词的拒绝消息里的「未实现/占位」（那是正确行为）。

## 规则的界限（2026-11-29 主导者定）

规则只用来剔除**按定义就不该由我们调用**的东西：上游垫片（模组字节码调）、模板默认值（子类覆写）。
**不许用来剔除「应该被调用但没人调」的东西**——后者正是这个工具存在的理由。

- 判定「模板默认值」必须有证据：索引里存在**子类型**声明了同名同参方法。找不到覆写就照常报 HIGH。
- 垫片按路径判定（`src/main/java/net/fabricmc/**` 等），单列一栏，看得见，不静默剔除。

## 反证（扫描器自己先被验一遍）

`selfcheck.py` 在临时目录造已知答案的样本，两个方向都比对：

- **正方向**：`hasUnrecognized()` 式判据、枚举常量、只写字段、只有测试调用的产品方法、只在文件内使用
  的公开常量——必须命中，且命中行必须等于声明行；
- **反方向**：`@Override` 实现、无 `@Override` 的接口实现、只经方法引用消费、被别的文件以
  `obj.size` 读取的公开字段、本文件内裸名使用的常量——**一条都不许报**。

断言按「文件 + 行 + 类别 + 严重度」精确比对，所以指错行也会让反证失败。`run.sh` 每次先跑它。

## 形态进度

| 形态 | 内容 | 状态 |
| --- | --- | --- |
| 1 | 已定义但无人消费（方法/字段/枚举常量） | **已实现** |
| 2 | 桩与占位（`Map.of()` / `return null` / `UnsupportedOperationException`） | **已实现** |
| 3 | 吞异常与静默降级（与 SC001–SC007 去重） | 待做 |
| 4 | 测试假绿（`@Disabled`、无断言用例、恒真断言、空参数源） | **已实现** |
| 5 | 承诺与实现的缺口（拒绝码按码聚合台账、`@ExplicitAbstain` 密度） | **已实现（两块）** |
| 6 | 拒绝路径实测（真实制品跑一遍，产出的码对照码表与静态台账） | **已实现**（`runtime_codes.py`） |
| 7 | 声称与代码不一致（注释说「已实现」，方法体是空返回） | 待做 |

新增形态的接法：在 `hidden_audit.py` 里加一个 `shapeN(units, indexes)` 返回同样的 `Finding` 列表，
在 `SHAPES` 注册，然后在 `selfcheck.py` 的 `FIXTURES` 里补正反样本并用 `// EXPECT:` 标注期望。

## 形态 6：拒绝路径实测（`runtime_codes.py`）

静态审计只能证明「这个码有人会抛」，证不了「它对着真实制品真的抛出来」。这个靶把两件事对上：

```bash
python tools/audit/runtime_codes.py     --root <与被编译的字节码对应的源码树> --classpath <运行期 cp>     --host <真实 1.20.1 客户端 jar> --jars <语料目录> --out <报告目录>
```

它逐件跑 `dev.unimute.host.LoaderMain`，从 **stdout** 抓 `refusal KIND/CODE clause=… subject=…`，
再和静态台账的 verdict 并对码表。三栏读数各有各的用处：

| 读数 | 含义 | 处理 |
| --- | --- | --- |
| 实测有、码表没有 | 真实拒绝在用未登记的码 | 真缺陷，补登记 |
| 实测有、静态说「从不产出」 | **静态判据错**（假缺口） | 先修判据，别急着报缺口 |
| 码表有、实测没有 | 语料没覆盖到 | 只作线索，**不下结论** |

退出码不能单独看：`EXIT_REFUSED = 1` 与「JVM 起不来」（主类找不到、cp 写错）是同一个数。
实测踩过：cp 用相对路径时 13 件全部 `exit=1`，一条 `refusal` 行都没有。所以脚本只在看到产品的
判决行（`PASS` / `REFUSED`）时才认为这次运行到了判决那一步，否则记进「没跑起来」一栏。

**已知口径差**：AGENTS 里「stderr 首行是否码: 证据」这条验收规则对现行实现不成立——拒绝证据全在 stdout，
stderr 只在崩溃与用法错误时有内容。按退出码+stderr 判「拒绝还是崩溃」，会把带码拒绝读成「stderr 空 =
没问题」。

## 扫描器自身的纪律

- 解析失败的文件**不让它静默消失**：计数、列名、并以退出码 3 让整次运行作废；
- 每条命中都做「该行确实含这个成员名」的硬校验，对不上就以退出码 4 失败；
- 跳过的构造全部计数并说明原因，写进报告第 5 节；
- 已知限制写进报告第 6 节：同名成员跨类型交叉计数（已用 `owner 限定引用` 与 `同名类型数` 两列标注）、
  反射/序列化按字符串访问、索引外父类型。

## 已知漏报方向（宁可漏、不许瞎报）

- 同一个名字被别的类型用了，会导致本类型的成员被判「有人用」（漏报）；
- 经反射、`valueOf("NAME")`、序列化字段名访问的成员算 0 引用；
- 跨模块（本仓库之外）的消费者看不见；
- 成员作为方法参数类型出现在别处不算「引用」；
- `Optional.of(x)` 曾被当成「登记进容器」，把在用的枚举常量/拒绝码判成「从不产出」（假缺口）。
  容器判定现在按限定者区分：`Optional` / `Objects` / `Stream` 不算容器。反证样本见
  `selfcheck.py` 的 `OptionalReason`：把修正关掉，那条样本立刻变 `registered-only/HIGH`。

## 每条结论必须带四样证据，缺一样不许进清单

2026-11-29 的事故：审计在 `62c100e` 上读出「构造器入口点必被 `ENTRYPOINT_METHOD_ABSENT` 判死」——
制品字节、运行期判决行、判据三样都贴了，结论却仍然是错的，因为**那段代码在当前 head（`f9998cfd`）
上已经不是那样**：`a80a902b` 已把 `<init>` 的判断挪到方法查找之前。

所以一条「代码形态」结论只有当下面四项齐了才能进当前缺陷清单：

1. **制品字节**（哪件、哪个类、哪个成员、`access` 与描述符原文）；
2. **运行期判决行**（`refusal …` 原样，含码、clause、subject、detail）；
3. **判据**（产出点 `文件:行` + 判定条件）；
4. **当前树重读**（`git show <当前 head>:<文件>` 再看一遍这几行是否仍是那样，并把 head sha 写进结论）。

第 4 项缺了会怎样：把一条**已经被修好的**历史缺陷当成待修项转出去，别人去他没改过的地方找不存在的
顺序问题——那比漏报更浪费时间，而且看起来像审计在瞎报。历史缺陷仍然要记，但记成
「历史缺陷，已在 `<sha>` 修复，`<当前 head>` 上重读确认」，与「当前误杀」分两栏。

## 基线分口径，不许覆盖

口径（工具 sha + 形态集合 + 垫片前缀表版本）一变，HIGH 总数就会跳，而跳的原因可能是**工具变准了**，
不是产品变差了。三个数 34 → 49 → 83 就是三个不同口径，并成一个数就再也说不清「产品到底有没有变差」。

1. 口径变了就**新建**一个基线文件（`baseline/hidden-audit-baseline-v3.json`），旧文件原样留着；
2. 基线文件的 `meta` 必须写清三样：`tool_sha`（工具自己的内容指纹）、`sha`（被测树的 sha）、
   `shim_prefix_version` 与 `shapes`（口径本体）；
3. `run.sh` 选版本号最大的那一份；扫描时若工具 sha / 前缀表 / 形态集合 / 被测树与基线不一致，
   报告第 7 节与 stdout 都会打出 `SCOPE` 一行，**这份 diff 只能当参考**；
4. 报数分两栏：**真实回归**（同口径下新增）与**口径新增**（新扫到的形态），不许并成一个「新增 N」；
5. 扫 `git archive` 导出的目录（没有 `.git`）时用 `AUDIT_TREE_SHA=<sha>` 写明被测树，
   否则报告与基线都记成 `unknown`。

## 零引用类结论的固定盲区

按**字符串类名**反射装载的类（`Class.forName("dev.unimute.host.builtin.TitleScreenHook")`、
`ServiceLoader`、资源清单里的类名），扫描器看不见调用点，会把它们报成 `class-unused`。

实例：`host/builtin/TitleScreenHook` 由 `InjectionWiring.BUILTIN_HOOK_CLASSES` 里的字符串装载，
报 `class-unused/HIGH` 是**假缺陷**。看到「整类 0 引用」时，先搜一遍字符串类名与资源文件再当真缺陷。
这条固定声明写在每份报告头部，不再每次口头解释。

## `adapt/**` 不按垫片豁免（2026-11-29 主导者裁定）

有人按「上游包名前缀」把 `adapt/**` 当成同类垫片要求整体豁免。**不成立**，判据是「谁构造它」，不是「它在哪个目录」：

- `host/HostRunner.java:701-705` 的 `declarationsOf` 给 `ModDeclarations` 传的是三个空列表 + `Source.NOT_WIRED`，
  真实的 `RegistrySiteScanner.scan(...)` 走另一个字段 `sites`；于是 `RegistryBinder.bind` 拿到空表；
- `UnmappedRegistryCall` / `UnmappedEventSubscription` / `UnmappedClientDeclaration` 全仓**只在**
  `src/test/java/dev/unimute/host/AdaptGapNotRefusalTest.java:54,90` 被构造，产品侧 0 处；
- `RegistryRule.X` / `ClientRule.X` / `EventRule.X` 在 `src/main/java` 以内零引用。

所以 `adapt/**` 的规则码在产品里**从不产出**，这些条目继续按真实缺陷记 HIGH。归属 L5，
消解条件：`declarationsOf` 真的把 `RegistrySiteScanner.scan(...)` 的结果喂进 `ModDeclarations`，
且三条 `Unmapped*` 各有产品产出点。

真正的垫片豁免只有一类：**只由模组字节码经反射/注入消费**的上游包前缀（见 `SHIM_PREFIXES`）。
按目录前缀豁免，等于把「我们没接线」记成「按定义不该调用」——那是这道闸门唯一不能犯的错。

## 拒绝码的三种出现形态：只有第三种算产出（2026-11-30 主导者定）

判 `registered-only` 时，一个码「出现过」有三种情形，**只有最后一种是产出点**：

| 形态 | 例子 | 判定 |
| --- | --- | --- |
| ① 注释里提到 | `{@code MIXIN_REQUIRE_COUNT_UNSUPPORTED} 拒绝`（四个转换器 javadoc） | **不算**：注释里写一万遍也没人会抛它 |
| ② 码表文件内部的自注册列表 | `CapabilityGapCodes.java:439` 的 `List.of(Code.X.code(), …)` | **不算**：登记完备性检查，不是产出 |
| ③ 码表文件之外的调用/抛出点 | `convert/NestedModules.java:248` `notes.add(CapabilityGapCodes.Code.NESTED_LIBRARY_SKIPPED.code() + " " + …)` | **算** |

两条实现上的坑，各对应一次误判：

1. **声明文件之外的登记必须是「直接摆进容器」**（`is_direct_element`）。`notes.add(CODE.code() + " …")`
   里常量后面跟着 `.code()`，那是拿它拼字符串——少了这条判断，最典型的产出点会被算成登记，
   真有产出点的码被报成 HIGH（假缺口）。声明文件内部不受这条限制：码表的自注册列表正是这个形态。
2. **注释按整词匹配**。子串匹配会让 `POTION` 被 `POTION_ICONS` / `POTIONS` 命中，一批白名单常量
   凭空多出「注释里的产出点」，反过来又被扣在债里。

另有一条配套判定：**测试里出现过不算产出**。那种账归 `test-only` 那一栏判，不许在 `registered-only`
里混过去——两栏的处置不一样。

## 可见性只约束 `internal-only` 那句话，不约束 `registered-only`（2026-12-04 实测）

`internal-only` 的判词是「public/protected 成员只被声明文件自己引用：可见性过宽，或外部接线缺失」——
这句话里有一个**事实前提**：成员确实对外可见。前提不成立时，这条不是缺陷，是错的标签。

`registered-only` 没有这个前提：它讲的是「码登记进表、全仓没有任何产出点」，**包私有/private 的码表
同样是我们自己的码表**，一样要判。把两条共用一个可见性门槛，就会让 `RegistrySiteScanner#Kind`
这类包私有码表的六条 HIGH 凭空消失，报表上看起来「债还了」，实际是这条判据不再覆盖它们。

因此实现上分两处：

1. `parse_type` 记录 `public_api`——**本类型及其所有外层类型都 public** 才算对外可见；
   `enum_const` 继承外层类型的可见性，不再无条件记 `public`。
2. 形态 1 的门槛只挡 `internal-only` 一侧；`registered-only` 在门槛之前判定，非 public 成员照报。

两个方向都有样本（`selfcheck.py` 的 `fx5`）：

| 样本 | 事实 | 期望 |
| --- | --- | --- |
| `ArgTransform#Placement`（private 嵌套枚举）、`MixinMerge#Kind`（private 嵌套枚举） | 只在本文件被 `switch` 到，确实不对外可见 | **不报**（「可见性过宽」不成立） |
| `PkgCode`（包私有枚举，只登记进表） | 包私有不是免责理由 | **`registered-only/HIGH`** |
| `Code` 的 `COMPARED` / `IN_SWITCH` / `THROWN` | 别的产品文件里真被比较 / 分支 / 抛出 | **不报** |
| `Code#SAME_FILE_SWITCH`（public 枚举，只在本文件被 switch） | public 却不被外部消费 | **`internal-only/MED`** |
| `IClientItemExtensions#FontContext`、`IFluidHandler#FluidAction`、`Constant#Condition` | 接口里的嵌套枚举，**没有 `public` 关键字也是隐式 public** | 仍按垫片 API 记账 |

最后一行是这次踩出来的坑：只看关键字不看外层是不是接口/注解类型，会把这三个垫片枚举常量从
「垫片 API（由模组消费）」一节里整批抹掉（9 条）。「隐式 public」是 Java 语言规则，不是宽容。

同一棵树 `7b3793b5c` 上用改前/改后两份工具各扫一次，只有一栏变化、无新增：

```
总计         2907 -> 2878
internal-only 338 ->  309   （29 条 MED：private/包私有成员上的「可见性过宽」不成立）
registered-only 11 -> 11    （改前一度掉到 5，是门槛误伤，已修回）
shim-api     2211 -> 2211
HIGH（不含 shim-api）117 -> 117
新增          0
```

## 垫片栏（3b）的三条约束（2026-11-30 主导者批）

1. **按路径前缀判**（`net/fabricmc/**`、`net/minecraftforge/**`、`net/neoforged/**`、`org/spongepowered/**`、
   `org/apache/logging/**`、`cpw/mods/**`），**不许按「看起来像常量/像桩」判**——后者会把我们自己的枚举常量放过去。
2. **单独成节、给条数，永不许从报告里消失**。这一栏的价值是「垫片面有多大」，删了就看不出债的规模。
3. **这一栏里若出现我们自己的产品代码在调用（不是模组字节），那还是缺陷，照旧进 HIGH。**
   这条目前是**声明的盲区**，不是已实现的判据：本工具没有类型解析，两版判据都不可用——
   按裸名计数会给出 131 条（`TriState#of` 报 1390 处，全是满仓同名调用碰撞）；
   按 owner 限定计数给出 0 条（`TriState.of(...)` 也数不出来）。两种都会让这一栏要么淹掉真债、要么永不触发，
   所以宁可写进盲区清单，也不出交付一个不会响的闸门。要补这条，得先有类型解析。

## 反射可见性（`reflection_scan.py`，2026-11-30 起）

**这一栏不是代码缺陷，是「我们看不到的面有多大」。** 它扫模组字节码里的字符串常量，与符号表（索引 jar 的
类表/成员表）求交，回答三件事：多少件制品含「像原版符号的字符串」、多少能在映射表里解析、按使用面怎么分区。

```
python tools/audit/reflection_scan.py --corpus <语料目录> --mapping <mojmap索引jar>,<intermediary索引jar> --out <输出目录>
```

输出 `reflection-visibility.tsv`（逐条，供 L5 排反射桥的实现顺序）与 `reflection-visibility.json`（汇总）。

三条口径写死在脚本里：

1. **只扫不判**：不出「支持 / 不支持」的结论。
2. **字符串常量 ≠ 反射调用**：`reflection-arg`（串后两步之内就是 `Class.forName`/成员查找调用）、
   `method-scope`（同方法内有反射调用但位置对不上）、`未区分`（两者都没有）**三类分开计数，不许合并**。
3. **解析不了记 `unmapped-namespace` / `none`，不往下推**。SRG 名（`m_123_`）不在我们随附的符号表里，
   那是「没查」不是「不存在」，所以单列成 `unmapped-namespace`，不许并进 `none` 当缺口。

同时扫到的面（分开计，不并进字节码字符串）：`@Mixin(targets=…)` 的**注解数组**（`mixin-target`）、
mixin 配置 json（`mixin-config`）。refmap **不算这个面**：它是混淆名映射的辅助数据，不是运行期会被反射的名字。
